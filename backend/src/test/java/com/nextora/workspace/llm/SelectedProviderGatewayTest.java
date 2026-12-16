package com.nextora.workspace.llm;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.common.api.ConflictException;
import com.nextora.workspace.common.approval.ConfirmationStore;
import com.nextora.workspace.common.approval.ConfirmationVerifier;
import com.nextora.workspace.common.approval.IntentFingerprint;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@Import(SelectedProviderGatewayTest.DeepSeekFixture.class)
@TestPropertySource(properties = {
        "NEXTORA_LLM_PROVIDER=deepseek",
        "DEEPSEEK_API_KEY=deepseek-key",
        "DEEPSEEK_MODEL=deepseek-v4-pro",
        "ANTHROPIC_API_KEY=anthropic-key",
        "ANTHROPIC_MODEL=claude-opus-5-5"
})
class SelectedProviderGatewayTest {

    static final String VALID_EXTRACT_JOB = """
            {"title":null,"hiringCompany":{"value":"Example","quote":"Hiring Company: Example"},
             "posterName":null,"posterType":null,"district":null,"workMode":null,
             "salaryMinHkdMonthly":null,"salaryMaxHkdMonthly":null,"deadline":null,
             "employmentType":null,"experienceLevel":null,
             "conditions":[],"requirements":[]}
            """;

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
    LlmGateway gateway;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    DeepSeekFixture.Recorder recorder;

    @Autowired
    ConfirmationStore store;

    @Autowired
    ConfirmationVerifier confirmations;

    @Autowired
    OwnerWorkGate ownerWorkGate;

    @Autowired
    CurrentUser currentUser;

    @Autowired
    JdbcClient jdbc;

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    private record BrowserSession(String cookie, String sessionId, String csrf) {}

