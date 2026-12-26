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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@Import(ProviderAttemptTest.FakeProvider.class)
@TestPropertySource(properties = {
        "ANTHROPIC_API_KEY=test-key",
        "ANTHROPIC_MODEL=claude-opus-5-5",
        "nextora.workspace.purge-scheduler=false"
})
class ProviderAttemptTest {

    private static <T> TaskAdmission<T> admitted(T input) {
        return new TaskAdmission<>(input, 0, () -> true);
    }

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
    JdbcClient jdbc;

    @Autowired
    AtomicInteger providerCalls;

    @Autowired
    org.springframework.transaction.PlatformTransactionManager transactions;

    @Test
    void rejectsAnAmbientTransactionBeforeAdmission() throws Exception {
        var target = UUID.randomUUID();
        var id = UUID.randomUUID();
        var grant = issue(target, id);
        var transaction = new org.springframework.transaction.support.TransactionTemplate(transactions);
        int before = providerCalls.get();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> transaction.execute(status -> gateway.extractJob(
                        new TaskAction(target, id, grant.token(), grant.sessionId()),
                        () -> admitted(new ExtractionSource("sanitized posting")), draft -> true)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Provider tasks must start outside a transaction");
        assertThat(providerCalls).hasValue(before);
    }

    @Test
    void authorizedAttemptCompletesOnceAndReplays() throws Exception {
        UUID targetId = UUID.randomUUID();
        UUID actionId = UUID.randomUUID();
        Issued issued = issue(targetId, actionId);
        int before = providerCalls.get();
        var admissions = new AtomicInteger();
        var published = new AtomicInteger();
        TaskAction action = new TaskAction(targetId, actionId, issued.token(), issued.sessionId());

        TaskResult first = gateway.extractJob(
                action,
                () -> {
                    admissions.incrementAndGet();
                    return admitted(new ExtractionSource("sanitized posting"));
                },
                draft -> {
                    assertThat(draft.hiringCompany().value()).isEqualTo("Example");
                    assertThat(draft.hiringCompany().quote()).isEqualTo("Hiring Company: Example");
                    published.incrementAndGet();
                    return true;
                });

        assertThat(first.disposition()).isEqualTo("completed");
        assertThat(first.replayed()).isFalse();
        assertThat(first.callId()).isNotNull();
        assertThat(admissions).hasValue(1);
        assertThat(providerCalls).hasValue(before + 1);
        assertThat(published).hasValue(1);

        TaskResult replay = gateway.extractJob(
                action,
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
        assertThat(providerCalls).hasValue(before + 1);
        assertThat(published).hasValue(1);

        String metadata = jdbc.sql("""
                        SELECT purpose || '|' || provider || '|' || model || '|' || prompt_template_version
                            || '|' || outcome || '|' || input_tokens || '|' || output_tokens
                            || '|' || COALESCE(error_kind, '')
                        FROM llm_call_log WHERE id = :id
                        """)
                .param("id", first.callId())
                .query(String.class)
                .single();
        assertThat(metadata).isEqualTo("extract_job|Anthropic|claude-opus-5-5|v1|completed|11|7|");
        assertThat(metadata).doesNotContain("sanitized posting").doesNotContain("Hiring Company");
    }

    @Test
    void callLogContainsOnlyCurrentOwnersAttemptMetadata() throws Exception {
        UUID target = UUID.randomUUID();
        UUID action = UUID.randomUUID();
        var grant = issue(target, action);
        var result = gateway.extractJob(new TaskAction(target, action, grant.token(), grant.sessionId()),
                () -> admitted(new ExtractionSource("sanitized posting")), draft -> true);
        UUID other = UUID.randomUUID();
        UUID foreignAction = UUID.randomUUID();
        UUID foreignCall = UUID.randomUUID();
        jdbc.sql("INSERT INTO candidate (id) VALUES (:id)").param("id", other).update();
        jdbc.sql("""
                INSERT INTO llm_action (id, user_id, purpose, action_id, target_id, epoch, intent_fingerprint, disposition)
                VALUES (:id, :owner, 'extract_job', :id, :id, 1, 'fixture', 'completed')
                """).param("id", foreignAction).param("owner", other).update();
        jdbc.sql("""
                INSERT INTO llm_call_log (id, user_id, llm_action_id, attempt_ordinal, purpose, provider, model,
                                         prompt_template_version, latency_ms, outcome)
                VALUES (:id, :owner, :action, 1, 'extract_job', 'Anthropic', 'other-owner-sentinel', 'v1', 0, 'completed')
                """).param("id", foreignCall).param("owner", other).param("action", foreignAction).update();
        var logs = gateway.callLog();
        assertThat(logs).extracting(LlmCallLog::id).contains(result.callId()).doesNotContain(foreignCall);
        var log = logs.stream().filter(row -> row.id().equals(result.callId())).findFirst().orElseThrow();
        assertThat(log.promptTemplateVersion()).isEqualTo("v1");
        assertThat(log.inputTokens()).isEqualTo(11);
        assertThat(objectMapper.writeValueAsString(logs)).doesNotContain("sanitized posting", "Hiring Company",
                grant.token(), "other-owner-sentinel");
    }

    @Test
    void publicationRollbackIsRecordedWithoutAnotherSend() throws Exception {
        UUID target = UUID.randomUUID();
        UUID action = UUID.randomUUID();
        var grant = issue(target, action);
        int before = providerCalls.get();
        var result = gateway.extractJob(new TaskAction(target, action, grant.token(), grant.sessionId()),
                () -> admitted(new ExtractionSource("sanitized posting")),
                draft -> {
                    org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                            new org.springframework.transaction.support.TransactionSynchronization() {
                                @Override public void beforeCommit(boolean readOnly) {
                                    throw new IllegalStateException("publication cannot commit");
                                }
                            });
                    return true;
                });
        assertThat(result.disposition()).isEqualTo("failed");
        assertThat(providerCalls).hasValue(before + 1);
        assertThat(jdbc.sql("SELECT outcome || ':' || COALESCE(error_kind, '') FROM llm_call_log WHERE id = :id")
                .param("id", result.callId()).query(String.class).single()).isEqualTo("failed:PUBLICATION_FAILED");
        assertThat(jdbc.sql("SELECT disposition FROM llm_action WHERE action_id = :id")
                .param("id", action).query(String.class).single()).isEqualTo("failed");
    }

    @Test
    void invalidRepliesExhaustExactlyThreeLoggedAttempts() throws Exception {
        UUID target = UUID.randomUUID();
        UUID actionId = UUID.randomUUID();
        var grant = issue(target, actionId);
        int before = providerCalls.get();
        var result = gateway.extractJob(new TaskAction(target, actionId, grant.token(), grant.sessionId()),
                () -> admitted(new ExtractionSource("invalid-reply fixture")),
                draft -> { throw new AssertionError("invalid reply was published"); });
        assertThat(result.disposition()).isEqualTo("failed");
        assertThat(providerCalls).hasValue(before + 3);
        assertThat(jdbc.sql("""
                        SELECT attempt_ordinal || ':' || outcome || ':' || error_kind
                        FROM llm_call_log WHERE llm_action_id =
                        (SELECT id FROM llm_action WHERE action_id = :action) ORDER BY attempt_ordinal
                        """).param("action", actionId).query(String.class).list())
                .containsExactly("1:failed:INVALID_OUTPUT", "2:failed:INVALID_OUTPUT", "3:failed:INVALID_OUTPUT");
    }

    @Test
    void retryDoesNotSendAChangedInputSnapshot() throws Exception {
        UUID target = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        var grant = issue(target, id);
        var admissions = new AtomicInteger();
        int before = providerCalls.get();
        var result = gateway.extractJob(new TaskAction(target, id, grant.token(), grant.sessionId()),
                () -> admitted(new ExtractionSource(admissions.incrementAndGet() == 1 ? "invalid-reply fixture" : "sanitized posting")),
                draft -> { throw new AssertionError("obsolete request was published"); });
        assertThat(admissions).hasValue(2);
        assertThat(providerCalls).hasValue(before + 1);
        assertThat(result.disposition()).isEqualTo("discarded");
    }

    @Test
    void replyIsDiscardedWhenItsSourceClosesDuringDispatch() throws Exception {
        UUID target = UUID.randomUUID();
        UUID action = UUID.randomUUID();
        var grant = issue(target, action);
        var open = new java.util.concurrent.atomic.AtomicBoolean(true);
        providerHook.set(() -> open.set(false));
        try {
            var result = gateway.extractJob(new TaskAction(target, action, grant.token(), grant.sessionId()),
                    () -> new TaskAdmission<>(new ExtractionSource("sanitized posting"), 0, open::get),
                    draft -> { throw new AssertionError("closed source was published"); });
            assertThat(result.disposition()).isEqualTo("discarded");
            assertThat(jdbc.sql("SELECT outcome FROM llm_call_log WHERE id = :id")
                    .param("id", result.callId()).query(String.class).single()).isEqualTo("discarded");
        } finally {
            providerHook.set(null);
        }
    }

    @Test
    void duplicateWhileProviderIsBlockedDoesNotDispatchTwice() throws Exception {
        UUID target = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        var grant = issue(target, id);
        var action = new TaskAction(target, id, grant.token(), grant.sessionId());
        int before = providerCalls.get();
        var started = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        providerHook.set(() -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            started.countDown();
            try {
                assertThat(release.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        });
        try (var threads = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var first = threads.submit(() -> gateway.extractJob(action,
                    () -> admitted(new ExtractionSource("sanitized posting")), draft -> true));
            try {
                assertThat(started.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                assertThat(jdbc.sql("""
                                SELECT outcome FROM llm_call_log WHERE llm_action_id =
                                (SELECT id FROM llm_action WHERE action_id = :id)
                                """).param("id", id).query(String.class).single()).isEqualTo("started");
                var duplicate = threads.submit(() -> gateway.extractJob(action,
                        () -> { throw new AssertionError("duplicate was readmitted"); }, draft -> true));
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> duplicate.get(3, java.util.concurrent.TimeUnit.SECONDS))
                        .hasCauseInstanceOf(com.nextora.workspace.common.api.ConflictException.class)
                        .hasRootCauseMessage("ACTION_IN_PROGRESS");
            } finally {
                release.countDown();
            }
            assertThat(first.get(5, java.util.concurrent.TimeUnit.SECONDS).disposition()).isEqualTo("completed");
            assertThat(providerCalls).hasValue(before + 1);
        } finally {
            providerHook.set(null);
        }
    }

    @Test
    void resetDuringProviderCallDoesNotPublishOrRestoreRows() throws Exception {
        UUID target = UUID.randomUUID();
        UUID action = UUID.randomUUID();
        var grant = issue(target, action);
        var transaction = new org.springframework.transaction.support.TransactionTemplate(transactions);
        providerHook.set(() -> transaction.executeWithoutResult(status -> {
            assertThat(jdbc.sql("DELETE FROM llm_action WHERE action_id = :id").param("id", action).update()).isEqualTo(1);
            jdbc.sql("UPDATE workspace_state SET epoch = epoch + 1").update();
        }));
        try {
            var result = gateway.extractJob(new TaskAction(target, action, grant.token(), grant.sessionId()),
                    () -> admitted(new ExtractionSource("sanitized posting")),
                    draft -> { throw new AssertionError("reset workspace was published to"); });
            assertThat(result).isEqualTo(new TaskResult(null, "discarded", false));
            assertThat(jdbc.sql("SELECT count(*) FROM llm_action WHERE action_id = :id")
                    .param("id", action).query(Long.class).single()).isZero();
        } finally {
            providerHook.set(null);
        }
    }

    @Test
    void pendingPurgeTurnsLateSuccessIntoATerminalDiscard() throws Exception {
        UUID target = UUID.randomUUID();
        UUID action = UUID.randomUUID();
        var grant = issue(target, action);
        int before = providerCalls.get();
        providerHook.set(() -> jdbc.sql("UPDATE workspace_state SET purge_pending = TRUE").update());
        try {
            var result = gateway.extractJob(new TaskAction(target, action, grant.token(), grant.sessionId()),
                    () -> admitted(new ExtractionSource("sanitized posting")),
                    draft -> { throw new AssertionError("pending purge published provider output"); });
            assertThat(result).isEqualTo(new TaskResult(null, "discarded", false));
            assertThat(providerCalls).hasValue(before + 1);
            assertThat(jdbc.sql("""
                            SELECT count(*) FROM llm_call_log
                            WHERE llm_action_id=(SELECT id FROM llm_action WHERE action_id=:id)
                            """).param("id", action).query(Long.class).single()).isEqualTo(1);
        } finally {
            providerHook.set(null);
            jdbc.sql("UPDATE workspace_state SET purge_pending = FALSE").update();
        }
    }

    @Test
    void pendingPurgeTurnsLateFailureIntoATerminalDiscardWithoutRetry() throws Exception {
        UUID target = UUID.randomUUID();
        UUID action = UUID.randomUUID();
        var grant = issue(target, action);
        int before = providerCalls.get();
        providerHook.set(() -> {
            jdbc.sql("UPDATE workspace_state SET purge_pending = TRUE").update();
            throw new TaskProvider.Failure(TaskProvider.ErrorKind.TRANSIENT_HTTP);
        });
        try {
            var result = gateway.extractJob(new TaskAction(target, action, grant.token(), grant.sessionId()),
                    () -> admitted(new ExtractionSource("sanitized posting")),
                    draft -> { throw new AssertionError("pending purge published provider output"); });
            assertThat(result).isEqualTo(new TaskResult(null, "discarded", false));
            assertThat(providerCalls).hasValue(before + 1);
        } finally {
            providerHook.set(null);
            jdbc.sql("UPDATE workspace_state SET purge_pending = FALSE").update();
        }
    }

    @Autowired
    com.nextora.workspace.cv.CvService cvs;

    @Test
    void cvDeletionPreventsRetryAgainstTheActualCvGuard() throws Exception {
        var fixture = new org.springframework.core.io.ClassPathResource("cv/synthetic.pdf");
        var multipart = new org.springframework.util.LinkedMultiValueMap<String, Object>();
        multipart.add("file", fixture);
        int before = providerCalls.get();
        String uploaded = client().post().uri("/api/v1/cv-versions").contentType(MediaType.MULTIPART_FORM_DATA)
                .body(multipart).retrieve().body(String.class);
        var cv = UUID.fromString(objectMapper.readTree(uploaded).path("id").asString());
        UUID action = UUID.randomUUID();
        var grant = issue(cv, action, "suggest_evidence", "[\"extracted_cv_text\"]");
        UUID deleteId = UUID.randomUUID();
        var deletion = issue(cv, deleteId, "cv_delete", null);
        providerHook.set(() -> {
            var response = client().delete().uri("/api/v1/cv-versions/" + cv)
                    .header(HttpHeaders.COOKIE, "JSESSIONID=" + deletion.sessionId())
                    .header("X-Action-Id", deleteId.toString()).header("X-Confirmation-Token", deletion.token())
                    .retrieve().toBodilessEntity();
            assertThat(response.getStatusCode().value()).isEqualTo(202);
            throw new TaskProvider.Failure(TaskProvider.ErrorKind.TIMEOUT);
        });
        try {
            var result = gateway.suggestEvidence(new TaskAction(cv, action, grant.token(), grant.sessionId()),
                    () -> cvs.withSuggestionAdmission(cv, source -> new TaskAdmission<>(
                            new SuggestionSource(source.text()), source.epoch(), () -> cvs.publishIfAvailable(source, () -> {}))),
                    draft -> { throw new AssertionError("deleted CV was published"); });
            assertThat(result.disposition()).isEqualTo("discarded");
            assertThat(providerCalls).hasValue(before + 1);
            assertThat(jdbc.sql("SELECT error_kind FROM llm_call_log WHERE id = :id")
                    .param("id", result.callId()).query(String.class).single()).isEqualTo("TIMEOUT");
        } finally {
            providerHook.set(null);
        }
    }

    @Test
    void restartInterruptsStrandedAttemptsWithoutResending(@org.junit.jupiter.api.io.TempDir java.nio.file.Path root)
            throws Exception {
        UUID target = UUID.randomUUID();
        UUID actionId = UUID.randomUUID();
        var grant = issue(target, actionId);
        var action = new TaskAction(target, actionId, grant.token(), grant.sessionId());
        providerHook.set(() -> { throw new AssertionError("simulated process stop"); });
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> gateway.extractJob(action,
                            () -> admitted(new ExtractionSource("sanitized posting")), draft -> true))
                    .isInstanceOf(AssertionError.class).hasMessage("simulated process stop");
        } finally {
            providerHook.set(null);
        }
        try (var restarted = new org.springframework.boot.builder.SpringApplicationBuilder(
                com.nextora.workspace.WorkspaceApplication.class).run("--server.port=0",
                "--spring.datasource.url=" + postgres.getJdbcUrl(),
                "--spring.datasource.username=" + postgres.getUsername(),
                "--spring.datasource.password=" + postgres.getPassword(),
                "--nextora.cv.root=" + root.resolve("files"), "--nextora.cv.scratch=" + root.resolve("scratch"),
                "--ANTHROPIC_API_KEY=test-key", "--ANTHROPIC_MODEL=claude-opus-5-5")) {
            var replay = restarted.getBean(LlmGateway.class).extractJob(action,
                    () -> { throw new AssertionError("interrupted action was readmitted"); }, draft -> true);
            assertThat(replay.replayed()).isTrue();
            assertThat(replay.disposition()).isEqualTo("interrupted");
            assertThat(jdbc.sql("SELECT outcome FROM llm_call_log WHERE id = :id")
                    .param("id", replay.callId()).query(String.class).single()).isEqualTo("interrupted");
        }
    }

