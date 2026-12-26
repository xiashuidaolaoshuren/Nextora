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
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@Import(EvidenceFitApiTest.FakeProvider.class)
@TestPropertySource(properties = {"ANTHROPIC_API_KEY=test-key", "ANTHROPIC_MODEL=claude-opus-5-5"})
class EvidenceFitApiTest {
    @Container @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired FakeState fake;
    @Autowired org.springframework.jdbc.core.simple.JdbcClient jdbc;

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void publishesAFactualQuotedMetricButRejectsAnAggregateJudgmentEvenWhenQuoted() throws Exception {
        JsonNode job = createJob("Grow sales.", List.of("Grow sales"));
        UUID jobId = UUID.fromString(job.get("id").asText());
        UUID requirementId = UUID.fromString(job.get("requirements").get(0).get("id").asText());
        JsonNode evidence = createEvidence("experience", "Sales growth", "Raised sales by 20% in one year.", "Fictional Co");
        UUID evidenceId = UUID.fromString(evidence.get("id").asText());
        fake.reply.set("""
                {"mappings":[{"requirementId":"%s","support":"direct","evidenceIds":["%s"],
                "note":"Raised sales by 20%% in one year."}]}
                """.formatted(requirementId, evidenceId));
        String cookie = interaction();
        UUID action = UUID.randomUUID();
        String token = grant(cookie, jobId, action);

        JsonNode accepted = refresh(cookie, jobId, action, token).get("fit");
        assertThat(accepted.get("state").asText()).isEqualTo("current");
        assertThat(accepted.get("mappings").get(0).get("support").asText()).isEqualTo("direct");
        assertThat(accepted.get("mappings").get(0).get("note").asText()).isEqualTo("Raised sales by 20% in one year.");

        JsonNode secondJob = createJob("Judge sales fit.", List.of("Judge sales fit"));
        UUID secondJobId = UUID.fromString(secondJob.get("id").asText());
        UUID secondRequirement = UUID.fromString(secondJob.get("requirements").get(0).get("id").asText());
        JsonNode secondEvidence = createEvidence("experience", "Review", "Overall fit score is 80%.", "Fictional Co");
        UUID secondEvidenceId = UUID.fromString(secondEvidence.get("id").asText());
        fake.reply.set("""
                {"mappings":[{"requirementId":"%s","support":"direct","evidenceIds":["%s"],
                "note":"Overall fit score is 80%%."}]}
                """.formatted(secondRequirement, secondEvidenceId));
        UUID secondAction = UUID.randomUUID();
        String secondToken = grant(cookie, secondJobId, secondAction);
        JsonNode rejected = refresh(cookie, secondJobId, secondAction, secondToken).get("fit");
        assertThat(rejected.get("mappings").get(0).get("support").asText()).isEqualTo("unable_to_assess");
        assertThat(rejected.get("mappings").get(0).hasNonNull("note")).isFalse();
        assertThat(rejected.get("mappings").get(0).get("reasonCode").asText()).isEqualTo("FIT_NOTE_INVALID");
    }

