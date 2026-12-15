package com.nextora.workspace;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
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

import java.io.IOException;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@org.springframework.context.annotation.Import(CvApiTest.PendingFixture.class)
class CvApiTest {
    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    static class PendingFixture {
        // Pending-specific HTTP cases must not race the real worker's finalization.
        @org.springframework.context.annotation.Bean
        @org.springframework.context.annotation.Primary
        com.nextora.workspace.evidence.CvDerivedEvidenceCleanup holdPending() {
            return (owner, id) -> { throw new IllegalStateException("fixture holds pending"); };
        }
    }

    @Container @ServiceConnection
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");
    @TempDir static Path root;
    @DynamicPropertySource static void paths(DynamicPropertyRegistry registry) {
        registry.add("nextora.cv.root", () -> root.resolve("files").toString());
        registry.add("nextora.cv.scratch", () -> root.resolve("scratch").toString());
    }
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient jdbc;

    @Test
    void storesAnImmutableActiveVersionAndKeepsFailedExtraction() throws Exception {
        byte[] pdf = fixture("pdf");
        var first = sendUpload("香港.pdf", pdf, "Graduate CV", null);
        assertThat(first.status()).isEqualTo(201);
        var cv = body(first);
        assertThat(cv.get("fileName").asString()).isEqualTo("香港.pdf");
        assertThat(cv.get("lifecycle").asString()).isEqualTo("active");
        assertThat(cv.get("extractionState").asString()).isEqualTo("ready");
        assertThat(cv.get("contentType").asString()).isEqualTo("application/pdf");
        assertThat(cv.get("label").asString()).isEqualTo("Graduate CV");
        assertThat(cv.has("extractedText") || cv.has("storageKey") || cv.has("userId")).isFalse();
        var id = java.util.UUID.fromString(cv.get("id").asString());
        var row = jdbc.sql("SELECT user_id, storage_epoch, file_key, extracted_text FROM cv_version WHERE id = :id")
                .param("id", id).query().singleRow();
        assertThat(row.get("extracted_text").toString()).contains("香港繁體中文");
        Path stored = root.resolve("files").resolve(row.get("user_id").toString())
                .resolve(row.get("storage_epoch").toString()).resolve(row.get("file_key") + ".cv");
        assertThat(java.nio.file.Files.readAllBytes(stored)).isEqualTo(pdf);
        var duplicate = sendUpload("copy.pdf", pdf, null, null);
        assertThat(duplicate.status()).isEqualTo(201);
        assertThat(body(duplicate).get("id")).isNotEqualTo(cv.get("id"));
        var corrupt = sendUpload("damaged.pdf", "%PDF-1.4\n".getBytes(), null, null);
        assertThat(corrupt.status()).isEqualTo(201);
        assertThat(body(corrupt).get("extractionState").asString()).isEqualTo("failed");
    }

    @Test
    void parentMustBeAnAvailableVersionOwnedByTheCandidate() throws Exception {
        byte[] pdf = fixture("pdf");
        var parent = uploadedId(pdf);
        var child = sendUpload("child.pdf", pdf, null, parent.toString());
        assertThat(child.status()).isEqualTo(201);
        assertThat(body(child).get("parentVersionId").asString()).isEqualTo(parent.toString());
        var foreign = foreignCopy(parent);
        long before = storedFileCount();
        var missingResponse = sendUpload("missing.pdf", pdf, null, java.util.UUID.randomUUID().toString());
        var foreignResponse = sendUpload("foreign.pdf", pdf, null, foreign.toString());
        assertProblem(missingResponse, 404, "NOT_FOUND");
        assertProblem(foreignResponse, 404, "NOT_FOUND");
        assertThat(foreignResponse.body()).isEqualTo(missingResponse.body());
        assertThat(storedFileCount()).isEqualTo(before);
    }

    @Test
    void rollsBackFilePlacementWhenTheInsertFails() throws Exception {
        long before = storedFileCount();
        jdbc.sql("ALTER TABLE cv_version ADD CONSTRAINT cv_test_failure CHECK (label <> 'reject insert')").update();
        try {
            assertProblem(sendUpload("fault.pdf", fixture("pdf"), "reject insert", null), 503, "CV_STORAGE_UNAVAILABLE");
            assertThat(storedFileCount()).isEqualTo(before);
            assertThat(jdbc.sql("SELECT COUNT(*) FROM cv_version WHERE label = 'reject insert'")
                    .query(Long.class).single()).isZero();
        } finally {
            jdbc.sql("ALTER TABLE cv_version DROP CONSTRAINT cv_test_failure").update();
        }
    }

