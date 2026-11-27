package com.nextora.workspace;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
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
class StatusActionTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    org.springframework.jdbc.core.simple.JdbcClient jdbc;

    private static final UUID DEFAULT_USER = UUID.fromString("00000000-0000-4000-8000-000000000001");

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void directMovesRecordActualTransitionsAndRevisions() throws Exception {
        UUID appId = newAttempt();
        UUID offerAction = UUID.randomUUID();
        JsonNode toOffer = act(appId, offerAction, 0, "offer", "Strong fit");
        assertThat(toOffer.get("currentStatus").asString()).isEqualTo("offer");
        assertThat(toOffer.get("statusRevision").asLong()).isEqualTo(1);
        assertThat(toOffer.get("replayed").asBoolean()).isFalse();
        assertThat(toOffer.get("eventId").isNull()).isFalse();
        assertThat(toOffer.get("actionId").asString()).isEqualTo(offerAction.toString());

        JsonNode toPreparing = act(appId, UUID.randomUUID(), 1, "preparing", null);
        assertThat(toPreparing.get("currentStatus").asString()).isEqualTo("preparing");
        assertThat(toPreparing.get("statusRevision").asLong()).isEqualTo(2);

        JsonNode events = events(appId);
        assertThat(events).hasSize(2);
        assertThat(events.get(0).get("fromStatus").asString()).isEqualTo("saved");
        assertThat(events.get(0).get("toStatus").asString()).isEqualTo("offer");
        assertThat(events.get(0).get("note").asString()).isEqualTo("Strong fit");
        assertThat(events.get(1).get("fromStatus").asString()).isEqualTo("offer");
        assertThat(events.get(1).get("toStatus").asString()).isEqualTo("preparing");
    }

    @Test
    void appliedWithoutApprovalWritesNothing() throws Exception {
        UUID appId = newAttempt();
        assertThatThrownBy(() -> act(appId, UUID.randomUUID(), 0, "applied", null))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> assertThat(((RestClientResponseException) ex).getStatusCode().value()).isEqualTo(409));

        JsonNode application = get(appId);
        assertThat(application.get("status").asString()).isEqualTo("saved");
        assertThat(application.get("statusRevision").asLong()).isZero();
        assertThat(events(appId)).isEmpty();
    }

    @Test
    void staleViewIsRejectedEvenAfterAChangeAwayAndBack() throws Exception {
        UUID appId = newAttempt();
        act(appId, UUID.randomUUID(), 0, "offer", null);
        act(appId, UUID.randomUUID(), 1, "saved", null);

        JsonNode stale = problem(appId, UUID.randomUUID(), 0, "preparing");
        assertThat(stale.get("code").asString()).isEqualTo("STATUS_STALE");
        assertThat(stale.get("currentStatus").asString()).isEqualTo("saved");
        assertThat(stale.get("statusRevision").asLong()).isEqualTo(2);

        JsonNode application = get(appId);
        assertThat(application.get("status").asString()).isEqualTo("saved");
        assertThat(application.get("statusRevision").asLong()).isEqualTo(2);
        assertThat(events(appId)).hasSize(2);
    }

    @Test
    void replayReturnsOriginalEventAndLatestState() throws Exception {
        UUID appId = newAttempt();
        UUID firstAction = UUID.randomUUID();
        JsonNode first = act(appId, firstAction, 0, "offer", "Note A");
        UUID firstEvent = UUID.fromString(first.get("eventId").asString());

        act(appId, UUID.randomUUID(), 1, "interviewing", null);

        JsonNode replay = act(appId, firstAction, 0, "offer", "Note A");
        assertThat(replay.get("replayed").asBoolean()).isTrue();
        assertThat(replay.get("eventId").asString()).isEqualTo(firstEvent.toString());
        assertThat(replay.get("currentStatus").asString()).isEqualTo("interviewing");
        assertThat(replay.get("statusRevision").asLong()).isEqualTo(2);
        assertThat(events(appId)).hasSize(2);

        JsonNode conflict = problem(appId, firstAction, 0, "rejected");
        assertThat(conflict.get("code").asString()).isEqualTo("ACTION_ID_CONFLICT");
        assertThat(events(appId)).hasSize(2);
    }

    @Test
    void sameStatusActionAcknowledgesWithoutTouchingHistory() throws Exception {
        UUID appId = newAttempt();
        UUID actionId = UUID.randomUUID();
        JsonNode noop = act(appId, actionId, 0, "saved", null);
        assertThat(noop.get("eventId").isNull()).isTrue();
        assertThat(noop.get("replayed").asBoolean()).isFalse();
        assertThat(noop.get("currentStatus").asString()).isEqualTo("saved");
        assertThat(noop.get("statusRevision").asLong()).isZero();

        JsonNode replay = act(appId, actionId, 0, "saved", null);
        assertThat(replay.get("replayed").asBoolean()).isTrue();
        assertThat(replay.get("eventId").isNull()).isTrue();
        assertThat(get(appId).get("statusRevision").asLong()).isZero();
        assertThat(events(appId)).isEmpty();

        JsonNode staleNoop = problem(appId, UUID.randomUUID(), 7, "saved");
        assertThat(staleNoop.get("code").asString()).isEqualTo("STATUS_STALE");
        assertThat(events(appId)).isEmpty();
    }

    @Test
    void concurrentDuplicatesProduceOneEvent() throws Exception {
        UUID appId = newAttempt();
        UUID actionId = UUID.randomUUID();
        var ready = new java.util.concurrent.CountDownLatch(2);
        var go = new java.util.concurrent.CountDownLatch(1);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.List<java.util.concurrent.Future<JsonNode>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return act(appId, actionId, 0, "offer", "Same");
                }));
            }
            ready.await();
            go.countDown();
            JsonNode a = futures.get(0).get();
            JsonNode b = futures.get(1).get();
            assertThat(events(appId)).hasSize(1);
            assertThat(get(appId).get("statusRevision").asLong()).isEqualTo(1);
            String eventId = events(appId).get(0).get("id").asString();
            assertThat(java.util.List.of(a.get("eventId").asString(), b.get("eventId").asString()))
                    .contains(eventId);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void failedHistoryWriteRollsBackStatus() throws Exception {
        UUID appId = newAttempt();
        // A pre-existing event at revision 1 makes the next event insert fail on the unique key.
        jdbcInsertConflictingEvent(appId);
        assertThatThrownBy(() -> act(appId, UUID.randomUUID(), 0, "offer", "Attempt"))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> assertThat(((RestClientResponseException) ex).getStatusCode().value()).isEqualTo(500));

        JsonNode application = get(appId);
        assertThat(application.get("status").asString()).isEqualTo("saved");
        assertThat(application.get("statusRevision").asLong()).isZero();
        assertThat(events(appId)).hasSize(1);

        jdbc.sql("DELETE FROM application_status_event WHERE application_id = :id")
                .param("id", appId)
                .update();
        JsonNode retried = act(appId, UUID.randomUUID(), 0, "offer", "Attempt");
        assertThat(retried.get("statusRevision").asLong()).isEqualTo(1);
        assertThat(events(appId)).hasSize(1);
    }

    private void jdbcInsertConflictingEvent(UUID appId) {
        jdbc.sql(
                        """
                                INSERT INTO application_status_event
                                (user_id, application_id, id, action_id, from_status, to_status, occurred_at, note, status_revision)
                                VALUES (:u, :app, :id, :action, 'saved', 'preparing', NOW(), NULL, 1)
                                """)
                .param("u", DEFAULT_USER)
                .param("app", appId)
                .param("id", UUID.randomUUID())
                .param("action", UUID.randomUUID())
                .update();
    }

    private JsonNode problem(UUID appId, UUID actionId, long expectedRevision, String toStatus)
            throws Exception {
        try {
            act(appId, actionId, expectedRevision, toStatus, null);
            throw new AssertionError("expected conflict");
        } catch (RestClientResponseException ex) {
            assertThat(ex.getStatusCode().value()).isEqualTo(409);
            return objectMapper.readTree(ex.getResponseBodyAsString());
        }
    }

    private UUID newAttempt() throws Exception {
        String job = client()
                .post()
                .uri("/api/v1/jobs")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"fields\":{\"title\":\"Tracker role\"}}")
                .retrieve()
                .body(String.class);
        UUID jobId = UUID.fromString(objectMapper.readTree(job).get("job").get("id").asString());
        String attempt = client()
                .post()
                .uri("/api/v1/applications")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"jobId\":\"" + jobId + "\"}")
                .retrieve()
                .body(String.class);
        return UUID.fromString(objectMapper.readTree(attempt).get("id").asString());
    }

    private JsonNode act(UUID appId, UUID actionId, long expectedRevision, String toStatus, String note)
            throws Exception {
        String noteJson = note == null ? "" : ",\"note\":\"" + note + "\"";
        String body =
                "{\"actionId\":\""
                        + actionId
                        + "\",\"expectedStatusRevision\":"
                        + expectedRevision
                        + ",\"toStatus\":\""
                        + toStatus
                        + "\""
                        + noteJson
                        + "}";
        return objectMapper.readTree(client()
                .post()
                .uri("/api/v1/applications/" + appId + "/status-actions")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(String.class));
    }

    private JsonNode get(UUID appId) throws Exception {
        return objectMapper.readTree(client()
                .get()
                .uri("/api/v1/applications/" + appId)
                .retrieve()
                .body(String.class));
    }

    private JsonNode events(UUID appId) throws Exception {
        return objectMapper.readTree(client()
                .get()
                .uri("/api/v1/applications/" + appId + "/events")
                .retrieve()
                .body(String.class));
    }
}