    @Test
    void malformedOrInjectedRefreshBodiesAreRejectedBeforeAnyWork() throws Exception {
        int callsBefore = fake.calls.get();
        UUID jobId = createJob("SQL required.", List.of("SQL")).get("id").asText().transform(UUID::fromString);
        UUID action = UUID.randomUUID();
        List<String> bodies = List.of(
                "{\"actionId\":\"" + action + "\",\"confirmationToken\":\"token\",\"mappings\":[]}",
                "{\"actionId\":\"" + action + "\",\"confirmationToken\":\"token\"} trailing",
                "{\"actionId\":\"not-a-uuid\",\"confirmationToken\":\"token\"}",
                "{\"actionId\":\"" + action + "\",\"confirmationToken\":\"  \"}",
                "[]");

        for (String body : bodies) {
            RestClientResponseException error = catchError(() -> client().post()
                    .uri("/api/v1/jobs/{id}/match/evidence-fit", jobId)
                    .contentType(MediaType.APPLICATION_JSON).body(body)
                    .retrieve().toBodilessEntity());
            assertThat(error.getStatusCode().value()).isEqualTo(400);
            assertThat(error.getResponseHeaders().getContentType())
                    .hasToString(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            JsonNode problem = json.readTree(error.getResponseBodyAsString());
            assertThat(problem.get("code").asText()).isEqualTo("VALIDATION_FAILED");
            assertThat(problem.get("errors").get(0).get("field").asText()).isEqualTo("body");
            assertThat(problem.get("errors").get(0).get("code").asText()).isEqualTo("INVALID_EVIDENCE_FIT_REQUEST");
        }
        assertThat(fake.calls).hasValue(callsBefore);
    }

    @Test
    void explicitRefreshSendsMinimalInputsPublishesAndReplaysWithoutASecondCall() throws Exception {
        JsonNode job = createJob("SECRET raw ad: Apply by email. Internal notes must not leave.", List.of("SQL and Python"));
        UUID jobId = UUID.fromString(job.get("id").asText());
        UUID requirementId = UUID.fromString(job.get("requirements").get(0).get("id").asText());
        JsonNode evidence = createEvidence("skill", "SQL", "Built relational queries", "SECRET employer");
        UUID evidenceId = UUID.fromString(evidence.get("id").asText());
        fake.reply.set("""
                {"mappings":[{"requirementId":"%s","support":"direct","evidenceIds":["%s"],
                "note":"Built relational queries."}]}
                """.formatted(requirementId, evidenceId));
        String cookie = interaction();
        UUID action = UUID.randomUUID();
        String token = grant(cookie, jobId, action);
        int callsBefore = fake.calls.get();

        JsonNode result = refresh(cookie, jobId, action, token);

        assertThat(result.get("disposition").asText()).isEqualTo("completed");
        assertThat(result.get("replayed").asBoolean()).isFalse();
        assertThat(result.hasNonNull("callId")).isTrue();
        JsonNode fit = result.get("fit");
        assertThat(fit.get("state").asText()).isEqualTo("current");
        assertThat(fit.get("refreshing").asBoolean()).isFalse();
        assertThat(fit.get("refreshSequence").asLong()).isEqualTo(1);
        assertThat(fit.get("computedAt").isNull()).isFalse();
        assertThat(fit.get("mappings")).hasSize(1);
        JsonNode row = fit.get("mappings").get(0);
        assertThat(row.get("requirementId").asText()).isEqualTo(requirementId.toString());
        assertThat(row.get("support").asText()).isEqualTo("direct");
        assertThat(row.get("evidenceIds").get(0).asText()).isEqualTo(evidenceId.toString());
        assertThat(row.get("note").asText()).isEqualTo("Built relational queries.");
        assertThat(fit.has("previous")).isFalse();

        assertThat(fake.calls).hasValue(callsBefore + 1);
        JsonNode sent = json.readTree(fake.inputs.getLast());
        assertThat(sent.propertyNames()).containsExactlyInAnyOrder("requirements", "evidence");
        assertThat(sent.get("requirements")).hasSize(1);
        assertThat(sent.get("requirements").get(0).propertyNames())
                .containsExactlyInAnyOrder("id", "text");
        assertThat(sent.get("requirements").get(0).get("text").asText()).isEqualTo("SQL and Python");
        assertThat(sent.get("evidence")).isNotEmpty();
        JsonNode sentEvidence = null;
        for (JsonNode item : sent.get("evidence")) {
            assertThat(item.propertyNames()).containsExactlyInAnyOrder("id", "kind", "title", "description");
            assertThat(item.has("organization")).isFalse();
            if (evidenceId.toString().equals(item.get("id").asText())) sentEvidence = item;
        }
        assertThat(sentEvidence).isNotNull();
        assertThat(sentEvidence.get("title").asText()).isEqualTo("SQL");
        assertThat(sentEvidence.get("description").asText()).isEqualTo("Built relational queries");
        assertThat(fake.inputs.getLast()).doesNotContain("SECRET");

        JsonNode fetched = json.readTree(client().get().uri("/api/v1/jobs/{id}/match", jobId)
                .retrieve().toEntity(String.class).getBody()).get("fit");
        assertThat(fetched).isEqualTo(fit);
        UUID storedCall = jdbc.sql("""
                SELECT model_call_id FROM evidence_fit_attempt
                WHERE user_id = (SELECT user_id FROM job WHERE id=:job) AND job_id=:job AND refresh_sequence=1
                """).param("job", jobId).query(UUID.class).single();
        assertThat(storedCall.toString()).isEqualTo(result.get("callId").asText());

        JsonNode replay = refresh(cookie, jobId, action, token);
        assertThat(replay.get("replayed").asBoolean()).isTrue();
        assertThat(replay.get("disposition").asText()).isEqualTo("completed");
        assertThat(replay.get("callId").asText()).isEqualTo(result.get("callId").asText());
        assertThat(replay.get("fit")).isEqualTo(fit);
        assertThat(fake.calls).hasValue(callsBefore + 1);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM evidence_fit_attempt WHERE job_id=:job")
                .param("job", jobId).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void refreshRefusesMissingRequirementsWithoutDispatchOrSequence() throws Exception {
        UUID jobId = UUID.fromString(createJob("No requirements here.", List.of()).get("id").asText());
        String cookie = interaction();
        UUID action = UUID.randomUUID();
        String token = grant(cookie, jobId, action);
        int callsBefore = fake.calls.get();

        RestClientResponseException error = catchError(() -> client().post()
                .uri("/api/v1/jobs/{id}/match/evidence-fit", jobId)
                .header(HttpHeaders.COOKIE, cookie).contentType(MediaType.APPLICATION_JSON)
                .body("{\"actionId\":\"" + action + "\",\"confirmationToken\":\"" + token + "\"}")
                .retrieve().toBodilessEntity());

        assertThat(error.getStatusCode().value()).isEqualTo(409);
        assertThat(json.readTree(error.getResponseBodyAsString()).get("code").asText())
                .isEqualTo("FIT_INPUTS_CHANGED");
        assertThat(fake.calls).hasValue(callsBefore);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM evidence_fit_attempt WHERE job_id=:job")
                .param("job", jobId).query(Integer.class).single()).isZero();
        JsonNode fit = json.readTree(client().get().uri("/api/v1/jobs/{id}/match", jobId)
                .retrieve().toEntity(String.class).getBody()).get("fit");
        assertThat(fit.get("state").asText()).isEqualTo("unable_to_assess");
        assertThat(fit.get("reasonCode").asText()).isEqualTo("FIT_REQUIREMENTS_MISSING");
        assertThat(fit.get("refreshSequence").asLong()).isZero();
    }

    @Test
    void mixedCitationsKeepValidSiblingAndRejectUnconfirmedForeignOrUnknownEvidence() throws Exception {
        JsonNode job = createJob("Unverified citations.", List.of("A", "B", "C", "D", "E"));
        UUID jobId = UUID.fromString(job.get("id").asText());
        List<UUID> reqIds = new java.util.ArrayList<>();
        for (JsonNode requirement : job.get("requirements")) reqIds.add(UUID.fromString(requirement.get("id").asText()));
        UUID owner = jdbc.sql("SELECT user_id FROM job WHERE id=:job").param("job", jobId).query(UUID.class).single();
        UUID foreignOwner = UUID.randomUUID();
        jdbc.sql("INSERT INTO candidate (id) VALUES (:id) ON CONFLICT DO NOTHING").param("id", foreignOwner).update();
        jdbc.sql("""
                INSERT INTO workspace_state (user_id, epoch) VALUES (:id, 1) ON CONFLICT (user_id) DO NOTHING
                """).param("id", foreignOwner).update();

        UUID valid = UUID.randomUUID();
        insertEvidenceRow(owner, valid, "confirmed");
        UUID suggested = insertEvidenceRow(owner, UUID.randomUUID(), "suggested");
        UUID rejected = insertEvidenceRow(owner, UUID.randomUUID(), "rejected");
        UUID foreign = UUID.randomUUID();
        insertEvidenceRow(foreignOwner, foreign, "confirmed");
        UUID unknown = UUID.randomUUID();
        fake.reply.set("""
                {"mappings":[
                  {"requirementId":"%s","support":"direct","evidenceIds":["%s"],"note":"Suggested only."},
                  {"requirementId":"%s","support":"direct","evidenceIds":["%s"],"note":"Rejected only."},
                  {"requirementId":"%s","support":"transferable","evidenceIds":["%s"],"note":"Foreign only."},
                  {"requirementId":"%s","support":"direct","evidenceIds":["%s"],"note":"Missing only."},
                  {"requirementId":"%s","support":"direct","evidenceIds":["%s"],"note":"Confirmed sibling."}
                ]}
                """.formatted(reqIds.get(0), suggested, reqIds.get(1), rejected, reqIds.get(2), foreign,
                reqIds.get(3), unknown, reqIds.get(4), valid));
        String cookie = interaction();
        UUID action = UUID.randomUUID();
        String token = grant(cookie, jobId, action);

        JsonNode fit = refresh(cookie, jobId, action, token).get("fit");

        assertThat(fit.get("state").asText()).isEqualTo("current");
        JsonNode rows = fit.get("mappings");
        assertThat(rows).hasSize(5);
        for (int i = 0; i < 4; i++) {
            JsonNode row = rowFor(rows, reqIds.get(i));
            assertThat(row.get("support").asText()).isEqualTo("unable_to_assess");
            assertThat(row.get("reasonCode").asText()).isEqualTo("FIT_CITATION_INVALID");
            assertThat(row.get("evidenceIds")).isEmpty();
            assertThat(row.has("note")).isFalse();
        }
        JsonNode sibling = rowFor(rows, reqIds.get(4));
        assertThat(sibling.get("support").asText()).isEqualTo("direct");
        assertThat(sibling.get("evidenceIds").get(0).asText()).isEqualTo(valid.toString());
        assertThat(sibling.get("note").asText()).isEqualTo("Confirmed sibling.");
    }

    @Test
    void invalidOnlyAssessmentStaysUnableToAssessWithDiagnosticRows() throws Exception {
        JsonNode job = createJob("Invalid only.", List.of("A", "B"));
        UUID jobId = UUID.fromString(job.get("id").asText());
        UUID r1 = UUID.fromString(job.get("requirements").get(0).get("id").asText());
        UUID r2 = UUID.fromString(job.get("requirements").get(1).get("id").asText());
        UUID owner = jdbc.sql("SELECT user_id FROM job WHERE id=:job").param("job", jobId).query(UUID.class).single();
        UUID confirmed = insertEvidenceRow(owner, UUID.randomUUID(), "confirmed");
        fake.reply.set("""
                {"mappings":[
                  {"requirementId":"%s","support":"none","evidenceIds":["%s"],"note":"Contradiction."},
                  {"requirementId":"%s","support":"direct","evidenceIds":["%s"],"note":"Unknown claim."}
                ]}
                """.formatted(r1, confirmed, r2, UUID.randomUUID()));
        String cookie = interaction();
        UUID action = UUID.randomUUID();
        String token = grant(cookie, jobId, action);

        JsonNode fit = refresh(cookie, jobId, action, token).get("fit");

        assertThat(fit.get("state").asText()).isEqualTo("unable_to_assess");
        assertThat(fit.get("reasonCode").asText()).isEqualTo("FIT_MAPPING_INVALID");
        assertThat(fit.get("mappings")).hasSize(2);
        for (JsonNode row : fit.get("mappings")) {
            assertThat(row.get("support").asText()).isEqualTo("unable_to_assess");
            assertThat(row.get("evidenceIds")).isEmpty();
            assertThat(row.has("note")).isFalse();
        }
        assertThat(fit.get("computedAt").isNull()).isFalse();
        assertThat(fit.get("mappings").get(0).get("reasonCode").asText()).isEqualTo("FIT_CITATION_INVALID");
    }

    @Test
    void failedAndInterruptedRefreshesKeepLastUsableMappingSeparately() throws Exception {
        JsonNode job = createJob("Refresh failure keeps prior support separate.", List.of("SQL"));
        UUID jobId = UUID.fromString(job.get("id").asText());
        UUID requirementId = UUID.fromString(job.get("requirements").get(0).get("id").asText());
        UUID evidenceId = UUID.fromString(createEvidence("skill", "SQL", "Built queries", null).get("id").asText());
        String firstReply = """
                {"mappings":[{"requirementId":"%s","support":"direct","evidenceIds":["%s"],"note":"First support."}]}
                """.formatted(requirementId, evidenceId);
        String replacementReply = """
                {"mappings":[{"requirementId":"%s","support":"direct","evidenceIds":["%s"],"note":"Replacement support."}]}
                """.formatted(requirementId, evidenceId);
        String cookie = interaction();

        fake.reply.set(firstReply);
        UUID firstAction = UUID.randomUUID();
        String firstToken = grant(cookie, jobId, firstAction);
        JsonNode first = refresh(cookie, jobId, firstAction, firstToken).get("fit");
        assertThat(first.get("state").asText()).isEqualTo("current");

        int beforeFailure = fake.calls.get();
        fake.failure.set(new TaskProvider.Failure(TaskProvider.ErrorKind.TRANSIENT_HTTP));
        UUID failedAction = UUID.randomUUID();
        String failedToken = grant(cookie, jobId, failedAction);
        JsonNode failed;
        try {
            JsonNode failedResponse = refresh(cookie, jobId, failedAction, failedToken);
            assertThat(failedResponse.get("disposition").asText()).isEqualTo("failed");
            failed = failedResponse.get("fit");
        } finally {
            fake.failure.set(null);
        }
        assertThat(fake.calls).hasValue(beforeFailure + 3);
        assertThat(failed.get("state").asText()).isEqualTo("unable_to_assess");
        assertThat(failed.get("reasonCode").asText()).isEqualTo("FIT_PROVIDER_FAILED");
        assertThat(failed.get("refreshing").asBoolean()).isFalse();
        assertThat(failed.get("mappings")).isEmpty();
        assertThat(failed.get("refreshSequence").asLong()).isEqualTo(2);
        JsonNode previous = failed.get("previous");
        assertThat(previous.get("refreshSequence").asLong()).isEqualTo(1);
        assertThat(previous.get("computedAt")).isEqualTo(first.get("computedAt"));
        assertThat(previous.get("inputRevision")).isEqualTo(first.get("inputRevision"));
        assertThat(previous.get("mappings")).isEqualTo(first.get("mappings"));

        int beforeReplay = fake.calls.get();
        JsonNode failedReplay = refresh(cookie, jobId, failedAction, failedToken);
        assertThat(failedReplay.get("replayed").asBoolean()).isTrue();
        assertThat(failedReplay.get("disposition").asText()).isEqualTo("failed");
        assertThat(fake.calls).hasValue(beforeReplay);
        assertThat(failedReplay.get("fit")).isEqualTo(failed);

        UUID interruptedAction = UUID.randomUUID();
        String interruptedToken = grant(cookie, jobId, interruptedAction);
        fake.reply.set(replacementReply);
        fake.hook.set(() -> {
            jdbc.sql("""
                    UPDATE llm_call_log l SET outcome='interrupted', error_kind='INTERRUPTED'
                    FROM llm_action a
                    WHERE l.user_id=a.user_id AND l.llm_action_id=a.id
                        AND a.user_id=(SELECT user_id FROM job WHERE id=:job)
                        AND a.purpose='map_requirements' AND a.action_id=:action
                    """).param("job", jobId).param("action", interruptedAction).update();
            jdbc.sql("""
                    UPDATE llm_action SET disposition='interrupted'
                    WHERE user_id=(SELECT user_id FROM job WHERE id=:job)
                        AND purpose='map_requirements' AND action_id=:action
                    """).param("job", jobId).param("action", interruptedAction).update();
        });
        JsonNode interrupted;
        try {
            interrupted = refresh(cookie, jobId, interruptedAction, interruptedToken).get("fit");
        } finally {
            fake.hook.set(null);
        }
        assertThat(interrupted.get("state").asText()).isEqualTo("unable_to_assess");
        assertThat(interrupted.get("reasonCode").asText()).isEqualTo("FIT_INTERRUPTED");
        assertThat(interrupted.get("mappings")).isEmpty();
        assertThat(interrupted.get("refreshing").asBoolean()).isFalse();
        assertThat(interrupted.get("refreshSequence").asLong()).isEqualTo(3);
        assertThat(interrupted.get("previous").get("refreshSequence").asLong()).isEqualTo(1);
        assertThat(interrupted.get("previous").get("mappings").get(0).get("note").asText()).isEqualTo("First support.");

        UUID replacementAction = UUID.randomUUID();
        String replacementToken = grant(cookie, jobId, replacementAction);
        JsonNode replacement = refresh(cookie, jobId, replacementAction, replacementToken).get("fit");
        assertThat(replacement.get("state").asText()).isEqualTo("current");
        assertThat(replacement.get("mappings")).hasSize(1);
        assertThat(replacement.get("mappings").get(0).get("note").asText()).isEqualTo("Replacement support.");
        assertThat(replacement.has("previous")).isFalse();
        assertThat(replacement.get("refreshSequence").asLong()).isEqualTo(4);
    }

    @Test
    void relevantEditsStaleAndHideMappingsWhileUnrelatedEditsKeepThemCurrent() throws Exception {
        JsonNode job = createJob("Stale fit checks.", List.of("SQL"));
        UUID jobId = UUID.fromString(job.get("id").asText());
        UUID requirementId = UUID.fromString(job.get("requirements").get(0).get("id").asText());
        UUID evidenceId = UUID.fromString(createEvidence("skill", "SQL", "Built queries", null).get("id").asText());
        fake.reply.set("""
                {"mappings":[{"requirementId":"%s","support":"direct","evidenceIds":["%s"],"note":"Valid support."}]}
                """.formatted(requirementId, evidenceId));
        String cookie = interaction();
        UUID a1 = UUID.randomUUID();
        JsonNode first = refresh(cookie, jobId, a1, grant(cookie, jobId, a1)).get("fit");
        assertThat(first.get("state").asText()).isEqualTo("current");
        long jobRev = first.get("inputRevision").get("jobRequirementsRevision").asLong();
        long evRev = first.get("inputRevision").get("confirmedEvidenceRevision").asLong();

        client().patch().uri("/api/v1/profile").contentType(MediaType.APPLICATION_JSON)
                .body("{\"preferredEmploymentTypes\":[\"full_time\"]}").retrieve().toBodilessEntity();
        client().patch().uri("/api/v1/jobs/{id}", jobId).contentType(MediaType.APPLICATION_JSON)
                .body("""
                        {"fields":{"title":"Renamed unrelated field"},"requirements":[
                          {"id":"%s","text":"SQL","priority":"nice_to_have"}
                        ]}
                        """.formatted(requirementId)).retrieve().toBodilessEntity();
        JsonNode afterUnrelated = fit(cookie, jobId);
        assertThat(afterUnrelated.get("state").asText()).isEqualTo("current");
        assertThat(afterUnrelated.get("mappings")).isEqualTo(first.get("mappings"));
        assertThat(afterUnrelated.get("refreshSequence").asLong()).isEqualTo(first.get("refreshSequence").asLong());

        patchRequirement(jobId, requirementId, "SQL advanced");
        JsonNode requirementsStale = fit(cookie, jobId);
        assertThat(requirementsStale.get("state").asText()).isEqualTo("stale");
        assertThat(requirementsStale.get("reasonCode").asText()).isEqualTo("FIT_REQUIREMENTS_CHANGED");
        assertThat(requirementsStale.get("mappings")).isEmpty();
        assertThat(requirementsStale.has("previous")).isFalse();
        assertThat(requirementsStale.get("refreshing").asBoolean()).isFalse();
        assertThat(requirementsStale.get("refreshSequence").asLong()).isEqualTo(1);
        assertThat(requirementsStale.get("inputRevision").get("jobRequirementsRevision").asLong())
                .isEqualTo(jobRev + 1);
        assertThat(requirementsStale.get("inputRevision").get("confirmedEvidenceRevision").asLong())
                .isEqualTo(evRev);

        UUID a2 = UUID.randomUUID();
        JsonNode second = refresh(cookie, jobId, a2, grant(cookie, jobId, a2)).get("fit");
        assertThat(second.get("state").asText()).isEqualTo("current");
        assertThat(second.get("refreshSequence").asLong()).isEqualTo(2);
        assertThat(second.get("mappings")).hasSize(1);

        client().patch().uri("/api/v1/evidence/{id}", evidenceId).contentType(MediaType.APPLICATION_JSON)
                .body("{\"description\":\"Built advanced queries\"}").retrieve().toBodilessEntity();
        JsonNode evidenceStale = fit(cookie, jobId);
        assertThat(evidenceStale.get("state").asText()).isEqualTo("stale");
        assertThat(evidenceStale.get("reasonCode").asText()).isEqualTo("FIT_EVIDENCE_CHANGED");
        assertThat(evidenceStale.get("mappings")).isEmpty();
        assertThat(evidenceStale.has("previous")).isFalse();
        assertThat(evidenceStale.get("inputRevision").get("confirmedEvidenceRevision").asLong())
                .isEqualTo(evRev + 1);

        UUID a3 = UUID.randomUUID();
        JsonNode third = refresh(cookie, jobId, a3, grant(cookie, jobId, a3)).get("fit");
        assertThat(third.get("state").asText()).isEqualTo("current");
        assertThat(third.get("refreshSequence").asLong()).isEqualTo(3);

        patchRequirement(jobId, requirementId, "SQL expert");
        client().patch().uri("/api/v1/evidence/{id}", evidenceId).contentType(MediaType.APPLICATION_JSON)
                .body("{\"description\":\"Built expert queries\"}").retrieve().toBodilessEntity();
        JsonNode bothStale = fit(cookie, jobId);
        assertThat(bothStale.get("state").asText()).isEqualTo("stale");
        assertThat(bothStale.get("reasonCode").asText()).isEqualTo("FIT_INPUTS_CHANGED");
        assertThat(bothStale.get("mappings")).isEmpty();
        assertThat(bothStale.has("previous")).isFalse();
    }

    @Test
    void inFlightInputChangeDiscardsReplyWithoutPublishingOrRerunning() throws Exception {
        JsonNode job = createJob("Mid-flight edit.", List.of("SQL"));
        UUID jobId = UUID.fromString(job.get("id").asText());
        UUID requirementId = UUID.fromString(job.get("requirements").get(0).get("id").asText());
        UUID evidenceId = UUID.fromString(createEvidence("skill", "SQL", "Built queries", null).get("id").asText());
        fake.reply.set("""
                {"mappings":[{"requirementId":"%s","support":"direct","evidenceIds":["%s"],"note":"Obsolete support."}]}
                """.formatted(requirementId, evidenceId));
        String cookie = interaction();
        UUID action = UUID.randomUUID();
        String token = grant(cookie, jobId, action);
        int callsBefore = fake.calls.get();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        fake.hook.set(() -> {
            entered.countDown();
            await(release);
        });
        var executor = Executors.newSingleThreadExecutor();
        Future<JsonNode> pending = executor.submit(() -> refresh(cookie, jobId, action, token));
        RestClientResponseException error = null;
        try {
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            patchRequirement(jobId, requirementId, "SQL advanced");
            release.countDown();
            try {
                pending.get(15, TimeUnit.SECONDS);
                throw new AssertionError("expected discard conflict");
            } catch (ExecutionException e) {
                assertThat(e.getCause()).isInstanceOf(RestClientResponseException.class);
                error = (RestClientResponseException) e.getCause();
            }
        } finally {
            release.countDown();
            fake.hook.set(null);
            executor.shutdownNow();
        }
        assertThat(error.getStatusCode().value()).isEqualTo(409);
        assertThat(json.readTree(error.getResponseBodyAsString()).get("code").asText())
                .isEqualTo("FIT_INPUTS_CHANGED");
        assertThat(error.getResponseBodyAsString()).doesNotContain("Obsolete support.");
        assertThat(fake.calls).hasValue(callsBefore + 1);
        JsonNode attempt = jdbc.sql("""
                SELECT refresh_sequence, published_at, mappings::text AS mappings, usable, model_call_id
                FROM evidence_fit_attempt WHERE job_id=:job AND refresh_sequence=1
                """).param("job", jobId).query((rs, n) -> json.createObjectNode()
                .put("sequence", rs.getLong("refresh_sequence"))
                .put("published", rs.getObject("published_at") != null)
                .put("mappings", rs.getString("mappings"))
                .put("usable", rs.getBoolean("usable"))
                .put("call", rs.getObject("model_call_id", UUID.class) == null ? null
                        : rs.getObject("model_call_id", UUID.class).toString())).single();
        assertThat(attempt.get("published").asBoolean()).isFalse();
        assertThat(attempt.get("mappings").isNull()).isTrue();
        assertThat(attempt.get("usable").asBoolean()).isFalse();
        assertThat(jdbc.sql("""
                SELECT outcome FROM llm_call_log l JOIN llm_action a
                    ON a.user_id=l.user_id AND a.id=l.llm_action_id
                WHERE a.action_id=:action
                """).param("action", action).query(String.class).single()).isEqualTo("discarded");
        JsonNode after = fit(cookie, jobId);
        assertThat(after.get("state").asText()).isEqualTo("not_run");
        assertThat(after.get("mappings")).isEmpty();
        assertThat(after.get("refreshSequence").asLong()).isEqualTo(1);
    }

    @Test
    void editAndRevertStillDiscardsObsoleteReplyWithoutPublishing() throws Exception {
        JsonNode job = createJob("Edit and revert.", List.of("SQL"));
        UUID jobId = UUID.fromString(job.get("id").asText());
        UUID requirementId = UUID.fromString(job.get("requirements").get(0).get("id").asText());
        UUID evidenceId = UUID.fromString(createEvidence("skill", "SQL", "Original claim", null).get("id").asText());
        fake.reply.set("""
                {"mappings":[{"requirementId":"%s","support":"direct","evidenceIds":["%s"],"note":"Obsolete support."}]}
                """.formatted(requirementId, evidenceId));
        String cookie = interaction();
        UUID action = UUID.randomUUID();
        String token = grant(cookie, jobId, action);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        fake.hook.set(() -> {
            entered.countDown();
            await(release);
        });
        var executor = Executors.newSingleThreadExecutor();
        Future<JsonNode> pending = executor.submit(() -> refresh(cookie, jobId, action, token));
        RestClientResponseException error = null;
        try {
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            patchEvidence(evidenceId, "Temporary change");
            patchEvidence(evidenceId, "Original claim");
            release.countDown();
            try {
                pending.get(15, TimeUnit.SECONDS);
                throw new AssertionError("expected discard conflict");
            } catch (ExecutionException e) {
                assertThat(e.getCause()).isInstanceOf(RestClientResponseException.class);
                error = (RestClientResponseException) e.getCause();
            }
        } finally {
            release.countDown();
            fake.hook.set(null);
            executor.shutdownNow();
        }
        assertThat(error.getStatusCode().value()).isEqualTo(409);
        assertThat(json.readTree(error.getResponseBodyAsString()).get("code").asText())
                .isEqualTo("FIT_INPUTS_CHANGED");
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM evidence_fit_attempt
                WHERE job_id=:job AND published_at IS NULL AND mappings IS NULL
                """).param("job", jobId).query(Integer.class).single()).isEqualTo(1);
        JsonNode after = fit(cookie, jobId);
        assertThat(after.get("state").asText()).isEqualTo("not_run");
        assertThat(after.get("mappings")).isEmpty();
    }

    @Test
    void inputChangeBeforeRetryStopsSecondProviderCallAndKeepsOnlyMetadata() throws Exception {
        JsonNode job = createJob("Retry after edit.", List.of("SQL"));
        UUID jobId = UUID.fromString(job.get("id").asText());
        UUID requirementId = UUID.fromString(job.get("requirements").get(0).get("id").asText());
        UUID evidenceId = UUID.fromString(createEvidence("skill", "SQL", "Built queries", null).get("id").asText());
        fake.reply.set("""
                {"mappings":[{"requirementId":"%s","support":"direct","evidenceIds":["%s"],"note":"Never sent twice."}]}
                """.formatted(requirementId, evidenceId));
        String cookie = interaction();
        UUID action = UUID.randomUUID();
        String token = grant(cookie, jobId, action);
        int callsBefore = fake.calls.get();
        AtomicInteger hookRuns = new AtomicInteger();
        fake.hook.set(() -> {
            if (hookRuns.getAndIncrement() == 0) {
                try {
                    patchRequirement(jobId, requirementId, "SQL advanced");
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }
        });
        fake.failures.add(new TaskProvider.Failure(TaskProvider.ErrorKind.TRANSIENT_HTTP));
        RestClientResponseException error;
        try {
            error = catchError(() -> client().post()
                    .uri("/api/v1/jobs/{id}/match/evidence-fit", jobId)
                    .header(HttpHeaders.COOKIE, cookie).contentType(MediaType.APPLICATION_JSON)
                    .body("{\"actionId\":\"" + action + "\",\"confirmationToken\":\"" + token + "\"}")
                    .retrieve().toBodilessEntity());
        } finally {
            fake.hook.set(null);
            fake.failures.clear();
        }
        assertThat(error.getStatusCode().value()).isEqualTo(409);
        assertThat(json.readTree(error.getResponseBodyAsString()).get("code").asText())
                .isEqualTo("FIT_INPUTS_CHANGED");
        assertThat(fake.calls).hasValue(callsBefore + 1);
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM evidence_fit_attempt
                WHERE job_id=:job AND published_at IS NULL AND mappings IS NULL
                """).param("job", jobId).query(Integer.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("""
                SELECT error_kind FROM llm_call_log l JOIN llm_action a
                    ON a.user_id=l.user_id AND a.id=l.llm_action_id
                WHERE a.action_id=:action
                """).param("action", action).query(String.class).single()).isEqualTo("TRANSIENT_HTTP");
        JsonNode after = fit(cookie, jobId);
        assertThat(after.get("state").asText()).isEqualTo("not_run");
        assertThat(after.get("mappings")).isEmpty();
    }

