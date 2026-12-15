package com.nextora.workspace.llm;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestPropertySource(properties = {
        "ANTHROPIC_API_KEY=test-key",
        "ANTHROPIC_MODEL=claude-opus-5-5"
})
class ProviderConfirmationTest {

    @org.junit.jupiter.api.io.TempDir
    static java.nio.file.Path storage;

    @org.springframework.test.context.DynamicPropertySource
    static void storagePaths(org.springframework.test.context.DynamicPropertyRegistry registry) {
        registry.add("nextora.cv.root", () -> storage.resolve("files").toString());
        registry.add("nextora.cv.scratch", () -> storage.resolve("scratch").toString());
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper objectMapper;

    @Test
    void exactProviderDisclosureCanBeConfirmed() throws Exception {
        var session = client()
                .get()
                .uri("/api/v1/confirmations/session")
                .header("X-Nextora-Interaction", "browser")
                .retrieve()
                .toEntity(String.class);
        String cookie = session.getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";")[0];
        String csrf = objectMapper.readTree(session.getBody()).get("csrfToken").asString();
        UUID resourceId = UUID.randomUUID();
        UUID actionId = UUID.randomUUID();

        String issued = client()
                .post()
                .uri("/api/v1/confirmations")
                .header(HttpHeaders.COOKIE, cookie)
                .header("X-CSRF-Token", csrf)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body("extract_job", resourceId, actionId, "Anthropic", "claude-opus-5-5", 1,
                        "[\"sanitized_job_text\"]", false))
                .retrieve()
                .body(String.class);
        assertThat(objectMapper.readTree(issued).get("confirmationToken").asString()).isNotBlank();

        assertThatThrownBy(() -> client()
                        .post()
                        .uri("/api/v1/confirmations")
                        .header(HttpHeaders.COOKIE, cookie)
                        .header("X-CSRF-Token", csrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(body("extract_job", resourceId, actionId, "Other", "claude-opus-5-5", 2,
                                "[\"sanitized_job_text\",\"profile\"]", true))
                        .retrieve()
                        .body(String.class))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(error -> assertThat(((RestClientResponseException) error).getStatusCode().value()).isEqualTo(400));

        String spec = client().get().uri("/api/v1/openapi.yaml").retrieve().body(String.class);
        assertThat(spec).contains("extract_job").contains("suggest_evidence").contains("map_requirements");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"1.5", "4294967297"})
    void rejectsVersionsThatOnlyMatchAfterCoercion(String version) throws Exception {
        var session = client().get().uri("/api/v1/confirmations/session")
                .header("X-Nextora-Interaction", "browser").retrieve().toEntity(String.class);
        String cookie = session.getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";")[0];
        String csrf = objectMapper.readTree(session.getBody()).get("csrfToken").asString();
        String request = body("extract_job", UUID.randomUUID(), UUID.randomUUID(), "Anthropic", "claude-opus-5-5",
                1, "[\"sanitized_job_text\"]", false).replace("\"disclosureVersion\":1", "\"disclosureVersion\":" + version);
        assertThatThrownBy(() -> client().post().uri("/api/v1/confirmations")
                        .header(HttpHeaders.COOKIE, cookie).header("X-CSRF-Token", csrf)
                        .contentType(MediaType.APPLICATION_JSON).body(request).retrieve().body(String.class))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(error -> assertThat(((RestClientResponseException) error).getResponseBodyAsString())
                        .contains("intent.disclosureVersion"));
    }

    @Test
    void providerConfirmationRejectsExtraRequestData() throws Exception {
        var session = client().get().uri("/api/v1/confirmations/session")
                .header("X-Nextora-Interaction", "browser").retrieve().toEntity(String.class);
        String cookie = session.getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";")[0];
        String csrf = objectMapper.readTree(session.getBody()).get("csrfToken").asString();
        String request = body("extract_job", UUID.randomUUID(), UUID.randomUUID(), "Anthropic", "claude-opus-5-5",
                1, "[\"sanitized_job_text\"]", false).replace("\"intent\":{", "\"maxRetries\":10,\"intent\":{");
        assertThatThrownBy(() -> client().post().uri("/api/v1/confirmations")
                        .header(HttpHeaders.COOKIE, cookie).header("X-CSRF-Token", csrf)
                        .contentType(MediaType.APPLICATION_JSON).body(request).retrieve().body(String.class))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(error -> assertThat(((RestClientResponseException) error).getStatusCode().value()).isEqualTo(400));
    }

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    private static String body(
            String purpose,
            UUID resourceId,
            UUID actionId,
            String provider,
            String model,
            int disclosureVersion,
            String categories,
            boolean revision) {
        return "{"
                + "\"purpose\":\"" + purpose + "\","
                + "\"resourceId\":\"" + resourceId + "\","
                + "\"actionId\":\"" + actionId + "\","
                + (revision ? "\"expectedRevision\":1," : "")
                + "\"intent\":{"
                + "\"provider\":\"" + provider + "\","
                + "\"model\":\"" + model + "\","
                + "\"disclosureVersion\":" + disclosureVersion + ","
                + "\"categories\":" + categories
                + "}}";
    }
}
