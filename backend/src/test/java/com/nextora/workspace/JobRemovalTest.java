package com.nextora.workspace;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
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
class JobRemovalTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    JdbcClient jdbc;

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void approvedRemovalDeletesAnUnreferencedJobOnce() throws Exception {
        UUID jobId = createJob("Removable role");
        String cookie = sessionCookie();
        String csrf = csrf(cookie);
        UUID actionId = UUID.randomUUID();
        String token = issueRemove(cookie, csrf, jobId, actionId);

        var deleted = remove(jobId, actionId, token, cookie);
        assertThat(deleted.getStatusCode().value()).isEqualTo(204);
        assertThat(jobCount(jobId)).isZero();

        assertThatThrownBy(() -> remove(jobId, UUID.randomUUID(), token, cookie))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> assertThat(((RestClientResponseException) ex).getStatusCode().value()).isEqualTo(404));
    }

    @Test
    void removalNeedsAValidGrant() throws Exception {
        UUID jobId = createJob("Guarded role");
        String cookie = sessionCookie();
        String csrf = csrf(cookie);
        UUID actionId = UUID.randomUUID();
        String token = issueRemove(cookie, csrf, jobId, actionId);

        assertThatThrownBy(() -> remove(jobId, actionId, null, cookie))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> assertThat(((RestClientResponseException) ex).getStatusCode().value()).isEqualTo(409));
        assertThatThrownBy(() -> remove(UUID.randomUUID(), actionId, token, cookie))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> assertThat(((RestClientResponseException) ex).getStatusCode().value()).isEqualTo(404));

        assertThatThrownBy(() -> remove(jobId, UUID.randomUUID(), token, cookie))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> assertThat(((RestClientResponseException) ex).getStatusCode().value()).isEqualTo(409));
        assertThat(jobCount(jobId)).isEqualTo(1);
    }

    @Test
    void linkedJobCannotBeRemoved() throws Exception {
        UUID jobId = createJob("Tracked role");
        client()
                .post()
                .uri("/api/v1/applications")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"jobId\":\"" + jobId + "\"}")
                .retrieve()
                .body(String.class);

        String cookie = sessionCookie();
        String csrf = csrf(cookie);
        UUID actionId = UUID.randomUUID();
        String token = issueRemove(cookie, csrf, jobId, actionId);

        assertThatThrownBy(() -> remove(jobId, actionId, token, cookie))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> {
                    var failure = (RestClientResponseException) ex;
                    assertThat(failure.getStatusCode().value()).isEqualTo(409);
                    assertThat(failure.getResponseBodyAsString()).contains("JOB_HAS_APPLICATIONS");
                });
        assertThat(jobCount(jobId)).isEqualTo(1);
        Long attempts = jdbc.sql("SELECT COUNT(*) FROM application WHERE job_id = :id")
                .param("id", jobId)
                .query(Long.class)
                .single();
        assertThat(attempts).isEqualTo(1);
    }

    @Test
    void correctionAfterRemovalIsANormal404() throws Exception {
        UUID jobId = createJob("Correctable role");
        String cookie = sessionCookie();
        String csrf = csrf(cookie);
        UUID actionId = UUID.randomUUID();
        String token = issueRemove(cookie, csrf, jobId, actionId);
        remove(jobId, actionId, token, cookie);

        assertThatThrownBy(() -> client()
                        .patch()
                        .uri("/api/v1/jobs/" + jobId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"fields\":{\"title\":\"Late correction\"}}")
                        .retrieve()
                        .body(String.class))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> assertThat(((RestClientResponseException) ex).getStatusCode().value()).isEqualTo(404));
        assertThat(jobCount(jobId)).isZero();
    }

    private org.springframework.http.ResponseEntity<Void> remove(
            UUID jobId, UUID actionId, String token, String cookie) {
        var request = client()
                .delete()
                .uri("/api/v1/jobs/" + jobId)
                .header("X-Action-Id", actionId.toString());
        if (token != null) {
            request = request.header("X-Confirmation-Token", token);
        }
        if (cookie != null) {
            request = request.header(HttpHeaders.COOKIE, cookie);
        }
        return request.retrieve().toBodilessEntity();
    }

    private void expectFailure(Runnable call, int status) {
        assertThatThrownBy(call::run)
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> assertThat(((RestClientResponseException) ex).getStatusCode().value()).isEqualTo(status));
    }

    private UUID createJob(String title) throws Exception {
        String created = client()
                .post()
                .uri("/api/v1/jobs")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"fields\":{\"title\":\"" + title + "\"}}")
                .retrieve()
                .body(String.class);
        return UUID.fromString(objectMapper.readTree(created).get("job").get("id").asString());
    }

    private Long jobCount(UUID jobId) {
        return jdbc.sql("SELECT COUNT(*) FROM job WHERE id = :id").param("id", jobId).query(Long.class).single();
    }

    private String sessionCookie() {
        var session = client()
                .get()
                .uri("/api/v1/confirmations/session")
                .header("X-Nextora-Interaction", "browser")
                .retrieve()
                .toEntity(String.class);
        return session.getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";")[0];
    }

    private String csrf(String cookie) throws Exception {
        String body = client()
                .get()
                .uri("/api/v1/confirmations/session")
                .header(HttpHeaders.COOKIE, cookie)
                .header("X-Nextora-Interaction", "browser")
                .retrieve()
                .body(String.class);
        return objectMapper.readTree(body).get("csrfToken").asString();
    }

    private String issueRemove(String cookie, String csrf, UUID jobId, UUID actionId) throws Exception {
        String body =
                "{\"purpose\":\"job_remove\",\"resourceId\":\""
                        + jobId
                        + "\",\"actionId\":\""
                        + actionId
                        + "\",\"intent\":{}}";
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
}