    @Test
    void readsOnlyOwnedMetadataInNewestFirstOrder() throws Exception {
        String base = "/api/v1/cv-versions";
        var first = uploadedId(fixture("doc"), "doc");
        var newest = uploadedId(fixture("docx"), "docx");
        var foreign = foreignCopy(newest);
        var listing = send(client().get().uri(base));
        assertThat(listing.status()).isEqualTo(200);
        var ids = body(listing).values().stream().map(node -> node.get("id").asString()).toList();
        assertThat(ids).containsSubsequence(newest.toString(), first.toString()).doesNotContain(foreign.toString());
        var detail = send(client().get().uri(base + "/{id}", newest));
        assertThat(detail.status()).isEqualTo(200);
        assertThat(body(detail).get("contentType").asString()).contains("wordprocessingml");
        assertThat(body(detail).propertyNames()).containsExactlyInAnyOrder("id", "lifecycle", "fileName", "contentType",
                "label", "parentVersionId", "extractionState", "isDefault", "createdAt", "updatedAt");
        assertProblem(send(client().get().uri(base + "/{id}", foreign)), 404, "NOT_FOUND");
        assertProblem(send(client().get().uri(base + "/{id}", java.util.UUID.randomUUID())), 404, "NOT_FOUND");
    }

    @Test
    void downloadsOriginalBytesWithSafeAttachmentHeaders() throws Exception {
        byte[] doc = fixture("doc");
        var uploaded = sendUpload("香港.doc", doc, null, null);
        assertThat(uploaded.status()).isEqualTo(201);
        var id = java.util.UUID.fromString(body(uploaded).get("id").asString());
        String url = "/api/v1/cv-versions/{id}/content";
        var binary = send(client().get().uri(url, id));
        assertThat(binary.status()).isEqualTo(200);
        assertThat(binary.body()).isEqualTo(doc);
        assertThat(binary.headers().getContentType()).isEqualTo(MediaType.parseMediaType("application/msword"));
        assertThat(binary.headers().getContentDisposition().getType()).isEqualTo("attachment");
        assertThat(binary.headers().getContentDisposition().getFilename()).isEqualTo("香港.doc");
        assertThat(binary.headers().getCacheControl()).contains("no-store");
        assertThat(binary.headers().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertProblem(send(client().get().uri(url, foreignCopy(id))), 404, "NOT_FOUND");
        var key = jdbc.sql("SELECT user_id,storage_epoch,file_key FROM cv_version WHERE id=:id")
                .param("id", id).query().singleRow();
        java.nio.file.Files.delete(root.resolve("files").resolve(key.get("user_id").toString())
                .resolve(key.get("storage_epoch").toString()).resolve(key.get("file_key") + ".cv"));
        for (int i = 0; i < 5; i++) assertProblem(send(client().get().uri(url, id)), 503, "CV_STORAGE_UNAVAILABLE");
    }

    @Test
    void patchesOnlyLabelAndArchiveStateWithoutChangingOriginal() throws Exception {
        byte[] pdf = fixture("pdf");
        var id = uploadedId(pdf);
        var labeled = patch(id, "{\"label\":\"香港 CV\"}");
        assertThat(labeled.status()).isEqualTo(200);
        assertThat(body(labeled).get("label").asString()).isEqualTo("香港 CV");
        var archived = patch(id, "{\"archived\":true}");
        assertThat(archived.status()).isEqualTo(200);
        assertThat(body(archived).get("lifecycle").asString()).isEqualTo("archived");
        assertThat(body(archived).get("label").asString()).isEqualTo("香港 CV");
        var download = send(client().get().uri("/api/v1/cv-versions/{id}/content", id));
        assertThat(download.body()).isEqualTo(pdf);
        assertProblem(patch(id, "{\"fileName\":\"other.pdf\"}"), 400, "VALIDATION_FAILED");
        assertProblem(patch(foreignCopy(id), "{\"label\":\"foreign\"}"), 404, "NOT_FOUND");
        var restored = patch(id, "{\"archived\":false,\"label\":null}");
        assertThat(restored.status()).isEqualTo(200);
        assertThat(body(restored).get("label").isNull()).isTrue();
        assertThat(body(restored).get("lifecycle").asString()).isEqualTo("active");
    }

    @Test
    void blankLabelIsStoredAsNoLabel() throws Exception {
        var response = sendUpload("blank-label.pdf", fixture("pdf"), "   ", null);
        assertThat(response.status()).isEqualTo(201);
        var id = java.util.UUID.fromString(body(response).get("id").asString());
        assertThat(body(response).get("label").isNull()).isTrue();

        var emptied = patch(id, "{\"label\":\"\"}");
        assertThat(emptied.status()).isEqualTo(200);
        assertThat(body(emptied).get("label").isNull()).isTrue();

        var spaced = patch(id, "{\"label\":\"  \\t \"}");
        assertThat(spaced.status()).isEqualTo(200);
        assertThat(body(spaced).get("label").isNull()).isTrue();
    }

    @Test
    void keepsOneActiveDefaultAndClearsItOnArchive() throws Exception {
        var first = uploadedId(fixture("pdf"));
        var second = uploadedId(fixture("pdf"));
        assertThat(setDefault(first).status()).isEqualTo(204);
        assertThat(cv(first).get("isDefault").asBoolean()).isTrue();
        try (var threads = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var ready = new java.util.concurrent.CountDownLatch(1);
            var a = threads.submit(() -> { ready.await(); return setDefault(first); });
            var b = threads.submit(() -> { ready.await(); return setDefault(second); });
            ready.countDown();
            assertThat(a.get().status()).isEqualTo(204);
            assertThat(b.get().status()).isEqualTo(204);
        }
        assertThat(cv(first).get("isDefault").asBoolean()).isNotEqualTo(cv(second).get("isDefault").asBoolean());
        assertThat(setDefault(second).status()).isEqualTo(204);
        assertThat(body(patch(second, "{\"archived\":true}")).get("isDefault").asBoolean()).isFalse();
        assertProblem(setDefault(second), 409, "CV_UNAVAILABLE");
        assertProblem(setDefault(foreignCopy(first)), 404, "NOT_FOUND");
        assertThat(setDefault(first).status()).isEqualTo(204);
        assertThat(setDefault(null).status()).isEqualTo(204);
        assertThat(cv(first).get("isDefault").asBoolean()).isFalse();
        assertThat(body(patch(second, "{\"archived\":false}")).get("isDefault").asBoolean()).isFalse();
    }

    @Test
    void applicationCreateRecordsOnlyAnExplicitOwnedPin() throws Exception {
        var job = createJob();
        var active = uploadedId(fixture("pdf"));
        var archived = uploadedId(fixture("pdf"));
        assertThat(patch(archived, "{\"archived\":true}").status()).isEqualTo(200);
        assertThat(setDefault(active).status()).isEqualTo(204);
        var unknown = createApplication(job, null);
        assertThat(unknown.status()).isEqualTo(201);
        assertThat(body(unknown).get("submittedCvVersionId").isNull()).isTrue();
        for (var cvId : java.util.List.of(active, archived)) {
            var attempt = createApplication(job, cvId);
            assertThat(attempt.status()).isEqualTo(201);
            assertThat(body(attempt).get("submittedCvVersionId").asString()).isEqualTo(cvId.toString());
        }
        var foreign = foreignCopy(active);
        var hidden = createApplication(job, foreign);
        assertProblem(hidden, 404, "NOT_FOUND");
        assertThat(hidden.body()).isEqualTo(createApplication(job, java.util.UUID.randomUUID()).body());
        assertThat(jdbc.sql("SELECT COUNT(*) FROM application WHERE job_id=:id").param("id", job)
                .query(Long.class).single()).isEqualTo(3);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM application_status_event WHERE application_id IN (SELECT id FROM application WHERE job_id=:id)")
                .param("id", job).query(Long.class).single()).isZero();
        assertThat(setDefault(null).status()).isEqualTo(204);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM application WHERE job_id=:job AND submitted_cv_version_id=:cv")
                .param("job", job).param("cv", active).query(Long.class).single()).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.sql("UPDATE application SET submitted_cv_version_id=:cv WHERE job_id=:job")
                .param("cv", foreign).param("job", job).update()).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void applicationPatchPreservesCorrectsAndClearsThePinWithoutEditingHistory() throws Exception {
        var first = uploadedId(fixture("pdf"));
        var second = uploadedId(fixture("pdf"));
        var app = body(createApplication(createJob(), first)).get("id").asString();
        var notesOnly = patchApplication(app, "{\"notes\":\"keep this\"}");
        assertThat(body(notesOnly).get("submittedCvVersionId").asString()).isEqualTo(first.toString());
        assertProblem(patchApplication(app, "{\"submittedCvVersionId\":\"bogus\"}"), 400, "VALIDATION_FAILED");
        assertProblem(patchApplication(app, "{\"notes\":\"do not write\",\"submittedCvVersionId\":\""
                + foreignCopy(second) + "\"}"), 404, "NOT_FOUND");
        var corrected = patchApplication(app, "{\"submittedCvVersionId\":\"" + second + "\"}");
        assertThat(corrected.status()).isEqualTo(200);
        assertThat(body(corrected).get("submittedCvVersionId").asString()).isEqualTo(second.toString());
        assertThat(body(corrected).get("notes").asString()).isEqualTo("keep this");
        var cleared = patchApplication(app, "{\"submittedCvVersionId\":null}");
        assertThat(body(cleared).get("submittedCvVersionId").isNull()).isTrue();
        assertThat(body(cleared).get("statusRevision").asLong()).isZero();
        assertThat(body(send(client().get().uri("/api/v1/applications/{id}/events", app)))).isEmpty();
    }

    Response patchApplication(String id, String patch) {
        return send(client().patch().uri("/api/v1/applications/{id}", id).contentType(MediaType.APPLICATION_JSON).body(patch));
    }

    java.util.UUID createJob() {
        var response = send(client().post().uri("/api/v1/jobs").contentType(MediaType.APPLICATION_JSON)
                .body("{\"rawText\":\"Synthetic graduate role\"}"));
        assertThat(response.status()).isEqualTo(201);
        return java.util.UUID.fromString(body(response).get("job").get("id").asString());
    }

    Response createApplication(java.util.UUID job, java.util.UUID pin) {
        String field = pin == null ? "" : ",\"submittedCvVersionId\":\"" + pin + "\"";
        return send(client().post().uri("/api/v1/applications").contentType(MediaType.APPLICATION_JSON)
                .body("{\"jobId\":\"" + job + "\"" + field + "}"));
    }

    @Test
    void issuesCvDeletionApprovalThroughTheBrowserSessionOnly() {
        var cv = java.util.UUID.randomUUID();
        var action = java.util.UUID.randomUUID();
        var session = interaction();
        assertProblem(issue(null, "cv_delete", cv, action, "{}"), 403, "INTERACTION_REQUIRED");
        assertProblem(issue(session, "cv_delete", cv, action, "{\"toStatus\":\"applied\"}"), 400, "VALIDATION_FAILED");
        var grant = issue(session, "cv_delete", cv, action, "{}");
        assertThat(grant.status()).isEqualTo(200);
        String token = body(grant).get("confirmationToken").asString();
        String other = body(issue(session, "job_remove", cv, action, "{}")).get("confirmationToken").asString();
        assertThat(token).isNotBlank().isNotEqualTo(other);
        String sid = session.cookie().substring("JSESSIONID=".length());
        var owner = java.util.UUID.fromString("00000000-0000-4000-8000-000000000001");
        assertThat(confirmations.verify(token, sid, owner, "job_remove", cv, action,
                com.nextora.workspace.common.approval.IntentFingerprint.jobRemove(cv, action))).isFalse();
        assertThat(confirmations.verify(token, sid, owner, "cv_delete", cv, action,
                com.nextora.workspace.common.approval.IntentFingerprint.cvDelete(cv, action))).isTrue();
    }

    @Test
    void acceptsOnlyAnExactDeletionGrantAndCommitsARedactedPendingMarker() throws Exception {
        var cv = uploadedId(fixture("pdf"));
        var action = java.util.UUID.randomUUID();
        var session = interaction();
        var other = interaction();
        var wrongCv = java.util.UUID.randomUUID();
        var grant = token(session, "cv_delete", cv, action);
        assertThat(setDefault(cv).status()).isEqualTo(204);
        assertProblem(delete(cv, action, null, session), 409, "CONFIRMATION_REQUIRED");
        assertProblem(delete(cv, action, grant, other), 409, "CONFIRMATION_REQUIRED");
        assertProblem(delete(cv, java.util.UUID.randomUUID(), grant, session), 409, "CONFIRMATION_REQUIRED");
        assertProblem(delete(cv, action, token(session, "cv_delete", wrongCv, action), session), 409, "CONFIRMATION_REQUIRED");
        assertProblem(delete(cv, action, token(session, "job_remove", cv, action), session), 409, "CONFIRMATION_REQUIRED");
        assertProblem(delete(foreignCopy(cv), action, grant, session), 404, "NOT_FOUND");
        assertProblem(delete(wrongCv, action, grant, session), 404, "NOT_FOUND");
        assertThat(cv(cv).get("isDefault").asBoolean()).isTrue();
        var response = delete(cv, action, grant, session);
        assertThat(response.status()).isEqualTo(202);
        assertThat(body(response).propertyNames()).containsExactlyInAnyOrder("id", "lifecycle");
        assertThat(body(response).get("lifecycle").asString()).isEqualTo("deletion_pending");
        assertThat(cv(cv).propertyNames()).containsExactlyInAnyOrder("id", "lifecycle");
        assertThat(jdbc.sql("SELECT lifecycle, is_default FROM cv_version WHERE id=:id").param("id", cv).query().singleRow())
                .containsEntry("lifecycle", "deletion_pending").containsEntry("is_default", false);
        assertProblem(delete(cv, action, grant, session), 409, "CV_UNAVAILABLE");
    }

    @Test
    void pendingClosesContentAndNewPinsButRetainsAnExistingPin() throws Exception {
        byte[] pdf = fixture("pdf");
        var cv = uploadedId(pdf);
        var job = createJob();
        var app = body(createApplication(job, cv)).get("id").asString();
        var session = interaction();
        var action = java.util.UUID.randomUUID();
        assertThat(delete(cv, action, token(session, "cv_delete", cv, action), session).status()).isEqualTo(202);
        assertProblem(send(client().get().uri("/api/v1/cv-versions/{id}/content", cv)), 409, "CV_UNAVAILABLE");
        assertProblem(patch(cv, "{\"label\":\"cannot change\"}"), 409, "CV_UNAVAILABLE");
        assertProblem(setDefault(cv), 409, "CV_UNAVAILABLE");
        assertProblem(sendUpload("child.pdf", pdf, null, cv.toString()), 409, "CV_UNAVAILABLE");
        assertProblem(createApplication(job, cv), 409, "CV_UNAVAILABLE");
        assertThat(body(patchApplication(app, "{\"notes\":\"edited\"}"))
                .get("submittedCvVersionId").asString()).isEqualTo(cv.toString());
    }

    @Autowired com.nextora.workspace.cv.CvService cvService;

    @Test
    void suggestionAdmissionRequiresReadyTextAndReleasesTheOwnerGate() throws Exception {
        var ready = uploadedId(fixture("pdf"));
        var other = uploadedId(fixture("pdf"));
        for (String state : java.util.List.of("no_text", "low_text", "failed")) {
            jdbc.sql("UPDATE cv_version SET extraction_state=:state,extracted_text=:text WHERE id=:id")
                    .param("state", state).param("text", switch (state) { case "failed" -> null; case "low_text" -> "short"; default -> ""; })
                    .param("id", other).update();
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> cvService.withSuggestionAdmission(other, s -> {
                throw new AssertionError("Callback invoked for ineligible text");
            })).isInstanceOf(com.nextora.workspace.common.api.ConflictException.class);
        }
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        try (var threads = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var dispatch = threads.submit(() -> cvService.withSuggestionAdmission(ready, source -> {
                assertThat(source.text()).contains("香港繁體中文");
                entered.countDown();
                try { assertThat(release.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue(); }
                catch (InterruptedException e) { throw new AssertionError(e); }
                return source;
            }));
            try {
                assertThat(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                var session = interaction();
                var action = java.util.UUID.randomUUID();
                var token = token(session, "cv_delete", ready, action);
                assertThat(threads.submit(() -> delete(ready, action, token, session)).get(5, java.util.concurrent.TimeUnit.SECONDS)
                        .status()).isEqualTo(202);
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> cvService.withSuggestionAdmission(ready, source -> source))
                        .isInstanceOf(com.nextora.workspace.common.api.ConflictException.class);
            } finally { release.countDown(); }
            assertThat(dispatch.get(5, java.util.concurrent.TimeUnit.SECONDS).cvVersionId()).isEqualTo(ready);
        }
    }

    @Test
    void suggestionWritesAreAtomicAndLateOrWrongOwnerRepliesAreDiscarded() throws Exception {
        var id = uploadedId(fixture("pdf"));
        var old = cvService.withSuggestionAdmission(id, snapshot -> snapshot);
        Runnable write = () -> jdbc.sql("UPDATE cv_version SET label='publication probe' WHERE id=:id").param("id", id).update();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> cvService.publishIfAvailable(old, () -> {
            write.run();
            throw new IllegalStateException("fixture rollback");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(cv(id).get("label").isNull()).isTrue();
        var foreign = new com.nextora.workspace.cv.CvService.SuggestionSource(java.util.UUID.randomUUID(), old.epoch(), id, old.text());
        assertThat(cvService.publishIfAvailable(foreign, write)).isFalse();
        jdbc.sql("UPDATE workspace_state SET epoch = epoch + 1 WHERE user_id=:owner").param("owner", old.owner()).update();
        assertThat(cvService.publishIfAvailable(old, write)).isFalse();
        assertThat(cv(id).get("label").isNull()).isTrue();
        var latest = cvService.withSuggestionAdmission(id, snapshot -> snapshot);
        assertThat(cvService.publishIfAvailable(latest, write)).isTrue();
        assertThat(cv(id).get("label").asString()).isEqualTo("publication probe");
        var session = interaction();
        var action = java.util.UUID.randomUUID();
        assertThat(delete(id, action, token(session, "cv_delete", id, action), session).status()).isEqualTo(202);
        assertThat(cvService.publishIfAvailable(latest, () -> { throw new AssertionError("late write"); })).isFalse();
    }

    Response delete(java.util.UUID id, java.util.UUID action, String token, Interaction session) {
        return delete(client(), id, action, token, session);
    }

    static Response delete(RestClient client, java.util.UUID id, java.util.UUID action, String token, Interaction session) {
        var req = client.delete().uri("/api/v1/cv-versions/{id}", id).header("X-Action-Id", action.toString());
        if (token != null) req.header("X-Confirmation-Token", token);
        if (session != null) req.header("Cookie", session.cookie());
        return send(req);
    }

    String token(Interaction session, String purpose, java.util.UUID cv, java.util.UUID action) {
        var grant = issue(session, purpose, cv, action, "{}");
        assertThat(grant.status()).isEqualTo(200);
        return body(grant).get("confirmationToken").asString();
    }

    @Autowired com.nextora.workspace.common.approval.ConfirmationVerifier confirmations;
    record Interaction(String cookie, String csrf) {}

    Interaction interaction() {
        var response = send(client().get().uri("/api/v1/confirmations/session").header("X-Nextora-Interaction", "browser"));
        assertThat(response.status()).isEqualTo(200);
        return new Interaction(response.headers().getFirst("Set-Cookie").split(";", 2)[0], body(response).get("csrfToken").asString());
    }

    Response issue(Interaction session, String purpose, java.util.UUID cv, java.util.UUID action, String intent) {
        var request = client().post().uri("/api/v1/confirmations").contentType(MediaType.APPLICATION_JSON);
        if (session != null) request.header("Cookie", session.cookie()).header("X-CSRF-Token", session.csrf());
        return send(request.body("{\"purpose\":\"" + purpose + "\",\"resourceId\":\"" + cv + "\",\"actionId\":\""
                + action + "\",\"intent\":" + intent + "}"));
    }

    Response setDefault(java.util.UUID id) {
        String value = id == null ? "null" : "\"" + id + "\"";
        return send(client().put().uri("/api/v1/cv-versions/default").contentType(MediaType.APPLICATION_JSON)
                .body("{\"cvVersionId\":" + value + "}"));
    }

    JsonNode cv(java.util.UUID id) { return body(send(client().get().uri("/api/v1/cv-versions/{id}", id))); }

    Response patch(java.util.UUID id, String json) {
        return send(client().patch().uri("/api/v1/cv-versions/{id}", id).contentType(MediaType.APPLICATION_JSON).body(json));
    }

    java.util.UUID uploadedId(byte[] pdf) {
        return uploadedId(pdf, "pdf");
    }

    java.util.UUID uploadedId(byte[] bytes, String suffix) {
        var response = sendUpload("test." + suffix, bytes, null, null);
        assertThat(response.status()).isEqualTo(201);
        return java.util.UUID.fromString(body(response).get("id").asString());
    }

    java.util.UUID foreignCopy(java.util.UUID source) {
        var foreignOwner = java.util.UUID.randomUUID();
        var foreign = java.util.UUID.randomUUID();
        jdbc.sql("INSERT INTO candidate (id) VALUES (:id)").param("id", foreignOwner).update();
        jdbc.sql("""
                INSERT INTO cv_version(user_id,id,file_name,content_type,file_key,storage_epoch,extraction_state,extracted_text)
                SELECT :owner,:id,file_name,content_type,file_key,storage_epoch,extraction_state,extracted_text
                FROM cv_version WHERE id=:source
                """).param("owner", foreignOwner).param("id", foreign).param("source", source).update();
        return foreign;
    }

    @Test
    void rejectsInvalidTooLargeAndDisguisedMultipartWithoutStoringBytes() throws Exception {
        long before = storedFileCount();
        assertProblem(sendUpload("empty.pdf", new byte[0], null, null), 400, "VALIDATION_FAILED");
        assertProblem(sendUpload("../unsafe.pdf", new byte[]{1}, null, null), 400, "VALIDATION_FAILED");
        assertProblem(sendUpload("large.pdf", new byte[10 * 1024 * 1024 + 1], null, null), 413, "CV_TOO_LARGE");
        assertProblem(sendUpload("disguised.pdf", new byte[]{1}, null, null), 415, "CV_UNSUPPORTED_FORMAT");
        assertProblem(sendUpload("text.txt", new byte[]{1}, null, null), 415, "CV_UNSUPPORTED_FORMAT");
        assertThat(storedFileCount()).isEqualTo(before);
    }

    @Test
    void realCvResponsesMatchThePublishedOpenApiContract() throws Exception {
        var response = send(client().get().uri("/api/v1/openapi.yaml"));
        assertThat(response.status()).isEqualTo(200);
        var contract = json.valueToTree(new org.yaml.snakeyaml.Yaml().load(response.body().length == 0 ? "" :
                new String(response.body(), java.nio.charset.StandardCharsets.UTF_8)));
        var paths = contract.get("paths");
        var versions = paths.get("/cv-versions");
        var post = versions.get("post");
        var form = post.get("requestBody").get("content").get("multipart/form-data").get("schema");
        assertThat(form.get("required").get(0).asString()).isEqualTo("file");
        assertThat(form.get("properties").get("file").get("format").asString()).isEqualTo("binary");

        byte[] pdf = fixture("pdf");
        var created = sendUpload("contract.pdf", pdf, null, null);
        assertThat(created.status()).isEqualTo(201);
        assertJsonResponse(contract, post, created);
        var id = java.util.UUID.fromString(body(created).get("id").asString());
        var download = send(client().get().uri("/api/v1/cv-versions/{id}/content", id));
        var binaryContract = paths.get("/cv-versions/{id}/content").get("get").get("responses").get("200");
        assertThat(binaryContract.get("content").get(download.headers().getContentType().toString())
                .get("schema").get("format").asString()).isEqualTo("binary");
        assertThat(download.body()).isEqualTo(pdf);
        for (String header : binaryContract.get("headers").propertyNames()) assertThat(download.headers().getFirst(header)).isNotBlank();

        var resource = paths.get("/cv-versions/{id}");
        assertJsonResponse(contract, resource.get("get"), send(client().get().uri("/api/v1/cv-versions/{id}", id)));
        assertJsonResponse(contract, resource.get("patch"), patch(id, "{\"label\":\"Reviewed\"}"));
        var action = java.util.UUID.randomUUID();
        var session = interaction();
        var rejected = delete(id, action, null, session);
        assertThat(rejected.status()).isEqualTo(409);
        assertJsonResponse(contract, resource.get("delete"), rejected);
        var accepted = delete(id, action, token(session, "cv_delete", id, action), session);
        assertThat(accepted.status()).isEqualTo(202);
        assertJsonResponse(contract, resource.get("delete"), accepted);
        assertJsonResponse(contract, versions.get("get"), send(client().get().uri("/api/v1/cv-versions")));
    }

    private void assertJsonResponse(JsonNode contract, JsonNode operation, Response response) {
        var responses = operation.get("responses");
        var expected = responses.get(Integer.toString(response.status()));
        if (expected == null) expected = responses.get("default");
        var media = response.headers().getContentType();
        assertThat(media).isNotNull();
        var content = resolve(contract, expected).get("content").get(media.getType() + "/" + media.getSubtype());
        assertThat(content).isNotNull();
        assertShape(contract, content.get("schema"), body(response));
    }

    private static JsonNode resolve(JsonNode contract, JsonNode schema) {
        var ref = schema.get("$ref");
        return ref == null ? schema : contract.at(ref.asString().substring(1));
    }

    private static void assertShape(JsonNode contract, JsonNode schema, JsonNode value) {
        schema = resolve(contract, schema);
        var variants = schema.get("oneOf");
        if (variants != null) {
            var state = value.get("lifecycle");
            var matches = variants.values().stream().map(node -> resolve(contract, node)).filter(node ->
                    node.get("properties").get("lifecycle").get("enum").values().contains(state)).toList();
            assertThat(matches).hasSize(1);
            assertShape(contract, matches.getFirst(), value);
            return;
        }
        if (value.isNull()) {
            assertThat(schema.path("nullable").asBoolean(false)).isTrue();
            return;
        }
        switch (schema.get("type").asString()) {
            case "object" -> {
                assertThat(value.isObject()).isTrue();
                var fields = schema.get("properties");
                for (var required : schema.path("required").values()) assertThat(value.has(required.asString())).isTrue();
                for (String field : value.propertyNames()) {
                    if (fields.has(field)) assertShape(contract, fields.get(field), value.get(field));
                    else assertThat(schema.path("additionalProperties").asBoolean(true)).isTrue();
                }
            }
            case "array" -> {
                assertThat(value.isArray()).isTrue();
                for (var item : value.values()) assertShape(contract, schema.get("items"), item);
            }
            case "boolean" -> assertThat(value.isBoolean()).isTrue();
            case "integer" -> assertThat(value.isIntegralNumber()).isTrue();
            case "string" -> {
                assertThat(value.isString()).isTrue();
                if (schema.has("enum")) assertThat(schema.get("enum").values()).contains(value);
                if ("uuid".equals(schema.path("format").asString())) java.util.UUID.fromString(value.asString());
                if ("date-time".equals(schema.path("format").asString())) java.time.Instant.parse(value.asString());
            }
            default -> throw new AssertionError("Unexpected contract type: " + schema);
        }
    }

    long storedFileCount() throws IOException {
        try (var files = java.nio.file.Files.walk(root)) {
            return files.filter(java.nio.file.Files::isRegularFile).count();
        }
    }

    record Response(int status, org.springframework.http.HttpHeaders headers, byte[] body) {}

    RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    Response sendUpload(String name, byte[] bytes, String label, String parent) {
        var form = new LinkedMultiValueMap<String, Object>();
        form.add("file", new ByteArrayResource(bytes) {
            @Override public String getFilename() { return name; }
        });
        if (label != null) form.add("label", label);
        if (parent != null) form.add("parentVersionId", parent);
        return send(client().post().uri("/api/v1/cv-versions").contentType(MediaType.MULTIPART_FORM_DATA).body(form));
    }

    static Response send(RestClient.RequestHeadersSpec<?> request) {
        return request.exchange((req, res) -> new Response(res.getStatusCode().value(),
                res.getHeaders(), res.getBody().readAllBytes()));
    }

    JsonNode body(Response response) { return json.readTree(response.body()); }

    void assertProblem(Response response, int status, String code) {
        assertThat(response.status()).as(new String(response.body(), java.nio.charset.StandardCharsets.UTF_8)).isEqualTo(status);
        assertThat(response.headers().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(body(response).get("code").asString()).isEqualTo(code);
    }

    byte[] fixture(String suffix) throws IOException {
        try (var in = getClass().getResourceAsStream("/cv/synthetic." + suffix)) {
            return in.readAllBytes();
        }
    }
}