    @Autowired
    java.util.concurrent.atomic.AtomicReference<Runnable> providerHook;

    @Test
    void suggestionsSendOnlyExtractedTextAndReturnProposals() throws Exception {
        UUID target = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        var grant = issue(target, id, "suggest_evidence", "[\"extracted_cv_text\"]");
        AtomicInteger published = new AtomicInteger();
        var result = gateway.suggestEvidence(new TaskAction(target, id, grant.token(), grant.sessionId()),
                () -> admitted(new SuggestionSource("extracted text only")), draft -> {
                    assertThat(draft.items()).singleElement().satisfies(item -> {
                        assertThat(item.kind()).isEqualTo("project");
                        assertThat(item.title()).isEqualTo("Synthetic project");
                    });
                    published.incrementAndGet();
                    return true;
                });
        assertThat(result.disposition()).isEqualTo("completed");
        assertThat(published).hasValue(1);
    }

    @Test
    void fitSendsOnlyRequirementsAndEvidenceClaims() throws Exception {
        UUID target = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        var grant = issue(target, id, "map_requirements", "[\"job_requirements\",\"confirmed_evidence\"]");
        var requirement = UUID.fromString("b901de4e-78c7-4d40-8a0e-fc0f75f7b73a");
        var evidence = UUID.fromString("c901de4e-78c7-4d40-8a0e-fc0f75f7b73a");
        var result = gateway.mapRequirements(new TaskAction(target, id, grant.token(), grant.sessionId()),
                () -> admitted(new FitSource(java.util.List.of(new FitSource.Requirement(requirement, "Write reports")),
                        java.util.List.of(new FitSource.Claim(evidence, "project", "Report", "Wrote a report")))),
                draft -> {
                    assertThat(draft.mappings()).singleElement().satisfies(row -> {
                        assertThat(row.requirementId()).isEqualTo(requirement);
                        assertThat(row.evidenceIds()).containsExactly(evidence);
                    });
                    return true;
                });
        assertThat(result.disposition()).isEqualTo("completed");
    }

