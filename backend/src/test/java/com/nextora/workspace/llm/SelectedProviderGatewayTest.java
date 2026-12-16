package com.nextora.workspace.llm;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.common.api.ConflictException;
import com.nextora.workspace.common.approval.ConfirmationStore;
import com.nextora.workspace.common.approval.ConfirmationVerifier;
import com.nextora.workspace.common.approval.IntentFingerprint;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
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
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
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

    @TestBean(name = "deepseek", methodName = "deepSeekLoopbackFactory", enforceOverride = true)
    ProviderConfiguration.TaskProviderFactory deepSeekFactory;

    static ProviderConfiguration.TaskProviderFactory deepSeekLoopbackFactory() {
        return (key, model, templates) -> {
            var recorder = DeepSeekFixture.RECORDER;
            recorder.constructions.incrementAndGet();
            recorder.createdWithKey = key;
            recorder.createdWithModel = model;
            return DeepSeekTaskProvider.forLoopback(key, model, templates, DeepSeekFixture.ORIGIN);
        };
    }

    @AfterAll
    static void stopLoopbackProviderFixture() {
        DeepSeekFixture.stop();
    }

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
        return issueValidGrant(session, "extract_job", resourceId, actionId, "[\"sanitized_job_text\"]");
    }

    private String issueValidGrant(BrowserSession session, String purpose, UUID resourceId, UUID actionId,
                                   String categories) {
        String issued = issue(session, providerIntent(purpose, resourceId, actionId,
                "DeepSeek", "deepseek-v4-pro", categories));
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

    @Test
    void suggestEvidenceCompletesThroughDeepSeekAdapterWithOnlyExtractedCvText() throws Exception {
        BrowserSession session = newSession();
        UUID resourceId = UUID.randomUUID();
        UUID actionId = UUID.randomUUID();
        String token = issueValidGrant(session, "suggest_evidence", resourceId, actionId,
                "[\"extracted_cv_text\"]");
        int sendsBefore = recorder.sends.get();
        int requestsBefore = recorder.requests.size();
        var published = new AtomicInteger();
        TaskResult result = gateway.suggestEvidence(
                new TaskAction(resourceId, actionId, token, session.sessionId()),
                () -> admitted(new SuggestionSource("extracted text only")),
                draft -> {
                    assertThat(draft.items()).singleElement().satisfies(item -> {
                        assertThat(item.kind()).isEqualTo("project");
                        assertThat(item.title()).isEqualTo("Synthetic project");
                    });
                    published.incrementAndGet();
                    return true;
                });
        assertThat(result.disposition()).isEqualTo("completed");
        assertThat(result.replayed()).isFalse();
        assertThat(published).hasValue(1);
        assertThat(recorder.sends).hasValue(sendsBefore + 1);
        assertThat(recorder.requests).hasSize(requestsBefore + 1);
        var wire = recorder.requests.getLast();
        assertThat(wire.method()).isEqualTo("POST");
        assertThat(wire.path()).isEqualTo("/anthropic/v1/messages");
        assertThat(wire.authorization()).isEqualTo("Bearer deepseek-key");
        assertThat(wire.apiKeyHeader()).isNull();
        assertThat(wire.model()).isEqualTo("deepseek-v4-pro");
        assertThat(wire.thinking()).isEqualTo("disabled");
        assertThat(wire.system()).startsWith(DeepSeekFixture.TEMPLATES.forPurpose("suggest_evidence").system())
                .contains("JSON only")
                .doesNotContain("extracted text only");
        assertThat(wire.input()).isEqualTo("extracted text only");
        assertThat(callSummary(actionId)).isEqualTo("DeepSeek|deepseek-v4-pro|14|7");
    }

    @Test
    void mapRequirementsCompletesThroughDeepSeekAdapterWithOnlyRequirementsAndEvidence() throws Exception {
        BrowserSession session = newSession();
        UUID resourceId = UUID.randomUUID();
        UUID actionId = UUID.randomUUID();
        String token = issueValidGrant(session, "map_requirements", resourceId, actionId,
                "[\"job_requirements\",\"confirmed_evidence\"]");
        var requirement = UUID.fromString("b901de4e-78c7-4d40-8a0e-fc0f75f7b73a");
        var evidence = UUID.fromString("c901de4e-78c7-4d40-8a0e-fc0f75f7b73a");
        int sendsBefore = recorder.sends.get();
        int requestsBefore = recorder.requests.size();
        var published = new AtomicInteger();
        TaskResult result = gateway.mapRequirements(
                new TaskAction(resourceId, actionId, token, session.sessionId()),
                () -> admitted(new FitSource(
                        List.of(new FitSource.Requirement(requirement, "Write reports")),
                        List.of(new FitSource.Claim(evidence, "project", "Report", "Wrote a report")))),
                draft -> {
                    assertThat(draft.mappings()).singleElement().satisfies(row -> {
                        assertThat(row.requirementId()).isEqualTo(requirement);
                        assertThat(row.evidenceIds()).containsExactly(evidence);
                    });
                    published.incrementAndGet();
                    return true;
                });
        assertThat(result.disposition()).isEqualTo("completed");
        assertThat(published).hasValue(1);
        assertThat(recorder.sends).hasValue(sendsBefore + 1);
        assertThat(recorder.requests).hasSize(requestsBefore + 1);
        var wire = recorder.requests.getLast();
        assertThat(wire.model()).isEqualTo("deepseek-v4-pro");
        assertThat(wire.thinking()).isEqualTo("disabled");
        assertThat(wire.system()).startsWith(DeepSeekFixture.TEMPLATES.forPurpose("map_requirements").system())
                .contains("JSON only")
                .doesNotContain("Write reports");
        assertThat(objectMapper.readTree(wire.input())).isEqualTo(objectMapper.readTree("""
                {"requirements":[{"id":"b901de4e-78c7-4d40-8a0e-fc0f75f7b73a","text":"Write reports"}],
                 "evidence":[{"id":"c901de4e-78c7-4d40-8a0e-fc0f75f7b73a","kind":"project",
                              "title":"Report","description":"Wrote a report"}]}
                """));
        assertThat(callSummary(actionId)).isEqualTo("DeepSeek|deepseek-v4-pro|14|7");
    }

    @Test
    void schemaViolatingRepliesAreRetriedAtMostTwiceThenFail() throws Exception {
        BrowserSession session = newSession();
        UUID resourceId = UUID.randomUUID();
        UUID actionId = UUID.randomUUID();
        String token = issueValidExtractGrant(session, resourceId, actionId);
        int sendsBefore = recorder.sends.get();
        recorder.alwaysInvalid.set(true);
        try {
            var admissions = new AtomicInteger();
            var published = new AtomicInteger();
            TaskResult result = gateway.extractJob(
                    new TaskAction(resourceId, actionId, token, session.sessionId()),
                    () -> {
                        admissions.incrementAndGet();
                        return admitted(new ExtractionSource("sanitized posting"));
                    },
                    draft -> {
                        published.incrementAndGet();
                        return true;
                    });

            assertThat(result.disposition()).isEqualTo("failed");
            assertThat(result.replayed()).isFalse();
            assertThat(recorder.sends).hasValue(sendsBefore + 3);
            assertThat(admissions).hasValue(3);
            assertThat(published).hasValue(0);

            List<String> rows = jdbc.sql("""
                            SELECT log.attempt_ordinal || '|' || log.provider || '|' || log.model || '|' || log.outcome
                                || '|' || COALESCE(log.error_kind, '') || '|' || log.prompt_template_version
                                || '|' || log.input_tokens || '|' || log.output_tokens
                            FROM llm_call_log log
                            JOIN llm_action act ON act.id = log.llm_action_id AND act.user_id = log.user_id
                            WHERE log.user_id = :owner AND act.action_id = :action
                            ORDER BY log.attempt_ordinal
                            """)
                    .param("owner", currentUser.userId()).param("action", actionId)
                    .query(String.class).list();
            assertThat(rows).containsExactly(
                    "1|DeepSeek|deepseek-v4-pro|failed|INVALID_OUTPUT|v1|14|7",
                    "2|DeepSeek|deepseek-v4-pro|failed|INVALID_OUTPUT|v1|14|7",
                    "3|DeepSeek|deepseek-v4-pro|failed|INVALID_OUTPUT|v1|14|7");
            assertThat(String.join("\n", rows))
                    .doesNotContain("deepseek-key")
                    .doesNotContain("sanitized posting");
        } finally {
            recorder.alwaysInvalid.set(false);
        }
    }

    private String callSummary(UUID actionId) {
        return jdbc.sql("""
                        SELECT log.provider || '|' || log.model || '|' || log.input_tokens || '|' || log.output_tokens
                        FROM llm_call_log log
                        JOIN llm_action act ON act.id = log.llm_action_id AND act.user_id = log.user_id
                        WHERE log.user_id = :owner AND act.action_id = :action
                        """)
                .param("owner", currentUser.userId()).param("action", actionId)
                .query(String.class).single();
    }

    @TestConfiguration
    static class DeepSeekFixture {
        static final ObjectMapper JSON = new ObjectMapper();
        static final TaskTemplates TEMPLATES = new TaskTemplates();
        static final Recorder RECORDER = new Recorder();
        static final HttpServer SERVER = startServer();
        static final URI ORIGIN = URI.create("http://127.0.0.1:" + SERVER.getAddress().getPort());
        static final String VALID_SUGGEST_EVIDENCE = """
                {"items":[{"kind":"project","title":"Synthetic project","description":"A test project",
                  "organization":null,"startDate":null,"endDate":null}]}
                """;
        static final String VALID_MAP_REQUIREMENTS = """
                {"mappings":[{"requirementId":"b901de4e-78c7-4d40-8a0e-fc0f75f7b73a","support":"direct",
                  "evidenceIds":["c901de4e-78c7-4d40-8a0e-fc0f75f7b73a"],"note":"Wrote a report."}]}
                """;

        static final class Recorder {
            final AtomicInteger constructions = new AtomicInteger();
            final AtomicInteger sends = new AtomicInteger();
            final AtomicInteger claudeConstructions = new AtomicInteger();
            final AtomicBoolean invalidOnce = new AtomicBoolean(false);
            final AtomicBoolean alwaysInvalid = new AtomicBoolean(false);
            final List<CapturedRequest> requests = new CopyOnWriteArrayList<>();
            volatile String createdWithKey;
            volatile String createdWithModel;
        }

        record CapturedRequest(String method, String path, String authorization, String apiKeyHeader,
                               String model, String thinking, String system, String input) {}

        static HttpServer startServer() {
            try {
                var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                server.createContext("/anthropic/v1/messages", DeepSeekFixture::handle);
                server.start();
                return server;
            } catch (IOException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        static void stop() {
            SERVER.stop(0);
        }

        private static void handle(HttpExchange exchange) throws IOException {
            var recorder = RECORDER;
            recorder.sends.incrementAndGet();
            String bodyText;
            try (var body = exchange.getRequestBody()) {
                bodyText = new String(body.readAllBytes(), StandardCharsets.UTF_8);
            }
            var body = JSON.readTree(bodyText);
            String system = body.path("system").asString();
            String input = body.path("messages").get(0).path("content").asString();
            recorder.requests.add(new CapturedRequest(
                    exchange.getRequestMethod(), exchange.getRequestURI().getRawPath(),
                    exchange.getRequestHeaders().getFirst("authorization"),
                    exchange.getRequestHeaders().getFirst("x-api-key"),
                    body.path("model").asString(), body.path("thinking").path("type").asString(),
                    system, input));
            String text;
            if (recorder.alwaysInvalid.get() || recorder.invalidOnce.compareAndSet(true, false)) {
                text = "{}";
            } else {
                String purpose = purposeOf(system);
                text = switch (purpose) {
                    case "extract_job" -> VALID_EXTRACT_JOB;
                    case "suggest_evidence" -> VALID_SUGGEST_EVIDENCE;
                    case "map_requirements" -> VALID_MAP_REQUIREMENTS;
                    default -> throw new IOException("unexpected task prompt");
                };
            }
            // The echoed model deliberately differs from the configured one: identity must come from settings.
            String response = """
                    {"id":"msg_fixture","type":"message","model":"provider-echo-model","role":"assistant",
                     "content":[{"type":"text","text":%s}],"stop_reason":"end_turn","stop_sequence":null,
                     "usage":{"input_tokens":11,"cache_read_input_tokens":3,"output_tokens":7}}
                    """.formatted(JSON.writeValueAsString(text));
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (exchange; var output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        }

        private static String purposeOf(String system) {
            for (String purpose : List.of("extract_job", "suggest_evidence", "map_requirements")) {
                if (system.startsWith(TEMPLATES.forPurpose(purpose).system())) return purpose;
            }
            return "unknown";
        }

        @Bean
        Recorder deepSeekRecorder() {
            return RECORDER;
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
