package com.nextora.workspace.cv;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class EvidenceLifecycleTest {

    private static final UUID OWNER = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @org.springframework.test.context.bean.override.mockito.MockitoBean CvCleanupWorker worker;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean CvRepository cvs;
    @Autowired CvDeletionService deletion;

    @Container @ServiceConnection
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    @org.junit.jupiter.api.io.TempDir static Path storage;

    @DynamicPropertySource static void paths(DynamicPropertyRegistry registry) {
        registry.add("nextora.cv.root", () -> storage.resolve("files").toString());
        registry.add("nextora.cv.scratch", () -> storage.resolve("scratch").toString());
    }

    @LocalServerPort int port;
    @Autowired ObjectMapper objectMapper;
    @Autowired JdbcClient jdbc;

    @Test
    void pendingDeletionHidesUnconfirmedFromEverySurfaceButKeepsConfirmed() throws Exception {
        Interaction session = interaction();
        UUID cv = upload();
        UUID otherCv = upload();
        UUID suggested = insertEvidence(cv, "suggested", "Suggested from deleted CV");
        UUID confirmed = insertEvidence(cv, "confirmed", "Confirmed from deleted CV");
        UUID otherSuggested = insertEvidence(otherCv, "suggested", "Other CV suggestion");
        long revision = revision();

        UUID action = UUID.randomUUID();
        assertThat(delete(cv, action, token(session, cv, action), session)).isEqualTo(202);

        var list = json(client().get().uri("/api/v1/evidence").retrieve().toEntity(String.class).getBody());
        var ids = new java.util.ArrayList<UUID>();
        list.forEach(node -> ids.add(UUID.fromString(node.get("id").asString())));
        assertThat(ids).contains(confirmed, otherSuggested).doesNotContain(suggested);

        assertGetMissing(suggested);
        assertGetMissingByPatch(suggested);
        assertGetMissingByReview(suggested);
        assertThat(json(client().get().uri("/api/v1/evidence/{id}", confirmed)
                .retrieve().toEntity(String.class).getBody()).get("status").asString()).isEqualTo("confirmed");
        assertThat(revision()).isEqualTo(revision);
    }

    @Test
    void cleanupRetryRemovesOnlyUnconfirmedEvidenceForThatOwnerAndCv() throws Exception {
        Interaction session = interaction();
        UUID cv = upload();
        UUID otherCv = upload();
        UUID suggested = insertEvidence(cv, "suggested", "Remove with CV");
        UUID confirmed = insertEvidence(cv, "confirmed", "Keep confirmed");
        UUID otherSuggested = insertEvidence(otherCv, "suggested", "Other CV");
        long revision = revision();

        UUID action = UUID.randomUUID();
        assertThat(delete(cv, action, token(session, cv, action), session)).isEqualTo(202);

        var failOnce = new java.util.concurrent.atomic.AtomicBoolean(true);
        org.mockito.Mockito.doAnswer(invocation -> {
            if (failOnce.getAndSet(false)) throw new IllegalStateException("fixture rollback");
            return invocation.callRealMethod();
        }).when(cvs).finishDeletion(OWNER, cv);

        assertThat(deletion.cleanPending(cv)).isFalse();
        assertThat(rowCount(suggested)).isEqualTo(1);
        assertThat(rowCount(confirmed)).isEqualTo(1);
        assertThat(jdbc.sql("SELECT lifecycle FROM cv_version WHERE id=:id").param("id", cv)
                .query(String.class).single()).isEqualTo("deletion_pending");

        assertThat(deletion.cleanPending(cv)).isTrue();
        assertThat(rowCount(suggested)).isZero();
        assertThat(rowCount(confirmed)).isEqualTo(1);
        assertThat(rowCount(otherSuggested)).isEqualTo(1);
        assertThat(jdbc.sql("SELECT lifecycle FROM cv_version WHERE id=:id").param("id", cv)
                .query(String.class).single()).isEqualTo("deleted");
        assertThat(jdbc.sql("SELECT source_closed FROM evidence_item WHERE id=:id").param("id", confirmed)
                .query(Boolean.class).single()).isTrue();
        assertThat(revision()).isEqualTo(revision);
        assertThat(deletion.cleanPending(cv)).isFalse();
    }

    @Test
    void withdrawingClosedSourceEvidenceLeavesNoHiddenRow() throws Exception {
        Interaction session = interaction();
        UUID firstCv = upload();
        UUID first = insertEvidence(firstCv, "confirmed", "Withdraw while pending");
        UUID firstAction = UUID.randomUUID();
        assertThat(delete(firstCv, firstAction, token(session, firstCv, firstAction), session)).isEqualTo(202);
        long before = revision();

        assertThat(reviewWithdraw(first)).isEqualTo(204);
        assertThat(rowCount(first)).isZero();
        assertThat(revision()).isEqualTo(before + 1);

        UUID secondCv = upload();
        UUID second = insertEvidence(secondCv, "confirmed", "Withdraw after cleanup");
        UUID secondAction = UUID.randomUUID();
        assertThat(delete(secondCv, secondAction, token(session, secondCv, secondAction), session)).isEqualTo(202);
        assertThat(deletion.cleanPending(secondCv)).isTrue();
        assertThat(rowCount(second)).isEqualTo(1);

        assertThat(reviewWithdraw(second)).isEqualTo(204);
        assertThat(rowCount(second)).isZero();
        assertThat(revision()).isEqualTo(before + 2);
    }

    private int reviewWithdraw(UUID id) {
        return client().post().uri("/api/v1/evidence/{id}/review", id).contentType(MediaType.APPLICATION_JSON)
                .body("{\"decision\":\"withdraw\"}")
                .exchange((request, response) -> response.getStatusCode().value());
    }

    private long rowCount(UUID id) {
        return jdbc.sql("SELECT COUNT(*) FROM evidence_item WHERE id=:id").param("id", id)
                .query(Long.class).single();
    }

    private void assertGetMissing(UUID id) {
        try {
            client().get().uri("/api/v1/evidence/{id}", id).retrieve().toBodilessEntity();
            throw new AssertionError("expected hidden item");
        } catch (org.springframework.web.client.HttpClientErrorException e) {
            assertThat(e.getStatusCode().value()).isEqualTo(404);
        }
    }

    private void assertGetMissingByPatch(UUID id) {
        try {
            client().patch().uri("/api/v1/evidence/{id}", id).contentType(MediaType.APPLICATION_JSON)
                    .body("{\"title\":\"Cannot edit\"}").retrieve().toBodilessEntity();
            throw new AssertionError("expected hidden item");
        } catch (org.springframework.web.client.HttpClientErrorException e) {
            assertThat(e.getStatusCode().value()).isEqualTo(404);
        }
    }

    private void assertGetMissingByReview(UUID id) {
        try {
            client().post().uri("/api/v1/evidence/{id}/review", id).contentType(MediaType.APPLICATION_JSON)
                    .body("{\"decision\":\"confirm\"}").retrieve().toBodilessEntity();
            throw new AssertionError("expected hidden item");
        } catch (org.springframework.web.client.HttpClientErrorException e) {
            assertThat(e.getStatusCode().value()).isEqualTo(404);
        }
    }

    private UUID insertEvidence(UUID cv, String status, String title) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO evidence_item (user_id, id, kind, title, description, source, cv_version_id, status)
                VALUES (:owner, :id, 'skill', :title, 'Description', 'cv_import', :cv, :status)
                """).param("owner", OWNER).param("id", id).param("title", title)
                .param("cv", cv).param("status", status).update();
        return id;
    }

    private long revision() {
        return jdbc.sql("SELECT confirmed_evidence_revision FROM workspace_state WHERE user_id=:u")
                .param("u", OWNER).query(Long.class).single();
    }

    private UUID upload() throws Exception {
        byte[] pdf;
        try (var in = getClass().getResourceAsStream("/cv/synthetic.pdf")) {
            pdf = in.readAllBytes();
        }
        var form = new LinkedMultiValueMap<String, Object>();
        form.add("file", new ByteArrayResource(pdf) {
            @Override public String getFilename() { return "cv.pdf"; }
        });
        String body = client().post().uri("/api/v1/cv-versions")
                .contentType(MediaType.MULTIPART_FORM_DATA).body(form)
                .retrieve().toEntity(String.class).getBody();
        return UUID.fromString(json(body).get("id").asString());
    }

    record Interaction(String cookie, String csrf) {}

    private Interaction interaction() throws Exception {
        var response = client().get().uri("/api/v1/confirmations/session")
                .header("X-Nextora-Interaction", "browser").retrieve().toEntity(String.class);
        String cookie = response.getHeaders().getFirst("Set-Cookie").split(";", 2)[0];
        return new Interaction(cookie, json(response.getBody()).get("csrfToken").asString());
    }

    private String token(Interaction session, UUID cv, UUID action) throws Exception {
        String body = client().post().uri("/api/v1/confirmations")
                .header("Cookie", session.cookie()).header("X-CSRF-Token", session.csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"purpose\":\"cv_delete\",\"resourceId\":\"" + cv + "\",\"actionId\":\"" + action
                        + "\",\"intent\":{}}")
                .retrieve().toEntity(String.class).getBody();
        return json(body).get("confirmationToken").asString();
    }

    private int delete(UUID cv, UUID action, String token, Interaction session) {
        return client().delete().uri("/api/v1/cv-versions/{id}", cv)
                .header("Cookie", session.cookie())
                .header("X-Action-Id", action.toString())
                .header("X-Confirmation-Token", token)
                .exchange((request, response) -> response.getStatusCode().value());
    }

    private JsonNode json(String body) throws Exception {
        return objectMapper.readTree(body);
    }

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }
}