    private Issued issue(UUID targetId, UUID actionId) throws Exception {
        return issue(targetId, actionId, "extract_job", "[\"sanitized_job_text\"]");
    }

    private Issued issue(UUID targetId, UUID actionId, String purpose, String categories) throws Exception {
        var session = client()
                .get()
                .uri("/api/v1/confirmations/session")
                .header("X-Nextora-Interaction", "browser")
                .retrieve()
                .toEntity(String.class);
        String cookie = session.getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";")[0];
        String csrf = objectMapper.readTree(session.getBody()).get("csrfToken").asString();
        String body = client()
                .post()
                .uri("/api/v1/confirmations")
                .header(HttpHeaders.COOKIE, cookie)
                .header("X-CSRF-Token", csrf)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"purpose\":\"" + purpose + "\",\"resourceId\":\"" + targetId
                        + "\",\"actionId\":\"" + actionId
                        + "\",\"intent\":" + (categories == null ? "{}" :
                        "{\"provider\":\"Anthropic\",\"model\":\"claude-opus-5-5\","
                                + "\"disclosureVersion\":1,\"categories\":" + categories + "}") + "}")
                .retrieve()
                .body(String.class);
        return new Issued(
                objectMapper.readTree(body).get("confirmationToken").asString(),
                cookie.substring(cookie.indexOf('=') + 1));
    }

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    private record Issued(String token, String sessionId) {}

    @TestConfiguration
    static class FakeProvider {
        @Bean
        AtomicInteger providerCalls() {
            return new AtomicInteger();
        }

        @Bean
        java.util.concurrent.atomic.AtomicReference<Runnable> providerHook() {
            return new java.util.concurrent.atomic.AtomicReference<>();
        }

        @Bean
        @Primary
        TaskProvider provider(AtomicInteger providerCalls, java.util.concurrent.atomic.AtomicReference<Runnable> providerHook) {
            return (task, input, timeout) -> {
                providerCalls.incrementAndGet();
                var hook = providerHook.get();
                if (hook != null) hook.run();
                if (input.equals("invalid-reply fixture")) return new TaskProvider.ProviderReply("{}", 3, 2);
                if (task.equals("suggest_evidence")) {
                    assertThat(input).isEqualTo("extracted text only");
                    return new TaskProvider.ProviderReply("""
                            {"items":[{"kind":"project","title":"Synthetic project","description":"A test project",
                                       "organization":null,"startDate":null,"endDate":null}]}
                            """, 5, 6);
                }
                if (task.equals("map_requirements")) {
                    assertThat(new ObjectMapper().readTree(input)).isEqualTo(new ObjectMapper().readTree("""
                            {"requirements":[{"id":"b901de4e-78c7-4d40-8a0e-fc0f75f7b73a","text":"Write reports"}],
                             "evidence":[{"id":"c901de4e-78c7-4d40-8a0e-fc0f75f7b73a","kind":"project",
                                          "title":"Report","description":"Wrote a report"}]}
                            """));
                    return new TaskProvider.ProviderReply("""
                            {"mappings":[{"requirementId":"b901de4e-78c7-4d40-8a0e-fc0f75f7b73a","support":"direct",
                             "evidenceIds":["c901de4e-78c7-4d40-8a0e-fc0f75f7b73a"],"note":"Wrote a report."}]}
                            """, 4, 5);
                }
                if (!"extract_job".equals(task) || !"sanitized posting".equals(input)) {
                    throw new IllegalArgumentException("unexpected provider input");
                }
                return new TaskProvider.ProviderReply("""
                        {"title":null,"hiringCompany":{"value":"Example","quote":"Hiring Company: Example"},
                         "posterName":null,"posterType":null,"district":null,"workMode":null,
                         "salaryMinHkdMonthly":null,"salaryMaxHkdMonthly":null,"deadline":null,
                         "employmentType":null,"experienceLevel":null,
                         "conditions":[],"requirements":[]}
                        """, 11, 7);
            };
        }
    }
}
