package com.nextora.workspace.llm;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@Import(EvidenceSuggestionApiTest.FakeProvider.class)
@TestPropertySource(properties = {
        "ANTHROPIC_API_KEY=test-key",
        "ANTHROPIC_MODEL=claude-opus-5-5"
})
class EvidenceSuggestionApiTest {

    @org.junit.jupiter.api.io.TempDir static Path storage;
    @DynamicPropertySource static void paths(DynamicPropertyRegistry registry) {
        registry.add("nextora.cv.root", () -> storage.resolve("files").toString());
        registry.add("nextora.cv.scratch", () -> storage.resolve("scratch").toString());
    }

    @Container @ServiceConnection
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    @LocalServerPort int port;
    @Autowired ObjectMapper objectMapper;
    @Autowired JdbcClient jdbc;
    @Autowired AtomicInteger providerCalls;
    @Autowired java.util.concurrent.atomic.AtomicReference<String> providerInput;
    @Autowired java.util.concurrent.atomic.AtomicBoolean invalidBatch;
    @Autowired java.util.concurrent.atomic.AtomicReference<Runnable> providerHook;

    @Test
    void explicitActionSendsOnlyAdmittedTextAndPublishesSuggestedItems() throws Exception {
        String cookie = interaction();
        int before = providerCalls.get();
        UUID cv = upload(cookie);
        assertThat(providerCalls).hasValue(before);
        UUID action = UUID.randomUUID();
        String token = token(cookie, "suggest_evidence", cv, action);
        assertThat(providerCalls).hasValue(before);
        long revisionBefore = revision();

        var response = client().post().uri("/api/v1/cv-versions/{id}/evidence-suggestions", cv)
                .header(HttpHeaders.COOKIE, cookie)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"actionId\":\"" + action + "\",\"confirmationToken\":\"" + token + "\"}")
                .retrieve().toEntity(String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        JsonNode result = objectMapper.readTree(response.getBody());
        assertThat(result.get("disposition").asString()).isEqualTo("completed");
        assertThat(result.get("replayed").asBoolean()).isFalse();
        assertSuggestionContract(result);
        assertThat(providerCalls).hasValue(before + 1);
        assertThat(providerInput.get()).contains("Synthetic applicant").doesNotContain("synthetic.pdf");

        var list = objectMapper.readTree(client().get().uri("/api/v1/evidence")
                .header(HttpHeaders.COOKIE, cookie).retrieve().toEntity(String.class).getBody());
        assertThat(list.size()).isEqualTo(1);
        JsonNode item = list.get(0);
        assertThat(item.get("source").asString()).isEqualTo("cv_import");
        assertThat(item.get("status").asString()).isEqualTo("suggested");
        assertThat(item.get("cvVersionId").asString()).isEqualTo(cv.toString());
        assertThat(item.get("title").asString()).isEqualTo("Synthetic project");
        assertThat(revision()).isEqualTo(revisionBefore);

        var replay = client().post().uri("/api/v1/cv-versions/{id}/evidence-suggestions", cv)
                .header(HttpHeaders.COOKIE, cookie)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"actionId\":\"" + action + "\",\"confirmationToken\":\"" + token + "\"}")
                .retrieve().toEntity(String.class);
        assertThat(replay.getStatusCode().value()).isEqualTo(200);
        assertThat(objectMapper.readTree(replay.getBody()).get("replayed").asBoolean()).isTrue();
        assertThat(providerCalls).hasValue(before + 1);
        assertThat(objectMapper.readTree(client().get().uri("/api/v1/evidence")
                .header(HttpHeaders.COOKIE, cookie).retrieve().toEntity(String.class).getBody()).size()).isEqualTo(1);
    }

    @Test
    void lateReplyAfterDeletionCreatesNoSuggestions() throws Exception {
        String cookie = interaction();
        UUID cv = upload(cookie);
        UUID action = UUID.randomUUID();
        String token = token(cookie, "suggest_evidence", cv, action);
        UUID deleteAction = UUID.randomUUID();
        String deleteToken = deleteToken(cookie, cv, deleteAction);
        int before = providerCalls.get();

        providerHook.set(() -> {
            int status = client().delete().uri("/api/v1/cv-versions/{id}", cv)
                    .header(HttpHeaders.COOKIE, cookie)
                    .header("X-Action-Id", deleteAction.toString())
                    .header("X-Confirmation-Token", deleteToken)
                    .exchange((request, response) -> response.getStatusCode().value());
            assertThat(status).isEqualTo(202);
        });
        try {
            var response = client().post().uri("/api/v1/cv-versions/{id}/evidence-suggestions", cv)
                    .header(HttpHeaders.COOKIE, cookie)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"actionId\":\"" + action + "\",\"confirmationToken\":\"" + token + "\"}")
                    .retrieve().toEntity(String.class);
            assertThat(response.getStatusCode().value()).isEqualTo(200);
            assertThat(objectMapper.readTree(response.getBody()).get("disposition").asString()).isEqualTo("discarded");
            assertThat(providerCalls).hasValue(before + 1);
            assertThat(jdbc.sql("SELECT COUNT(*) FROM evidence_item WHERE cv_version_id=:cv")
                    .param("cv", cv).query(Long.class).single()).isZero();
        } finally {
            providerHook.set(null);
        }
    }

    @Test
    void lowTextCvDoesNotDispatchOrWrite() throws Exception {
        String cookie = interaction();
        UUID cv = upload(cookie);
        jdbc.sql("UPDATE cv_version SET extraction_state='low_text', extracted_text='short' WHERE id=:id")
                .param("id", cv).update();
        UUID action = UUID.randomUUID();
        String token = token(cookie, "suggest_evidence", cv, action);
        int before = providerCalls.get();

        try {
            client().post().uri("/api/v1/cv-versions/{id}/evidence-suggestions", cv)
                    .header(HttpHeaders.COOKIE, cookie)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"actionId\":\"" + action + "\",\"confirmationToken\":\"" + token + "\"}")
                    .retrieve().toBodilessEntity();
            throw new AssertionError("expected CV_TEXT_UNAVAILABLE");
        } catch (org.springframework.web.client.HttpClientErrorException e) {
            assertThat(e.getStatusCode().value()).isEqualTo(409);
            assertThat(objectMapper.readTree(e.getResponseBodyAsString()).get("code").asString())
                    .isEqualTo("CV_TEXT_UNAVAILABLE");
        }
        assertThat(providerCalls).hasValue(before);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM evidence_item WHERE cv_version_id=:cv")
                .param("cv", cv).query(Long.class).single()).isZero();
    }

    private String deleteToken(String cookie, UUID cv, UUID action) throws Exception {
        var response = client().post().uri("/api/v1/confirmations")
                .header(HttpHeaders.COOKIE, cookie).header("X-CSRF-Token", csrf(cookie))
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"purpose\":\"cv_delete\",\"resourceId\":\"" + cv + "\",\"actionId\":\"" + action
                        + "\",\"intent\":{}}")
                .retrieve().toEntity(String.class);
        return objectMapper.readTree(response.getBody()).get("confirmationToken").asString();
    }

    private String csrf(String cookie) throws Exception {
        var response = client().get().uri("/api/v1/confirmations/session")
                .header(HttpHeaders.COOKIE, cookie).header("X-Nextora-Interaction", "browser")
                .retrieve().toEntity(String.class);
        return objectMapper.readTree(response.getBody()).get("csrfToken").asString();
    }

    @Test
    void invalidClaimInBatchPublishesNothing() throws Exception {
        invalidBatch.set(true);
        try {
            String cookie = interaction();
            UUID cv = upload(cookie);
            UUID action = UUID.randomUUID();
            String token = token(cookie, "suggest_evidence", cv, action);
            long revisionBefore = revision();

            var response = client().post().uri("/api/v1/cv-versions/{id}/evidence-suggestions", cv)
                    .header(HttpHeaders.COOKIE, cookie)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"actionId\":\"" + action + "\",\"confirmationToken\":\"" + token + "\"}")
                    .retrieve().toEntity(String.class);

            assertThat(response.getStatusCode().value()).isEqualTo(200);
            assertThat(objectMapper.readTree(response.getBody()).get("disposition").asString()).isEqualTo("failed");
            assertThat(jdbc.sql("SELECT COUNT(*) FROM evidence_item WHERE cv_version_id=:cv")
                    .param("cv", cv).query(Long.class).single()).isZero();
            assertThat(revision()).isEqualTo(revisionBefore);
        } finally {
            invalidBatch.set(false);
        }
    }

    private void assertSuggestionContract(JsonNode value) throws Exception {
        String spec = client().get().uri("/api/v1/openapi.yaml").retrieve().body(String.class);
        JsonNode contract = objectMapper.valueToTree(new org.yaml.snakeyaml.Yaml().load(spec));
        JsonNode operation = contract.get("paths").get("/cv-versions/{id}/evidence-suggestions").get("post");
        JsonNode schema = operation.get("responses").get("200").get("content").get("application/json").get("schema");
        JsonNode resolved = contract.at(schema.get("$ref").asString().substring(1));
        assertThat(resolved.get("required").values())
                .extracting(JsonNode::asString).containsExactlyInAnyOrder("disposition", "replayed");
        for (String field : value.propertyNames()) {
            assertThat(resolved.get("properties").has(field)).as(field).isTrue();
        }
        assertThat(resolved.get("properties").get("disposition").get("enum").values())
                .contains(value.get("disposition"));
        assertThat(value.get("replayed").isBoolean()).isTrue();
    }

    private long revision() {
        return jdbc.sql("SELECT confirmed_evidence_revision FROM workspace_state WHERE user_id="
                        + "CAST('00000000-0000-4000-8000-000000000001' AS UUID)")
                .query(Long.class).single();
    }

    private String interaction() {
        var session = client().get().uri("/api/v1/confirmations/session")
                .header("X-Nextora-Interaction", "browser").retrieve().toEntity(String.class);
        return session.getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";")[0];
    }

    private String token(String cookie, String purpose, UUID resource, UUID action) throws Exception {
        var csrf = client().get().uri("/api/v1/confirmations/session")
                .header(HttpHeaders.COOKIE, cookie).header("X-Nextora-Interaction", "browser")
                .retrieve().toEntity(String.class);
        String csrfToken = objectMapper.readTree(csrf.getBody()).get("csrfToken").asString();
        String body = client().post().uri("/api/v1/confirmations")
                .header(HttpHeaders.COOKIE, cookie).header("X-CSRF-Token", csrfToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"purpose\":\"" + purpose + "\",\"resourceId\":\"" + resource
                        + "\",\"actionId\":\"" + action
                        + "\",\"intent\":{\"provider\":\"Anthropic\",\"model\":\"claude-opus-5-5\","
                        + "\"disclosureVersion\":1,\"categories\":[\"extracted_cv_text\"]}}")
                .retrieve().toEntity(String.class).getBody();
        return objectMapper.readTree(body).get("confirmationToken").asString();
    }

    private UUID upload(String cookie) throws Exception {
        var multipart = new LinkedMultiValueMap<String, Object>();
        multipart.add("file", new ClassPathResource("cv/synthetic.pdf"));
        var response = client().post().uri("/api/v1/cv-versions")
                .header(HttpHeaders.COOKIE, cookie)
                .contentType(MediaType.MULTIPART_FORM_DATA).body(multipart)
                .retrieve().toEntity(String.class);
        return UUID.fromString(objectMapper.readTree(response.getBody()).get("id").asString());
    }

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeProvider {
        @Bean AtomicInteger providerCalls() { return new AtomicInteger(); }

        @Bean java.util.concurrent.atomic.AtomicReference<String> providerInput() {
            return new java.util.concurrent.atomic.AtomicReference<>();
        }

        @Bean java.util.concurrent.atomic.AtomicBoolean invalidBatch() {
            return new java.util.concurrent.atomic.AtomicBoolean();
        }

        @Bean java.util.concurrent.atomic.AtomicReference<Runnable> providerHook() {
            return new java.util.concurrent.atomic.AtomicReference<>();
        }

        @Bean @Primary
        TaskProvider provider(AtomicInteger providerCalls, java.util.concurrent.atomic.AtomicReference<String> input,
                              java.util.concurrent.atomic.AtomicBoolean invalidBatch,
                              java.util.concurrent.atomic.AtomicReference<Runnable> providerHook) {
            return (task, text, timeout) -> {
                providerCalls.incrementAndGet();
                input.set(text);
                assertThat(task).isEqualTo("suggest_evidence");
                var hook = providerHook.get();
                if (hook != null) hook.run();
                if (invalidBatch.get()) {
                    return new TaskProvider.ProviderReply("""
                            {"items":[{"kind":"project","title":"Would be fine",
                                       "description":"Valid claim","organization":null,
                                       "startDate":null,"endDate":null},
                                      {"kind":"skill","title":"Bad date",
                                       "description":"Invalid calendar value","organization":null,
                                       "startDate":"2024-13","endDate":null}]}
                            """, 5, 6);
                }
                return new TaskProvider.ProviderReply("""
                        {"items":[{"kind":"project","title":"Synthetic project",
                                   "description":"A test project","organization":null,
                                   "startDate":null,"endDate":null}]}
                        """, 5, 6);
            };
        }
    }
}