    @Test
    void overlappingSameRevisionRefreshLetsLatestAdmissionWinAndDiscardsLateReply() throws Exception {
        JsonNode job = createJob("Overlapping refreshes.", List.of("SQL"));
        UUID jobId = UUID.fromString(job.get("id").asText());
        UUID requirementId = UUID.fromString(job.get("requirements").get(0).get("id").asText());
        UUID evidenceId = UUID.fromString(createEvidence("skill", "SQL", "Built queries", null).get("id").asText());
        String newer = """
                {"mappings":[{"requirementId":"%s","support":"direct","evidenceIds":["%s"],"note":"Newer support."}]}
                """.formatted(requirementId, evidenceId);
        String older = """
                {"mappings":[{"requirementId":"%s","support":"direct","evidenceIds":["%s"],"note":"Older support."}]}
                """.formatted(requirementId, evidenceId);
        fake.replies.clear();
        fake.replies.add(newer);
        fake.replies.add(older);
        String cookie = interaction();
        UUID actionA = UUID.randomUUID();
        UUID actionB = UUID.randomUUID();
        String tokenA = grant(cookie, jobId, actionA);
        String tokenB = grant(cookie, jobId, actionB);
        int callsBefore = fake.calls.get();
        CountDownLatch enteredA = new CountDownLatch(1);
        CountDownLatch enteredB = new CountDownLatch(1);
        CountDownLatch releaseA = new CountDownLatch(1);
        CountDownLatch releaseB = new CountDownLatch(1);
        AtomicInteger hookCalls = new AtomicInteger();
        fake.hook.set(() -> {
            int n = hookCalls.incrementAndGet();
            if (n == 1) {
                enteredA.countDown();
                await(releaseA);
            } else if (n == 2) {
                enteredB.countDown();
                await(releaseB);
            }
        });
        var executor = Executors.newFixedThreadPool(2);
        Future<JsonNode> pendingA = executor.submit(() -> refresh(cookie, jobId, actionA, tokenA));
        Future<JsonNode> pendingB = null;
        RestClientResponseException conflict = null;
        try {
            assertThat(enteredA.await(10, TimeUnit.SECONDS)).isTrue();
            pendingB = executor.submit(() -> refresh(cookie, jobId, actionB, tokenB));
            assertThat(enteredB.await(10, TimeUnit.SECONDS)).isTrue();

            JsonNode during = fit(cookie, jobId);
            assertThat(during.get("refreshing").asBoolean()).isTrue();
            assertThat(during.get("state").asText()).isEqualTo("not_run");
            assertThat(during.get("mappings")).isEmpty();
            assertThat(during.has("previous")).isFalse();
            assertThat(during.get("refreshSequence").asLong()).isEqualTo(2);

            releaseB.countDown();
            JsonNode resultB = pendingB.get(15, TimeUnit.SECONDS);
            assertThat(resultB.get("disposition").asText()).isEqualTo("completed");
            assertThat(resultB.get("fit").get("state").asText()).isEqualTo("current");
            assertThat(resultB.get("fit").get("refreshSequence").asLong()).isEqualTo(2);
            assertThat(resultB.get("fit").get("mappings").get(0).get("note").asText()).isEqualTo("Newer support.");

            releaseA.countDown();
            try {
                pendingA.get(15, TimeUnit.SECONDS);
                throw new AssertionError("expected superseded conflict");
            } catch (ExecutionException e) {
                assertThat(e.getCause()).isInstanceOf(RestClientResponseException.class);
                conflict = (RestClientResponseException) e.getCause();
            }
        } finally {
            releaseA.countDown();
            releaseB.countDown();
            fake.hook.set(null);
            fake.replies.clear();
            executor.shutdownNow();
        }
        assertThat(conflict.getStatusCode().value()).isEqualTo(409);
        assertThat(json.readTree(conflict.getResponseBodyAsString()).get("code").asText())
                .isEqualTo("FIT_SUPERSEDED");
        assertThat(conflict.getResponseBodyAsString()).doesNotContain("Older support.");
        assertThat(fake.calls).hasValue(callsBefore + 2);
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM evidence_fit_attempt
                WHERE job_id=:job AND refresh_sequence=1 AND published_at IS NULL AND mappings IS NULL
                """).param("job", jobId).query(Integer.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("""
                SELECT mappings->0->>'note' FROM evidence_fit_attempt
                WHERE job_id=:job AND refresh_sequence=2
                """).param("job", jobId).query(String.class).single()).isEqualTo("Newer support.");
        JsonNode after = fit(cookie, jobId);
        assertThat(after.get("state").asText()).isEqualTo("current");
        assertThat(after.get("refreshSequence").asLong()).isEqualTo(2);
        assertThat(after.get("mappings").get(0).get("note").asText()).isEqualTo("Newer support.");
        assertThat(after.get("refreshing").asBoolean()).isFalse();

        RestClientResponseException replay;
        try {
            refresh(cookie, jobId, actionA, tokenA);
            throw new AssertionError("expected replayed discard conflict");
        } catch (RestClientResponseException e) {
            replay = e;
        }
        assertThat(replay.getStatusCode().value()).isEqualTo(409);
        assertThat(json.readTree(replay.getResponseBodyAsString()).get("code").asText())
                .isEqualTo("FIT_SUPERSEDED");
        assertThat(fake.calls).hasValue(callsBefore + 2);
    }

    @Test
    void newerFailureStillSupersedesOlderReplyAndKeepsBaselinePrevious() throws Exception {
        JsonNode job = createJob("Newer fails, older must not win.", List.of("SQL"));
        UUID jobId = UUID.fromString(job.get("id").asText());
        UUID requirementId = UUID.fromString(job.get("requirements").get(0).get("id").asText());
        UUID evidenceId = UUID.fromString(createEvidence("skill", "SQL", "Built queries", null).get("id").asText());
        String baselineReply = """
                {"mappings":[{"requirementId":"%s","support":"direct","evidenceIds":["%s"],"note":"Baseline support."}]}
                """.formatted(requirementId, evidenceId);
        String olderReply = """
                {"mappings":[{"requirementId":"%s","support":"direct","evidenceIds":["%s"],"note":"Older support."}]}
                """.formatted(requirementId, evidenceId);
        fake.reply.set(baselineReply);
        String cookie = interaction();
        UUID baselineAction = UUID.randomUUID();
        JsonNode baseline = refresh(cookie, jobId, baselineAction, grant(cookie, jobId, baselineAction)).get("fit");
        assertThat(baseline.get("state").asText()).isEqualTo("current");
        assertThat(baseline.get("refreshSequence").asLong()).isEqualTo(1);

        fake.replies.clear();
        fake.failures.clear();
        fake.replies.add(olderReply);
        fake.failures.add(new TaskProvider.Failure(TaskProvider.ErrorKind.PROVIDER_REJECTED));
        UUID actionA = UUID.randomUUID();
        UUID actionB = UUID.randomUUID();
        String tokenA = grant(cookie, jobId, actionA);
        String tokenB = grant(cookie, jobId, actionB);
        int callsBefore = fake.calls.get();
        CountDownLatch enteredA = new CountDownLatch(1);
        CountDownLatch enteredB = new CountDownLatch(1);
        CountDownLatch releaseA = new CountDownLatch(1);
        CountDownLatch releaseB = new CountDownLatch(1);
        AtomicInteger hookCalls = new AtomicInteger();
        fake.hook.set(() -> {
            int n = hookCalls.incrementAndGet();
            if (n == 1) {
                enteredA.countDown();
                await(releaseA);
            } else if (n == 2) {
                enteredB.countDown();
                await(releaseB);
            }
        });
        var executor = Executors.newFixedThreadPool(2);
        Future<JsonNode> pendingA = executor.submit(() -> refresh(cookie, jobId, actionA, tokenA));
        Future<JsonNode> pendingB = null;
        RestClientResponseException conflict = null;
        JsonNode failed = null;
        try {
            assertThat(enteredA.await(10, TimeUnit.SECONDS)).isTrue();
            pendingB = executor.submit(() -> refresh(cookie, jobId, actionB, tokenB));
            assertThat(enteredB.await(10, TimeUnit.SECONDS)).isTrue();

            JsonNode during = fit(cookie, jobId);
            assertThat(during.get("refreshing").asBoolean()).isTrue();
            assertThat(during.get("mappings")).isEmpty();
            assertThat(during.get("refreshSequence").asLong()).isEqualTo(3);
            assertThat(during.get("previous").get("refreshSequence").asLong()).isEqualTo(1);
            assertThat(during.get("previous").get("mappings").get(0).get("note").asText())
                    .isEqualTo("Baseline support.");

            releaseB.countDown();
            JsonNode responseB = pendingB.get(15, TimeUnit.SECONDS);
            assertThat(responseB.get("disposition").asText()).isEqualTo("failed");
            failed = responseB.get("fit");

            releaseA.countDown();
            try {
                pendingA.get(15, TimeUnit.SECONDS);
                throw new AssertionError("expected superseded conflict");
            } catch (ExecutionException e) {
                assertThat(e.getCause()).isInstanceOf(RestClientResponseException.class);
                conflict = (RestClientResponseException) e.getCause();
            }
        } finally {
            releaseA.countDown();
            releaseB.countDown();
            fake.hook.set(null);
            fake.replies.clear();
            fake.failures.clear();
            executor.shutdownNow();
        }
        assertThat(conflict.getStatusCode().value()).isEqualTo(409);
        assertThat(json.readTree(conflict.getResponseBodyAsString()).get("code").asText())
                .isEqualTo("FIT_SUPERSEDED");
        assertThat(conflict.getResponseBodyAsString()).doesNotContain("Older support.");
        assertThat(fake.calls).hasValue(callsBefore + 2);
        assertThat(failed.get("state").asText()).isEqualTo("unable_to_assess");
        assertThat(failed.get("reasonCode").asText()).isEqualTo("FIT_PROVIDER_FAILED");
        assertThat(failed.get("refreshing").asBoolean()).isFalse();
        assertThat(failed.get("refreshSequence").asLong()).isEqualTo(3);
        assertThat(failed.get("mappings")).isEmpty();
        assertThat(failed.get("previous").get("refreshSequence").asLong()).isEqualTo(1);
        assertThat(failed.get("previous").get("mappings").get(0).get("note").asText())
                .isEqualTo("Baseline support.");
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM evidence_fit_attempt
                WHERE job_id=:job AND refresh_sequence IN (2,3)
                    AND published_at IS NULL AND mappings IS NULL
                """).param("job", jobId).query(Integer.class).single()).isEqualTo(2);
        JsonNode after = fit(cookie, jobId);
        assertThat(after.get("state").asText()).isEqualTo("unable_to_assess");
        assertThat(after.get("reasonCode").asText()).isEqualTo("FIT_PROVIDER_FAILED");
        assertThat(after.get("previous").get("mappings").get(0).get("note").asText())
                .isEqualTo("Baseline support.");
    }

    @Test
    void jobRemovalDuringBlockedRefreshReturnsNotFoundAndCannotResurrectJob() throws Exception {
        JsonNode job = createJob("Removed mid-flight.", List.of("SQL"));
        UUID jobId = UUID.fromString(job.get("id").asText());
        UUID requirementId = UUID.fromString(job.get("requirements").get(0).get("id").asText());
        UUID evidenceId = UUID.fromString(createEvidence("skill", "SQL", "Built queries", null).get("id").asText());
        fake.reply.set("""
                {"mappings":[{"requirementId":"%s","support":"direct","evidenceIds":["%s"],"note":"Must not survive removal."}]}
                """.formatted(requirementId, evidenceId));
        String cookie = interaction();
        UUID fitAction = UUID.randomUUID();
        String fitToken = grant(cookie, jobId, fitAction);
        int callsBefore = fake.calls.get();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        fake.hook.set(() -> {
            entered.countDown();
            await(release);
        });
        var executor = Executors.newSingleThreadExecutor();
        Future<JsonNode> pending = executor.submit(() -> refresh(cookie, jobId, fitAction, fitToken));
        RestClientResponseException error = null;
        try {
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            UUID removeAction = UUID.randomUUID();
            String removeToken = issueRemove(cookie, csrf(cookie), jobId, removeAction);
            var deleted = client().delete().uri("/api/v1/jobs/{id}", jobId)
                    .header(HttpHeaders.COOKIE, cookie)
                    .header("X-Action-Id", removeAction.toString())
                    .header("X-Confirmation-Token", removeToken)
                    .retrieve().toBodilessEntity();
            assertThat(deleted.getStatusCode().value()).isEqualTo(204);
            assertThat(jdbc.sql("SELECT COUNT(*) FROM job WHERE id=:job")
                    .param("job", jobId).query(Integer.class).single()).isZero();
            release.countDown();
            try {
                pending.get(15, TimeUnit.SECONDS);
                throw new AssertionError("expected not found after removal");
            } catch (ExecutionException e) {
                assertThat(e.getCause()).isInstanceOf(RestClientResponseException.class);
                error = (RestClientResponseException) e.getCause();
            }
        } finally {
            release.countDown();
            fake.hook.set(null);
            executor.shutdownNow();
        }
        assertThat(error.getStatusCode().value()).isEqualTo(404);
        assertThat(error.getResponseBodyAsString()).contains("\"code\":\"NOT_FOUND\"");
        assertThat(error.getResponseBodyAsString()).doesNotContain("Must not survive removal.");
        assertThat(fake.calls).hasValue(callsBefore + 1);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM job WHERE id=:job")
                .param("job", jobId).query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM evidence_fit_attempt WHERE job_id=:job")
                .param("job", jobId).query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("""
                SELECT outcome FROM llm_call_log l JOIN llm_action a
                    ON a.user_id=l.user_id AND a.id=l.llm_action_id
                WHERE a.action_id=:action
                """).param("action", fitAction).query(String.class).single()).isEqualTo("discarded");
        RestClientResponseException replay;
        try {
            refresh(cookie, jobId, fitAction, fitToken);
            throw new AssertionError("expected replay not found");
        } catch (RestClientResponseException e) {
            replay = e;
        }
        assertThat(replay.getStatusCode().value()).isEqualTo(404);
        assertThat(fake.calls).hasValue(callsBefore + 1);
    }

    @Test
    void blockedRemovalKeepsPublishedFitAndSuccessfulRemovalCascadesAttempts() throws Exception {
        UUID evidenceId = UUID.fromString(createEvidence("skill", "SQL", "Built queries", null).get("id").asText());
        String cookie = interaction();

        JsonNode firstJob = createJob("Linked removal check.", List.of("SQL"));
        UUID firstJobId = UUID.fromString(firstJob.get("id").asText());
        UUID firstReq = UUID.fromString(firstJob.get("requirements").get(0).get("id").asText());
        fake.reply.set("""
                {"mappings":[{"requirementId":"%s","support":"direct","evidenceIds":["%s"],"note":"Retained mapping."}]}
                """.formatted(firstReq, evidenceId));
        UUID firstFitAction = UUID.randomUUID();
        refresh(cookie, firstJobId, firstFitAction, grant(cookie, firstJobId, firstFitAction));
        String application = client().post().uri("/api/v1/applications").contentType(MediaType.APPLICATION_JSON)
                .body("{\"jobId\":\"" + firstJobId + "\"}").retrieve().toEntity(String.class).getBody();
        assertThat(json.readTree(application).hasNonNull("id")).isTrue();
        UUID blockedRemove = UUID.randomUUID();
        RestClientResponseException blocked = catchError(() -> client().delete()
                .uri("/api/v1/jobs/{id}", firstJobId).header(HttpHeaders.COOKIE, cookie)
                .header("X-Action-Id", blockedRemove.toString())
                .header("X-Confirmation-Token", issueRemoveUnchecked(cookie, firstJobId, blockedRemove))
                .retrieve().toBodilessEntity());
        assertThat(blocked.getStatusCode().value()).isEqualTo(409);
        assertThat(blocked.getResponseBodyAsString()).contains("JOB_HAS_APPLICATIONS");
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM evidence_fit_attempt
                WHERE job_id=:job AND published_at IS NOT NULL AND mappings IS NOT NULL
                """).param("job", firstJobId).query(Integer.class).single()).isEqualTo(1);
        JsonNode stillCurrent = fit(cookie, firstJobId);
        assertThat(stillCurrent.get("state").asText()).isEqualTo("current");
        assertThat(stillCurrent.get("mappings").get(0).get("note").asText()).isEqualTo("Retained mapping.");

        JsonNode secondJob = createJob("Successful removal cascade.", List.of("SQL"));
        UUID secondJobId = UUID.fromString(secondJob.get("id").asText());
        UUID secondReq = UUID.fromString(secondJob.get("requirements").get(0).get("id").asText());
        fake.reply.set("""
                {"mappings":[{"requirementId":"%s","support":"direct","evidenceIds":["%s"],"note":"Removed mapping."}]}
                """.formatted(secondReq, evidenceId));
        UUID secondFitAction = UUID.randomUUID();
        refresh(cookie, secondJobId, secondFitAction, grant(cookie, secondJobId, secondFitAction));
        UUID removeAction = UUID.randomUUID();
        var deleted = client().delete().uri("/api/v1/jobs/{id}", secondJobId).header(HttpHeaders.COOKIE, cookie)
                .header("X-Action-Id", removeAction.toString())
                .header("X-Confirmation-Token", issueRemove(cookie, csrf(cookie), secondJobId, removeAction))
                .retrieve().toBodilessEntity();
        assertThat(deleted.getStatusCode().value()).isEqualTo(204);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM evidence_fit_attempt WHERE job_id=:job")
                .param("job", secondJobId).query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM llm_call_log l JOIN llm_action a
                    ON a.user_id=l.user_id AND a.id=l.llm_action_id
                WHERE a.action_id=:action
                """).param("action", secondFitAction).query(Integer.class).single()).isEqualTo(1);
        var gone = catchError(() -> client().get().uri("/api/v1/jobs/{id}/match", secondJobId)
                .retrieve().toBodilessEntity());
        assertThat(gone.getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void missingJobRefreshIsNotFoundWithoutProviderCall() throws Exception {
        UUID missing = UUID.randomUUID();
        String cookie = interaction();
        UUID action = UUID.randomUUID();
        String token = grant(cookie, missing, action);
        int callsBefore = fake.calls.get();
        RestClientResponseException error = catchError(() -> client().post()
                .uri("/api/v1/jobs/{id}/match/evidence-fit", missing)
                .header(HttpHeaders.COOKIE, cookie).contentType(MediaType.APPLICATION_JSON)
                .body("{\"actionId\":\"" + action + "\",\"confirmationToken\":\"" + token + "\"}")
                .retrieve().toBodilessEntity());
        assertThat(error.getStatusCode().value()).isEqualTo(404);
        assertThat(json.readTree(error.getResponseBodyAsString()).get("code").asText()).isEqualTo("NOT_FOUND");
        assertThat(fake.calls).hasValue(callsBefore);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM evidence_fit_attempt WHERE job_id=:job")
                .param("job", missing).query(Integer.class).single()).isZero();
    }

    private String issueRemoveUnchecked(String cookie, UUID jobId, UUID actionId) {
        try {
            return issueRemove(cookie, csrf(cookie), jobId, actionId);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void listFitSummaryAgreesWithDetailDuringRefreshFailureAndStaleness() throws Exception {
        JsonNode job = createJob("List summary agreement.", List.of("SQL"));
        UUID jobId = UUID.fromString(job.get("id").asText());
        UUID requirementId = UUID.fromString(job.get("requirements").get(0).get("id").asText());
        UUID evidenceId = UUID.fromString(createEvidence("skill", "SQL", "Built queries", null).get("id").asText());
        fake.reply.set("""
                {"mappings":[{"requirementId":"%s","support":"direct","evidenceIds":["%s"],"note":"List support."}]}
                """.formatted(requirementId, evidenceId));
        String cookie = interaction();

        UUID firstAction = UUID.randomUUID();
        JsonNode first = refresh(cookie, jobId, firstAction, grant(cookie, jobId, firstAction)).get("fit");
        assertThat(first.get("state").asText()).isEqualTo("current");
        assertThat(listFitState(cookie, jobId)).isEqualTo("current");

        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        fake.hook.set(() -> {
            entered.countDown();
            await(release);
        });
        UUID inFlightAction = UUID.randomUUID();
        String inFlightToken = grant(cookie, jobId, inFlightAction);
        var executor = Executors.newSingleThreadExecutor();
        Future<JsonNode> pending = executor.submit(() -> refresh(cookie, jobId, inFlightAction, inFlightToken));
        try {
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            JsonNode during = fit(cookie, jobId);
            assertThat(during.get("refreshing").asBoolean()).isTrue();
            assertThat(listFitState(cookie, jobId)).isEqualTo(during.get("state").asText());
            release.countDown();
            JsonNode completed = pending.get(15, TimeUnit.SECONDS).get("fit");
            assertThat(completed.get("state").asText()).isEqualTo("current");
            assertThat(listFitState(cookie, jobId)).isEqualTo("current");
        } finally {
            release.countDown();
            fake.hook.set(null);
            executor.shutdownNow();
        }

        fake.failure.set(new TaskProvider.Failure(TaskProvider.ErrorKind.PROVIDER_REJECTED));
        JsonNode failed;
        try {
            UUID failedAction = UUID.randomUUID();
            failed = refresh(cookie, jobId, failedAction, grant(cookie, jobId, failedAction)).get("fit");
        } finally {
            fake.failure.set(null);
        }
        assertThat(failed.get("state").asText()).isEqualTo("unable_to_assess");
        assertThat(listFitState(cookie, jobId)).isEqualTo("unable_to_assess");

        patchRequirement(jobId, requirementId, "SQL advanced");
        JsonNode stale = fit(cookie, jobId);
        assertThat(stale.get("state").asText()).isEqualTo("stale");
        assertThat(listFitState(cookie, jobId)).isEqualTo("stale");
    }

    @Test
    void listSummaryNamesMissingInputsWhenThereIsNothingToCompare() throws Exception {
        UUID noRequirements = UUID.fromString(createJob("No requirements here.", List.of()).get("id").asText());
        String cookie = interaction();

        assertThat(fit(cookie, noRequirements).get("state").asText()).isEqualTo("unable_to_assess");
        assertThat(listFitState(cookie, noRequirements)).isEqualTo("missing_inputs");
    }

    private String listFitState(String cookie, UUID jobId) throws Exception {
        JsonNode jobs = json.readTree(client().get().uri("/api/v1/jobs")
                .header(HttpHeaders.COOKIE, cookie).retrieve().toEntity(String.class).getBody());
        for (JsonNode job : jobs) {
            if (jobId.toString().equals(job.get("id").asText())) {
                return job.get("fitSummary").get("state").asText();
            }
        }
        throw new AssertionError("Job not listed: " + jobId);
    }

    @Test
    void fitResponsesMatchThePublishedOpenApiContract() throws Exception {
        ResponseEntity<String> contractResponse = client().get().uri("/api/v1/openapi.yaml")
                .retrieve().toEntity(String.class);
        assertThat(contractResponse.getStatusCode().value()).isEqualTo(200);
        JsonNode contract = json.valueToTree(new org.yaml.snakeyaml.Yaml().load(contractResponse.getBody()));
        JsonNode paths = contract.get("paths");
        JsonNode refreshOp = paths.get("/jobs/{id}/match/evidence-fit").get("post");
        assertThat(refreshOp.get("operationId").asText()).isEqualTo("refreshEvidenceFit");
        assertThat(refreshOp.get("requestBody").get("content").get("application/json")
                .get("schema").get("$ref").asText()).isEqualTo("#/components/schemas/EvidenceFitRefreshRequest");

        JsonNode job = createJob("Contract check.", List.of("SQL"));
        UUID jobId = UUID.fromString(job.get("id").asText());
        UUID requirementId = UUID.fromString(job.get("requirements").get(0).get("id").asText());
        UUID evidenceId = UUID.fromString(createEvidence("skill", "SQL", "Built queries", null).get("id").asText());
        fake.reply.set("""
                {"mappings":[{"requirementId":"%s","support":"direct","evidenceIds":["%s"],"note":"Contract support."}]}
                """.formatted(requirementId, evidenceId));
        String cookie = interaction();
        UUID action = UUID.randomUUID();
        String token = grant(cookie, jobId, action);
        String refreshBody = "{\"actionId\":\"" + action + "\",\"confirmationToken\":\""
                + token.replace("\"", "\\\"") + "\"}";
        ResponseEntity<String> success = client().post().uri("/api/v1/jobs/{id}/match/evidence-fit", jobId)
                .header(HttpHeaders.COOKIE, cookie).contentType(MediaType.APPLICATION_JSON).body(refreshBody)
                .retrieve().toEntity(String.class);
        assertContract(contract, refreshOp, success.getStatusCode().value(),
                success.getHeaders().getContentType().toString(), json.readTree(success.getBody()));

        ResponseEntity<String> detail = client().get().uri("/api/v1/jobs/{id}/match", jobId)
                .retrieve().toEntity(String.class);
        assertContract(contract, paths.get("/jobs/{id}/match").get("get"), 200,
                detail.getHeaders().getContentType().toString(), json.readTree(detail.getBody()));
        ResponseEntity<String> list = client().get().uri("/api/v1/jobs")
                .retrieve().toEntity(String.class);
        assertContract(contract, paths.get("/jobs").get("get"), 200,
                list.getHeaders().getContentType().toString(), json.readTree(list.getBody()));

        RestClientResponseException conflict = catchError(() -> client().post()
                .uri("/api/v1/jobs/{id}/match/evidence-fit", jobId)
                .header(HttpHeaders.COOKIE, cookie).contentType(MediaType.APPLICATION_JSON)
                .body("{\"actionId\":\"" + UUID.randomUUID() + "\",\"confirmationToken\":\"bad\"}")
                .retrieve().toBodilessEntity());
        assertContract(contract, refreshOp, conflict.getStatusCode().value(),
                conflict.getResponseHeaders().getContentType().toString(),
                json.readTree(conflict.getResponseBodyAsString()));

        RestClientResponseException invalid = catchError(() -> client().post()
                .uri("/api/v1/jobs/{id}/match/evidence-fit", jobId)
                .contentType(MediaType.APPLICATION_JSON).body("{\"actionId\":\"bad\"}")
                .retrieve().toBodilessEntity());
        assertContract(contract, refreshOp, 400,
                invalid.getResponseHeaders().getContentType().toString(),
                json.readTree(invalid.getResponseBodyAsString()));
    }

    private static void assertContract(JsonNode contract, JsonNode operation, int status,
                                       String mediaType, JsonNode body) {
        JsonNode responses = operation.get("responses");
        JsonNode expected = responses.get(Integer.toString(status));
        if (expected == null) expected = responses.get("default");
        assertThat(expected).isNotNull();
        JsonNode resolved = resolveSchema(contract, expected);
        JsonNode content = resolved.get("content").get(mediaType);
        assertThat(content).withFailMessage("missing contract content for %s", mediaType).isNotNull();
        assertShape(contract, content.get("schema"), body);
    }

    private static JsonNode resolveSchema(JsonNode contract, JsonNode schema) {
        JsonNode ref = schema.get("$ref");
        return ref == null ? schema : contract.at(ref.asString().substring(1));
    }

    private static void assertShape(JsonNode contract, JsonNode schema, JsonNode value) {
        schema = resolveSchema(contract, schema);
        if (schema.has("allOf")) {
            for (JsonNode part : schema.get("allOf")) assertShape(contract, part, value);
            return;
        }
        if (value.isNull()) {
            assertThat(schema.path("nullable").asBoolean(false)).isTrue();
            return;
        }
        if (!schema.has("type")) return;
        switch (schema.path("type").asString()) {
            case "object" -> {
                assertThat(value.isObject()).isTrue();
                for (JsonNode required : schema.path("required")) assertThat(value.has(required.asText())).isTrue();
                JsonNode properties = schema.get("properties");
                for (String field : value.propertyNames()) {
                    if (properties.has(field)) assertShape(contract, properties.get(field), value.get(field));
                    else assertThat(schema.path("additionalProperties").asBoolean(true)).isTrue();
                }
            }
            case "array" -> {
                assertThat(value.isArray()).isTrue();
                for (JsonNode item : value) assertShape(contract, schema.get("items"), item);
            }
            case "boolean" -> assertThat(value.isBoolean()).isTrue();
            case "integer" -> assertThat(value.isIntegralNumber()).isTrue();
            case "string" -> {
                assertThat(value.isString()).isTrue();
                if (schema.has("enum")) assertThat(schema.get("enum").values()).contains(value);
                if ("uuid".equals(schema.path("format").asString())) UUID.fromString(value.asText());
                if ("date-time".equals(schema.path("format").asString())) java.time.Instant.parse(value.asText());
            }
            default -> throw new AssertionError("Unexpected contract type: " + schema);
        }
    }

    private String csrf(String cookie) throws Exception {
        var session = client().get().uri("/api/v1/confirmations/session").header(HttpHeaders.COOKIE, cookie)
                .header("X-Nextora-Interaction", "browser").retrieve().toEntity(String.class);
        return json.readTree(session.getBody()).get("csrfToken").asText();
    }

    private String issueRemove(String cookie, String csrf, UUID jobId, UUID actionId) throws Exception {
        String body = client().post().uri("/api/v1/confirmations").header(HttpHeaders.COOKIE, cookie)
                .header("X-CSRF-Token", csrf).contentType(MediaType.APPLICATION_JSON)
                .body("{\"purpose\":\"job_remove\",\"resourceId\":\"" + jobId + "\",\"actionId\":\""
                        + actionId + "\",\"intent\":{}}")
                .retrieve().toEntity(String.class).getBody();
        return json.readTree(body).get("confirmationToken").asText();
    }

    private void patchEvidence(UUID evidenceId, String description) throws Exception {
        client().patch().uri("/api/v1/evidence/{id}", evidenceId).contentType(MediaType.APPLICATION_JSON)
                .body("{\"description\":" + json.writeValueAsString(description) + "}")
                .retrieve().toBodilessEntity();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(15, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private JsonNode fit(String cookie, UUID jobId) throws Exception {
        return json.readTree(client().get().uri("/api/v1/jobs/{id}/match", jobId)
                .header(HttpHeaders.COOKIE, cookie).retrieve().toEntity(String.class).getBody()).get("fit");
    }

    private void patchRequirement(UUID jobId, UUID requirementId, String text) throws Exception {
        client().patch().uri("/api/v1/jobs/{id}", jobId).contentType(MediaType.APPLICATION_JSON)
                .body("""
                        {"requirements":[{"id":"%s","text":%s,"priority":"must_have"}]}
                        """.formatted(requirementId, json.writeValueAsString(text)))
                .retrieve().toBodilessEntity();
    }

    private static JsonNode rowFor(JsonNode rows, UUID requirementId) {
        for (JsonNode row : rows) {
            if (requirementId.toString().equals(row.get("requirementId").asText())) return row;
        }
        throw new AssertionError("Missing row for " + requirementId);
    }

    private UUID insertEvidenceRow(UUID owner, UUID id, String status) {
        jdbc.sql("""
                INSERT INTO evidence_item
                    (user_id, id, kind, title, description, organization, source, cv_version_id, status)
                VALUES (:owner, :id, 'skill', 'Synthetic', 'Synthetic claim', NULL, 'manual', NULL, :status)
                """).param("owner", owner).param("id", id).param("status", status).update();
        return id;
    }

    private String interaction() {
        var response = client().get().uri("/api/v1/confirmations/session")
                .header("X-Nextora-Interaction", "browser").retrieve().toEntity(String.class);
        return response.getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";")[0];
    }

    private String grant(String cookie, UUID jobId, UUID actionId) throws Exception {
        var session = client().get().uri("/api/v1/confirmations/session").header(HttpHeaders.COOKIE, cookie)
                .header("X-Nextora-Interaction", "browser").retrieve().toEntity(String.class);
        String csrf = json.readTree(session.getBody()).get("csrfToken").asText();
        String body = client().post().uri("/api/v1/confirmations").header(HttpHeaders.COOKIE, cookie)
                .header("X-CSRF-Token", csrf).contentType(MediaType.APPLICATION_JSON)
                .body("{\"purpose\":\"map_requirements\",\"resourceId\":\"" + jobId + "\",\"actionId\":\"" + actionId
                        + "\",\"intent\":{\"provider\":\"Anthropic\",\"model\":\"claude-opus-5-5\","
                        + "\"disclosureVersion\":1,\"categories\":[\"job_requirements\",\"confirmed_evidence\"]}}")
                .retrieve().toEntity(String.class).getBody();
        return json.readTree(body).get("confirmationToken").asText();
    }

    private JsonNode refresh(String cookie, UUID jobId, UUID actionId, String token) throws Exception {
        String body = client().post().uri("/api/v1/jobs/{id}/match/evidence-fit", jobId)
                .header(HttpHeaders.COOKIE, cookie).contentType(MediaType.APPLICATION_JSON)
                .body("{\"actionId\":\"" + actionId + "\",\"confirmationToken\":" + json.writeValueAsString(token) + "}")
                .retrieve().toEntity(String.class).getBody();
        return json.readTree(body);
    }

    private JsonNode createEvidence(String kind, String title, String description, String organization) throws Exception {
        String body = client().post().uri("/api/v1/evidence").contentType(MediaType.APPLICATION_JSON)
                .body("{\"kind\":" + json.writeValueAsString(kind)
                        + ",\"title\":" + json.writeValueAsString(title)
                        + ",\"description\":" + json.writeValueAsString(description)
                        + ",\"organization\":" + json.writeValueAsString(organization)
                        + ",\"startDate\":null,\"endDate\":null}")
                .retrieve().toEntity(String.class).getBody();
        return json.readTree(body);
    }

    private JsonNode createJob(String rawText, List<String> requirements) throws Exception {
        StringBuilder reqs = new StringBuilder();
        for (String requirement : requirements) {
            if (!reqs.isEmpty()) reqs.append(',');
            reqs.append("{\"text\":").append(json.writeValueAsString(requirement))
                    .append(",\"priority\":\"must_have\"}");
        }
        String body = "{\"rawText\":" + json.writeValueAsString(rawText)
                + ",\"fields\":{\"title\":\"Analyst\"},\"requirements\":[" + reqs + "]}";
        String created = client().post().uri("/api/v1/jobs").contentType(MediaType.APPLICATION_JSON)
                .body(body).retrieve().toEntity(String.class).getBody();
        return json.readTree(created).get("job");
    }

    private RestClientResponseException catchError(Runnable request) {
        try {
            request.run();
            throw new AssertionError("expected HTTP error");
        } catch (RestClientResponseException e) {
            return e;
        }
    }

    static class FakeState {
        final AtomicInteger calls = new AtomicInteger();
        final List<String> inputs = new CopyOnWriteArrayList<>();
        final AtomicReference<String> reply = new AtomicReference<>("{\"mappings\":[]}");
        final Queue<String> replies = new ConcurrentLinkedQueue<>();
        final AtomicReference<RuntimeException> failure = new AtomicReference<>();
        final Queue<RuntimeException> failures = new ConcurrentLinkedQueue<>();
        final AtomicReference<Runnable> hook = new AtomicReference<>();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeProvider {
        @Bean FakeState fakeState() { return new FakeState(); }

        @Bean @Primary
        TaskProvider provider(FakeState fake) {
            return (purpose, text, timeout) -> {
                fake.calls.incrementAndGet();
                fake.inputs.add(text);
                Runnable action = fake.hook.get();
                if (action != null) action.run();
                RuntimeException queuedFailure = fake.failures.poll();
                if (queuedFailure == null) queuedFailure = fake.failure.get();
                if (queuedFailure != null) throw queuedFailure;
                String reply = fake.replies.poll();
                if (reply == null) reply = fake.reply.get();
                return new TaskProvider.ProviderReply(reply, 11, 7);
            };
        }
    }
}
