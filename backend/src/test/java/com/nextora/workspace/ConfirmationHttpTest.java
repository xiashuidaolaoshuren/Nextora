package com.nextora.workspace;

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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestPropertySource(properties = "ANTHROPIC_API_KEY=")
class ConfirmationHttpTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper objectMapper;

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void sessionBootstrapRequiresSameOriginHeaderAndReturnsCsrf() throws Exception {
        assertThatThrownBy(() -> client()
                        .get()
                        .uri("/api/v1/confirmations/session")
                        .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                        .retrieve()
                        .body(String.class))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> assertThat(((RestClientResponseException) ex).getStatusCode().value()).isEqualTo(403));

        var response = client()
                .get()
                .uri("/api/v1/confirmations/session")
                .header("X-Nextora-Interaction", "browser")
                .retrieve()
                .toEntity(String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getFirst("Cache-Control")).contains("no-store");
        String setCookie = response.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
        assertThat(setCookie).contains("JSESSIONID").containsIgnoringCase("httponly");
        assertThat(objectMapper.readTree(response.getBody()).get("csrfToken").asString()).isNotBlank();
    }

    @Test
    void issuingNeedsJsonCsrfAndTheSession() throws Exception {
        var session = client()
                .get()
                .uri("/api/v1/confirmations/session")
                .header("X-Nextora-Interaction", "browser")
                .retrieve()
                .toEntity(String.class);
        String cookie = session.getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";")[0];
        String csrf = objectMapper.readTree(session.getBody()).get("csrfToken").asString();
        UUID appId = newAttempt();

        String body =
                "{\"purpose\":\"application_applied\",\"resourceId\":\""
                        + appId
                        + "\",\"actionId\":\""
                        + UUID.randomUUID()
                        + "\",\"expectedRevision\":0,\"intent\":{\"toStatus\":\"applied\"}}";

        assertThatThrownBy(() -> client()
                        .post()
                        .uri("/api/v1/confirmations")
                        .header(HttpHeaders.COOKIE, cookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(body)
                        .retrieve()
                        .body(String.class))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> assertThat(((RestClientResponseException) ex).getStatusCode().value()).isEqualTo(403));

        assertThatThrownBy(() -> client()
                        .post()
                        .uri("/api/v1/confirmations")
                        .header(HttpHeaders.COOKIE, cookie)
                        .header("X-CSRF-Token", "wrong")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(body)
                        .retrieve()
                        .body(String.class))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> assertThat(((RestClientResponseException) ex).getStatusCode().value()).isEqualTo(403));

        JsonNode issued = objectMapper.readTree(client()
                .post()
                .uri("/api/v1/confirmations")
                .header(HttpHeaders.COOKIE, cookie)
                .header("X-CSRF-Token", csrf)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(String.class));
        assertThat(issued.get("confirmationToken").asString()).isNotBlank();
    }

    @Test
    void unlistedPurposeIsRefused() throws Exception {
        var session = client()
                .get()
                .uri("/api/v1/confirmations/session")
                .header("X-Nextora-Interaction", "browser")
                .retrieve()
                .toEntity(String.class);
        String cookie = session.getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";")[0];
        String csrf = objectMapper.readTree(session.getBody()).get("csrfToken").asString();

        assertThatThrownBy(() -> client()
                        .post()
                        .uri("/api/v1/confirmations")
                        .header(HttpHeaders.COOKIE, cookie)
                        .header("X-CSRF-Token", csrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"purpose\":\"anything\",\"actionId\":\"" + UUID.randomUUID() + "\",\"intent\":{}}")
                        .retrieve()
                        .body(String.class))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> assertThat(((RestClientResponseException) ex).getStatusCode().value()).isEqualTo(400));
    }

    @Test
    void grantPermitsOnlyItsExactAppliedTransition() throws Exception {
        var session = client()
                .get()
                .uri("/api/v1/confirmations/session")
                .header("X-Nextora-Interaction", "browser")
                .retrieve()
                .toEntity(String.class);
        String cookie = session.getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";")[0];
        String csrf = objectMapper.readTree(session.getBody()).get("csrfToken").asString();
        UUID appId = newAttempt();
        UUID actionId = UUID.randomUUID();

        String token = issue(cookie, csrf, appId, actionId, 0, "Sent on Monday");

        assertThatThrownBy(() -> applyStatus(appId, actionId, 0, "applied", "Different note", token, cookie))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> assertThat(((RestClientResponseException) ex).getStatusCode().value()).isEqualTo(409));

        JsonNode applied = objectMapper.readTree(applyStatus(appId, actionId, 0, "applied", "Sent on Monday", token, cookie));
        assertThat(applied.get("currentStatus").asString()).isEqualTo("applied");
        assertThat(applied.get("statusRevision").asLong()).isEqualTo(1);

        JsonNode attempt = objectMapper.readTree(client()
                .get()
                .uri("/api/v1/applications/" + appId)
                .retrieve()
                .body(String.class));
        assertThat(attempt.get("appliedAt").isNull()).isFalse();

        JsonNode replay = objectMapper.readTree(applyStatus(appId, actionId, 0, "applied", "Sent on Monday", null, null));
        assertThat(replay.get("replayed").asBoolean()).isTrue();
        assertThat(replay.get("statusRevision").asLong()).isEqualTo(1);

        UUID otherAttempt = newAttempt();
        UUID otherAction = UUID.randomUUID();
        assertThatThrownBy(() -> applyStatus(otherAttempt, otherAction, 0, "applied", "Sent on Monday", token, cookie))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> assertThat(((RestClientResponseException) ex).getStatusCode().value()).isEqualTo(409));

        JsonNode untouched = objectMapper.readTree(client()
                .get()
                .uri("/api/v1/applications/" + otherAttempt)
                .retrieve()
                .body(String.class));
        assertThat(untouched.get("status").asString()).isEqualTo("saved");
        assertThat(untouched.get("statusRevision").asLong()).isZero();
    }

    private String issue(String cookie, String csrf, UUID appId, UUID actionId, long revision, String note)
            throws Exception {
        String noteJson = note == null ? "" : ",\"note\":\"" + note + "\"";
        String body =
                "{\"purpose\":\"application_applied\",\"resourceId\":\""
                        + appId
                        + "\",\"actionId\":\""
                        + actionId
                        + "\",\"expectedRevision\":"
                        + revision
                        + ",\"intent\":{\"toStatus\":\"applied\""
                        + noteJson
                        + "}}";
        JsonNode issued = objectMapper.readTree(client()
                .post()
                .uri("/api/v1/confirmations")
                .header(HttpHeaders.COOKIE, cookie)
                .header("X-CSRF-Token", csrf)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(String.class));
        return issued.get("confirmationToken").asString();
    }

    private String applyStatus(
            UUID appId, UUID actionId, long revision, String toStatus, String note, String token, String cookie) {
        String noteJson = note == null ? "" : ",\"note\":\"" + note + "\"";
        String tokenJson = token == null ? "" : ",\"confirmationToken\":\"" + token + "\"";
        var request = client()
                .post()
                .uri("/api/v1/applications/" + appId + "/status-actions")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"actionId\":\""
                        + actionId
                        + "\",\"expectedStatusRevision\":"
                        + revision
                        + ",\"toStatus\":\""
                        + toStatus
                        + "\""
                        + noteJson
                        + tokenJson
                        + "}");
        if (cookie != null) {
            request = request.header(HttpHeaders.COOKIE, cookie);
        }
        return request.retrieve().body(String.class);
    }

    private UUID newAttempt() throws Exception {
        String job = client()
                .post()
                .uri("/api/v1/jobs")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"fields\":{\"title\":\"Approval role\"}}")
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
}
