package com.nextora.workspace;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestPropertySource(properties = "ANTHROPIC_API_KEY=")
class ApplicationApiTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    JdbcClient jdbc;

    private static final UUID DEFAULT_USER = UUID.fromString("00000000-0000-4000-8000-000000000001");

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void twoAttemptsForOneJobStartSavedWithNoEvents() throws Exception {
        String created = client()
                .post()
                .uri("/api/v1/jobs")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"fields\":{\"title\":\"Analyst\",\"hiringCompany\":\"Acme\"}}")
                .retrieve()
                .body(String.class);
        UUID jobId = UUID.fromString(objectMapper.readTree(created).get("job").get("id").asString());

        JsonNode first = createAttempt(jobId);
        JsonNode second = createAttempt(jobId);

        assertThat(first.get("id").asString()).isNotEqualTo(second.get("id").asString());
        for (JsonNode attempt : new JsonNode[] {first, second}) {
            assertThat(attempt.get("status").asString()).isEqualTo("saved");
            assertThat(attempt.get("statusRevision").asLong()).isZero();
            assertThat(attempt.get("appliedAt").isNull()).isTrue();
            assertThat(attempt.get("submittedCvVersionId").isNull()).isTrue();
            assertThat(attempt.get("jobId").asString()).isEqualTo(jobId.toString());
            String events = client()
                    .get()
                    .uri("/api/v1/applications/" + attempt.get("id").asString() + "/events")
                    .retrieve()
                    .body(String.class);
            assertThat(objectMapper.readTree(events)).isEmpty();
        }
    }

    @Test
    void missingAndForeignReferencesAreIndistinguishable() throws Exception {
        UUID foreignJob = UUID.randomUUID();
        jdbc.sql(
                        """
                                INSERT INTO candidate (id) VALUES (:id) ON CONFLICT DO NOTHING
                                """)
                .param("id", UUID.fromString("00000000-0000-4000-8000-000000000002"))
                .update();
        jdbc.sql(
                        """
                                INSERT INTO job (user_id, id, status, requirements_revision, field_origins)
                                VALUES (:u, :id, 'manual', 1, '{}'::jsonb)
                                """)
                .param("u", UUID.fromString("00000000-0000-4000-8000-000000000002"))
                .param("id", foreignJob)
                .update();

        JsonNode missing = problem(UUID.randomUUID());
        JsonNode foreign = problem(foreignJob);
        assertThat(missing.get("code").asString()).isEqualTo("NOT_FOUND");
        assertThat(foreign.get("status").asInt()).isEqualTo(missing.get("status").asInt());
        assertThat(foreign.get("code").asString()).isEqualTo(missing.get("code").asString());
        assertThat(foreign.get("title").asString()).isEqualTo(missing.get("title").asString());
        Long attempts = jdbc.sql("SELECT COUNT(*) FROM application WHERE job_id = :id")
                .param("id", foreignJob)
                .query(Long.class)
                .single();
        assertThat(attempts).isZero();
    }

    private JsonNode problem(UUID jobId) throws Exception {
        try {
            client().post()
                    .uri("/api/v1/applications")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"jobId\":\"" + jobId + "\"}")
                    .retrieve()
                    .body(String.class);
            throw new AssertionError("expected not found");
        } catch (RestClientResponseException ex) {
            assertThat(ex.getStatusCode().value()).isEqualTo(404);
            return objectMapper.readTree(ex.getResponseBodyAsString());
        }
    }

    @Test
    void jobCorrectionAppearsLiveWithoutChangingAttempts() throws Exception {
        String created = client()
                .post()
                .uri("/api/v1/jobs")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"fields\":{\"title\":\"Original title\",\"hiringCompany\":\"Acme\"}}")
                .retrieve()
                .body(String.class);
        UUID jobId = UUID.fromString(objectMapper.readTree(created).get("job").get("id").asString());
        UUID first = UUID.fromString(createAttempt(jobId).get("id").asString());
        UUID second = UUID.fromString(createAttempt(jobId).get("id").asString());

        client().patch()
                .uri("/api/v1/jobs/" + jobId)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"fields\":{\"title\":\"Corrected title\"}}")
                .retrieve()
                .toBodilessEntity();

        for (UUID attemptId : new UUID[] {first, second}) {
            JsonNode attempt = objectMapper.readTree(client()
                    .get()
                    .uri("/api/v1/applications/" + attemptId)
                    .retrieve()
                    .body(String.class));
            assertThat(attempt.get("status").asString()).isEqualTo("saved");
            assertThat(attempt.get("statusRevision").asLong()).isZero();
            assertThat(attempt.get("job").get("title").asString()).isEqualTo("Corrected title");
        }
    }

    @Test
    void listsFilterByStatusAndSortDeadlinesWithNullsLast() throws Exception {
        UUID jobId = createJob();
        UUID early = UUID.fromString(createAttempt(jobId, "2026-12-01", "saved").get("id").asString());
        UUID late = UUID.fromString(createAttempt(jobId, "2026-12-20", "saved").get("id").asString());
        UUID none = UUID.fromString(createAttempt(jobId, null, "saved").get("id").asString());
        UUID preparing = UUID.fromString(createAttempt(jobId, "2026-12-05", "preparing").get("id").asString());

        JsonNode ascending = list("status=saved&sort=deadline_asc");
        assertThat(idsForJob(ascending, jobId)).containsExactly(early.toString(), late.toString(), none.toString());

        JsonNode descending = list("status=saved&sort=deadline_desc");
        assertThat(idsForJob(descending, jobId)).containsExactly(late.toString(), early.toString(), none.toString());
        assertThat(ids(ascending)).doesNotContain(preparing.toString());
        ascending.forEach(attempt -> assertThat(attempt.get("status").asString()).isEqualTo("saved"));
    }

    @Test
    void metadataPatchDistinguishesOmittedAndNull() throws Exception {
        UUID jobId = createJob();
        UUID id = UUID.fromString(createAttempt(jobId, "2026-12-01", "saved").get("id").asString());
        String base = "{\"jobId\":\"" + jobId + "\",\"deadline\":\"2026-12-01\",\"notes\":\"Original note\"}";
        String attempt = client()
                .post()
                .uri("/api/v1/applications")
                .contentType(MediaType.APPLICATION_JSON)
                .body(base)
                .retrieve()
                .body(String.class);
        UUID attemptId = UUID.fromString(objectMapper.readTree(attempt).get("id").asString());

        JsonNode omitted = patch(attemptId, "{\"notes\":\"Edited note\"}");
        assertThat(omitted.get("notes").asString()).isEqualTo("Edited note");
        assertThat(omitted.get("deadline").asString()).isEqualTo("2026-12-01");

        JsonNode cleared = patch(attemptId, "{\"notes\":null,\"deadline\":null}");
        assertThat(cleared.get("notes").isNull()).isTrue();
        assertThat(cleared.get("deadline").isNull()).isTrue();
        assertThat(cleared.get("status").asString()).isEqualTo("saved");
        assertThat(cleared.get("statusRevision").asLong()).isZero();

        assertThatThrownBy(() -> patch(attemptId, "{\"jobId\":\"" + UUID.randomUUID() + "\"}"))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> assertThat(((RestClientResponseException) ex).getStatusCode().value()).isEqualTo(400));
        assertThat(id).isNotNull();
    }

    private JsonNode patch(UUID id, String body) throws Exception {
        return objectMapper.readTree(client()
                .patch()
                .uri("/api/v1/applications/" + id)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(String.class));
    }

    private UUID createJob() throws Exception {
        String created = client()
                .post()
                .uri("/api/v1/jobs")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"fields\":{\"title\":\"Listed role\"}}")
                .retrieve()
                .body(String.class);
        return UUID.fromString(objectMapper.readTree(created).get("job").get("id").asString());
    }

    private JsonNode createAttempt(UUID jobId, String deadline, String ignoredStatus) throws Exception {
        String deadlineJson = deadline == null ? "" : ",\"deadline\":\"" + deadline + "\"";
        String body = client()
                .post()
                .uri("/api/v1/applications")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"jobId\":\"" + jobId + "\"" + deadlineJson + "}")
                .retrieve()
                .body(String.class);
        JsonNode attempt = objectMapper.readTree(body);
        if (!"saved".equals(ignoredStatus)) {
            jdbc.sql("UPDATE application SET status = :status WHERE id = :id")
                    .param("status", ignoredStatus)
                    .param("id", UUID.fromString(attempt.get("id").asString()))
                    .update();
        }
        return attempt;
    }

    private JsonNode list(String query) throws Exception {
        return objectMapper.readTree(client()
                .get()
                .uri("/api/v1/applications?" + query)
                .retrieve()
                .body(String.class));
    }

    private java.util.List<String> idsForJob(JsonNode attempts, UUID jobId) {
        java.util.List<String> result = new java.util.ArrayList<>();
        attempts.forEach(
                attempt -> {
                    if (jobId.toString().equals(attempt.get("jobId").asString())) {
                        result.add(attempt.get("id").asString());
                    }
                });
        return result;
    }

    private java.util.List<String> ids(JsonNode attempts) {
        java.util.List<String> result = new java.util.ArrayList<>();
        attempts.forEach(attempt -> result.add(attempt.get("id").asString()));
        return result;
    }

    private JsonNode createAttempt(UUID jobId) throws Exception {
        String body = client()
                .post()
                .uri("/api/v1/applications")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"jobId\":\"" + jobId + "\"}")
                .retrieve()
                .body(String.class);
        return objectMapper.readTree(body);
    }
}