    private BrowserSession newSession() throws Exception {
        var response = client().get().uri("/api/v1/confirmations/session")
                .header("X-Nextora-Interaction", "browser").retrieve().toEntity(String.class);
        String cookie = response.getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";")[0];
        String csrf = objectMapper.readTree(response.getBody()).get("csrfToken").asString();
        return new BrowserSession(cookie, cookie.substring(cookie.indexOf('=') + 1), csrf);
    }

    private static String providerIntent(String purpose, UUID resourceId, UUID actionId,
                                         String provider, String model, String categories) {
        return "{\"purpose\":\"" + purpose + "\",\"resourceId\":\"" + resourceId
                + "\",\"actionId\":\"" + actionId + "\",\"intent\":{\"provider\":\"" + provider
                + "\",\"model\":\"" + model + "\",\"disclosureVersion\":1,\"categories\":"
                + categories + "}}";
    }

    private String issue(BrowserSession session, String body) {
        return client().post().uri("/api/v1/confirmations")
                .header(HttpHeaders.COOKIE, session.cookie)
                .header("X-CSRF-Token", session.csrf)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve().body(String.class);
    }

    private void assertIntentRejected(BrowserSession session, UUID resourceId, UUID actionId,
                                      String provider, String model, String field) {
        String request = providerIntent("extract_job", resourceId, actionId, provider, model,
                "[\"sanitized_job_text\"]");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> issue(session, request))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(error -> {
                    RestClientResponseException failure = (RestClientResponseException) error;
                    assertThat(failure.getStatusCode().value()).isEqualTo(400);
                    assertThat(failure.getResponseBodyAsString()).contains(field);
                });
    }

    @Test
    void confirmationIssuesOnlyForExactActiveProviderAndModel() throws Exception {
        BrowserSession session = newSession();
        UUID resourceId = UUID.randomUUID();
        UUID actionId = UUID.randomUUID();
        String issued = issue(session, providerIntent("extract_job", resourceId, actionId,
                "DeepSeek", "deepseek-v4-pro", "[\"sanitized_job_text\"]"));
        String token = objectMapper.readTree(issued).get("confirmationToken").asString();
        assertThat(token).isNotBlank();

        long epoch = ownerWorkGate.currentEpoch();
        String expectedFingerprint = IntentFingerprint.providerTask("extract_job", resourceId, actionId, epoch,
                "DeepSeek", "deepseek-v4-pro", 1, List.of("sanitized_job_text"));
        var grant = store.peek(token, currentUser.userId(), session.sessionId,
                "extract_job", resourceId, actionId);
        assertThat(grant).isPresent();
        assertThat(grant.get().intentFingerprint()).isEqualTo(expectedFingerprint);

        assertIntentRejected(session, resourceId, actionId, "Anthropic", "deepseek-v4-pro", "intent.provider");
        assertIntentRejected(session, resourceId, actionId, "DeepSeek", "deepseek-flash", "intent.model");
    }

    private static <T> TaskAdmission<T> admitted(T input) {
        return new TaskAdmission<>(input, 0, () -> true);
    }

    private String issueValidExtractGrant(BrowserSession session, UUID resourceId, UUID actionId) {
        String issued = issue(session, providerIntent("extract_job", resourceId, actionId,
                "DeepSeek", "deepseek-v4-pro", "[\"sanitized_job_text\"]"));
        return objectMapper.readTree(issued).get("confirmationToken").asString();
    }

    @Test
    void approvedDeepSeekTaskCompletesAndReplaysWithoutResending() throws Exception {
        BrowserSession session = newSession();
        UUID resourceId = UUID.randomUUID();
        UUID actionId = UUID.randomUUID();
        String token = issueValidExtractGrant(session, resourceId, actionId);
        int sendsBefore = recorder.sends.get();
        var admissions = new AtomicInteger();
        var published = new AtomicInteger();
        TaskAction action = new TaskAction(resourceId, actionId, token, session.sessionId);

        TaskResult first = gateway.extractJob(action,
                () -> {
                    admissions.incrementAndGet();
                    return admitted(new ExtractionSource("sanitized posting"));
                },
                draft -> {
                    assertThat(draft.hiringCompany().value()).isEqualTo("Example");
                    published.incrementAndGet();
                    return true;
                });

        assertThat(first.disposition()).isEqualTo("completed");
        assertThat(first.replayed()).isFalse();
        assertThat(first.callId()).isNotNull();
        assertThat(admissions).hasValue(1);
        assertThat(published).hasValue(1);
        assertThat(recorder.sends).hasValue(sendsBefore + 1);
        assertThat(recorder.createdWithKey).isEqualTo("deepseek-key");
        assertThat(recorder.createdWithModel).isEqualTo("deepseek-v4-pro");
        int constructionsAfterFirst = recorder.constructions.get();
        assertThat(constructionsAfterFirst).isGreaterThanOrEqualTo(1);
        assertThat(recorder.claudeConstructions).hasValue(0);

        TaskResult replay = gateway.extractJob(action,
                () -> {
                    admissions.incrementAndGet();
                    return admitted(new ExtractionSource("sanitized posting"));
                },
                draft -> {
                    published.incrementAndGet();
                    return true;
                });

        assertThat(replay).isEqualTo(new TaskResult(first.callId(), "completed", true));
        assertThat(admissions).hasValue(1);
        assertThat(published).hasValue(1);
        assertThat(recorder.sends).hasValue(sendsBefore + 1);
        assertThat(recorder.constructions).hasValue(constructionsAfterFirst);
        assertThat(recorder.claudeConstructions).hasValue(0);
    }

    @Test
    void foreignProviderAndModelGrantsAreRejectedWithoutAdmissionOrConsumption() throws Exception {
        BrowserSession session = newSession();
        UUID userId = currentUser.userId();
        long epoch = ownerWorkGate.currentEpoch();
        List<String> categories = List.of("sanitized_job_text");
        int sendsBefore = recorder.sends.get();
        int constructionsBefore = recorder.constructions.get();

        UUID targetValid = UUID.randomUUID();
        UUID actionValid = UUID.randomUUID();
        String activeFingerprint = IntentFingerprint.providerTask("extract_job", targetValid, actionValid, epoch,
                "DeepSeek", "deepseek-v4-pro", 1, categories);
        String validToken = store.issue(userId, session.sessionId, "extract_job", targetValid, actionValid,
                null, activeFingerprint);
        assertThat(confirmations.verify(validToken, session.sessionId, userId, "extract_job",
                targetValid, actionValid, activeFingerprint)).isTrue();

        UUID targetForeignProvider = UUID.randomUUID();
        UUID actionForeignProvider = UUID.randomUUID();
        String foreignProviderFingerprint = IntentFingerprint.providerTask(
                "extract_job", targetForeignProvider, actionForeignProvider, epoch,
                "Anthropic", "deepseek-v4-pro", 1, categories);
        String foreignProviderToken = store.issue(userId, session.sessionId, "extract_job",
                targetForeignProvider, actionForeignProvider, null, foreignProviderFingerprint);

        UUID targetForeignModel = UUID.randomUUID();
        UUID actionForeignModel = UUID.randomUUID();
        String foreignModelFingerprint = IntentFingerprint.providerTask(
                "extract_job", targetForeignModel, actionForeignModel, epoch,
                "DeepSeek", "deepseek-flash", 1, categories);
        String foreignModelToken = store.issue(userId, session.sessionId, "extract_job",
                targetForeignModel, actionForeignModel, null, foreignModelFingerprint);

        var admissions = new AtomicInteger();
        for (GrantCase grantCase : List.of(
                new GrantCase(targetForeignProvider, actionForeignProvider, foreignProviderToken,
                        foreignProviderFingerprint),
                new GrantCase(targetForeignModel, actionForeignModel, foreignModelToken,
                        foreignModelFingerprint))) {
            assertThatThrownBy(() -> gateway.extractJob(
                            new TaskAction(grantCase.targetId, grantCase.actionId, grantCase.token, session.sessionId),
                            () -> {
                                admissions.incrementAndGet();
                                return admitted(new ExtractionSource("sanitized posting"));
                            },
                            draft -> true))
                    .isInstanceOf(ConflictException.class)
                    .extracting(error -> ((ConflictException) error).code())
                    .isEqualTo("CONFIRMATION_REQUIRED");

            assertThat(confirmations.verify(grantCase.token, session.sessionId, userId, "extract_job",
                    grantCase.targetId, grantCase.actionId, grantCase.ownFingerprint)).isTrue();
            assertThat(jdbc.sql("SELECT COUNT(*) FROM llm_action WHERE user_id = :owner AND action_id = :action")
                    .param("owner", userId).param("action", grantCase.actionId)
                    .query(Long.class).single()).isZero();
        }
        assertThat(admissions).hasValue(0);
        assertThat(recorder.sends).hasValue(sendsBefore);
        assertThat(recorder.constructions).hasValue(constructionsBefore);
        assertThat(recorder.claudeConstructions).hasValue(0);
        assertThat(confirmations.verify(validToken, session.sessionId, userId, "extract_job",
                targetValid, actionValid, activeFingerprint)).isTrue();
    }

    private record GrantCase(UUID targetId, UUID actionId, String token, String ownFingerprint) {}

    @Test
    void retriedDeepSeekAttemptsRecordActiveIdentityInCallLog() throws Exception {
        BrowserSession session = newSession();
        UUID resourceId = UUID.randomUUID();
        UUID actionId = UUID.randomUUID();
        String token = issueValidExtractGrant(session, resourceId, actionId);
        int sendsBefore = recorder.sends.get();
        var admissions = new AtomicInteger();
        var published = new AtomicInteger();
        recorder.invalidOnce.set(true);
        try {
            TaskResult result = gateway.extractJob(
                    new TaskAction(resourceId, actionId, token, session.sessionId),
                    () -> {
                        admissions.incrementAndGet();
                        return admitted(new ExtractionSource("sanitized posting"));
                    },
                    draft -> {
                        published.incrementAndGet();
                        return true;
                    });

            assertThat(result.disposition()).isEqualTo("completed");
            assertThat(recorder.sends).hasValue(sendsBefore + 2);
            assertThat(admissions).hasValue(2);
            assertThat(published).hasValue(1);
            assertThat(recorder.claudeConstructions).hasValue(0);

            List<String> rows = jdbc.sql("""
                            SELECT log.attempt_ordinal || '|' || log.provider || '|' || log.model || '|' || log.outcome
                                || '|' || COALESCE(log.error_kind, '') || '|' || log.prompt_template_version
                            FROM llm_call_log log
                            JOIN llm_action act ON act.id = log.llm_action_id AND act.user_id = log.user_id
                            WHERE log.user_id = :owner AND act.action_id = :action
                            ORDER BY log.attempt_ordinal
                            """)
                    .param("owner", currentUser.userId()).param("action", actionId)
                    .query(String.class).list();
            assertThat(rows).containsExactly(
                    "1|DeepSeek|deepseek-v4-pro|failed|INVALID_OUTPUT|v1",
                    "2|DeepSeek|deepseek-v4-pro|completed||v1");
            assertThat(String.join("\n", rows))
                    .doesNotContain("deepseek-key")
                    .doesNotContain("anthropic-key")
                    .doesNotContain("sanitized posting");
        } finally {
            recorder.invalidOnce.set(false);
        }
    }

    @Test
    void workspaceReportsSelectedDeepSeekIdentityWithoutSecrets() {
        ResponseEntity<String> response = client().get().uri("/api/v1/workspace").retrieve().toEntity(String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        JsonNode body = objectMapper.readTree(response.getBody());
        assertThat(body.path("storage").asString()).isEqualTo("local");
        assertThat(body.path("disclosureVersion").asInt()).isEqualTo(1);
        JsonNode model = body.path("model");
        assertThat(model.path("available").asBoolean()).isTrue();
        assertThat(model.path("provider").asString()).isEqualTo("DeepSeek");
        assertThat(model.path("model").asString()).isEqualTo("deepseek-v4-pro");
        assertThat(response.getBody())
                .doesNotContain("deepseek-key")
                .doesNotContain("anthropic-key")
                .doesNotContain("Anthropic");
    }

    @TestConfiguration
    static class DeepSeekFixture {
        static final class Recorder {
            final AtomicInteger constructions = new AtomicInteger();
            final AtomicInteger sends = new AtomicInteger();
            final AtomicInteger claudeConstructions = new AtomicInteger();
            final AtomicBoolean invalidOnce = new AtomicBoolean(false);
            final List<String> calls = new CopyOnWriteArrayList<>();
            volatile String createdWithKey;
            volatile String createdWithModel;
        }

        @Bean
        Recorder deepSeekRecorder() {
            return new Recorder();
        }

        @Bean("deepseek")
        ProviderConfiguration.TaskProviderFactory deepSeekTaskProviderFactory(Recorder recorder) {
            return (key, model, templates) -> {
                recorder.constructions.incrementAndGet();
                recorder.createdWithKey = key;
                recorder.createdWithModel = model;
                return (purpose, input, timeout) -> {
                    recorder.sends.incrementAndGet();
                    recorder.calls.add(purpose + "|" + input);
                    if (recorder.invalidOnce.compareAndSet(true, false)) {
                        return new TaskProvider.ProviderReply("{}", 3, 2);
                    }
                    if (!"extract_job".equals(purpose)) {
                        throw new IllegalArgumentException("unexpected provider task");
                    }
                    return new TaskProvider.ProviderReply(VALID_EXTRACT_JOB, 11, 7);
                };
            };
        }

        @Bean
        static BeanPostProcessor claudeConstructionProbe(Recorder recorder) {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    if (bean instanceof ClaudeTaskProvider) {
                        recorder.claudeConstructions.incrementAndGet();
                    }
                    return bean;
                }
            };
        }
    }
}
