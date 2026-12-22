package com.nextora.workspace.cv;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.evidence.CvDerivedEvidenceCleanup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@TestPropertySource(properties = "nextora.workspace.purge-scheduler=false")
@Testcontainers
@Import(CvCleanupTest.ProbeConfig.class)
class CvCleanupTest {
    @Container @ServiceConnection static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");
    @TempDir static Path root;
    @DynamicPropertySource static void paths(DynamicPropertyRegistry registry) {
        registry.add("nextora.cv.root", () -> root.resolve("files").toString());
        registry.add("nextora.cv.scratch", () -> root.resolve("scratch").toString());
    }

    @Autowired JdbcClient jdbc;
    @Autowired CurrentUser currentUser;
    @Autowired OwnerWorkGate gate;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean CvRepository cvs;
    @Autowired CvDeletionService deletion;
    @Autowired AtomicBoolean failHook;
    @org.springframework.test.context.bean.override.mockito.MockitoBean CvCleanupWorker worker;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean CvFileStore files;
    @Autowired CvService service;
    @Autowired com.nextora.workspace.common.approval.ConfirmationStore grants;

    @Test
    void pendingClosesNewReadsBeforeAnAlreadyAdmittedReadDrains() throws Exception {
        UUID owner = currentUser.userId();
        UUID id = UUID.randomUUID();
        UUID key = files.newKey();
        long epoch = gate.currentEpoch();
        byte[] bytes = {1, 2, 3};
        try (var staged = files.stage(owner, epoch, key, new java.io.ByteArrayInputStream(bytes))) { staged.place(); }
        cvs.insert(owner, epoch, id, key, "read.pdf", null, null,
                new CvTextExtractor.Extraction(CvTextExtractor.Format.PDF, "test text"));
        jdbc.sql("CREATE TABLE IF NOT EXISTS evidence_cleanup_probe(cv_id uuid, confirmed boolean)").update();
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        org.mockito.Mockito.doAnswer(call -> {
            entered.countDown();
            if (!release.await(5, java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("Read not released");
            return call.callRealMethod();
        }).when(files).read(owner, epoch, key);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var reading = executor.submit(() -> service.download(id));
            try {
                assertThat(entered.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                UUID action = UUID.randomUUID();
                var token = grants.issue(owner, "fixture", "cv_delete", id, action, null,
                        com.nextora.workspace.common.approval.IntentFingerprint.cvDelete(id, action));
                var accepted = executor.submit(() -> deletion.begin(id, action, token, "fixture"));
                assertThat(accepted.get(2, java.util.concurrent.TimeUnit.SECONDS).lifecycle()).isEqualTo("deletion_pending");
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.download(id))
                        .isInstanceOf(com.nextora.workspace.common.api.ConflictException.class);
                assertThat(deletion.cleanPending(id)).isFalse();
                assertThat(files.original(owner, epoch, key)).exists();
            } finally { release.countDown(); }
            try (var response = reading.get(3, java.util.concurrent.TimeUnit.SECONDS)) {
                assertThat(response.bytes).isEqualTo(bytes);
                assertThat(deletion.cleanPending(id)).isTrue();
                assertThat(files.original(owner, epoch, key)).doesNotExist();
            }
        }
    }

    @Test
    void timedOutReadDoesNotBlockPendingCleanup() throws Exception {
        UUID owner = currentUser.userId();
        UUID id = UUID.randomUUID();
        UUID key = files.newKey();
        long epoch = gate.currentEpoch();
        byte[] bytes = {1, 2, 3};
        try (var staged = files.stage(owner, epoch, key, new java.io.ByteArrayInputStream(bytes))) { staged.place(); }
        cvs.insert(owner, epoch, id, key, "slow.pdf", null, null,
                new CvTextExtractor.Extraction(CvTextExtractor.Format.PDF, "test text"));
        jdbc.sql("CREATE TABLE IF NOT EXISTS evidence_cleanup_probe(cv_id uuid, confirmed boolean)").update();
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var exited = new java.util.concurrent.CountDownLatch(1);
        org.mockito.Mockito.doAnswer(call -> {
            entered.countDown();
            while (true) {
                try {
                    if (release.await(30, java.util.concurrent.TimeUnit.SECONDS)) break;
                    throw new AssertionError("Read not released");
                } catch (InterruptedException ignored) {
                    // Keep the stalled worker blocked even after the download interrupts it.
                }
            }
            try {
                return call.callRealMethod();
            } finally {
                exited.countDown();
            }
        }).when(files).read(owner, epoch, key);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var reading = executor.submit(() -> service.download(id));
            try {
                assertThat(entered.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                UUID action = UUID.randomUUID();
                var token = grants.issue(owner, "fixture", "cv_delete", id, action, null,
                        com.nextora.workspace.common.approval.IntentFingerprint.cvDelete(id, action));
                deletion.begin(id, action, token, "fixture");
                assertThat(deletion.cleanPending(id)).isFalse();
                assertThat(files.original(owner, epoch, key)).exists();

                org.assertj.core.api.Assertions.assertThatThrownBy(
                                () -> reading.get(8, java.util.concurrent.TimeUnit.SECONDS))
                        .isInstanceOf(java.util.concurrent.ExecutionException.class)
                        .hasCauseInstanceOf(com.nextora.workspace.common.api.RequestFailure.class)
                        .satisfies(e -> assertThat(
                                ((com.nextora.workspace.common.api.RequestFailure) e.getCause()).code())
                                .isEqualTo("CV_STORAGE_UNAVAILABLE"));

                assertThat(exited.getCount()).isEqualTo(1);
                assertThat(deletion.cleanPending(id)).isTrue();
                assertThat(files.original(owner, epoch, key)).doesNotExist();
                assertThat(row(id)).containsEntry("lifecycle", "deleted");
                assertThat(row(id).get("extracted_text")).isNull();
            } finally {
                release.countDown();
            }
            assertThat(exited.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(reading.isDone()).isTrue();
            org.assertj.core.api.Assertions.assertThatThrownBy(
                            () -> reading.get(3, java.util.concurrent.TimeUnit.SECONDS))
                    .isInstanceOf(java.util.concurrent.ExecutionException.class)
                    .hasCauseInstanceOf(com.nextora.workspace.common.api.RequestFailure.class);
        }
    }

    @Test
    void abandonedReadDoesNotReleaseAnotherLiveReadLeaseForSameFile() throws Exception {
        UUID owner = currentUser.userId();
        UUID id = UUID.randomUUID();
        UUID key = files.newKey();
        long epoch = gate.currentEpoch();
        byte[] bytes = {4, 5, 6};
        try (var staged = files.stage(owner, epoch, key, new java.io.ByteArrayInputStream(bytes))) { staged.place(); }
        cvs.insert(owner, epoch, id, key, "shared.pdf", null, null,
                new CvTextExtractor.Extraction(CvTextExtractor.Format.PDF, "test text"));
        jdbc.sql("CREATE TABLE IF NOT EXISTS evidence_cleanup_probe(cv_id uuid, confirmed boolean)").update();
        var entered = new java.util.concurrent.CountDownLatch(2);
        var release = new java.util.concurrent.CountDownLatch(1);
        var exited = new java.util.concurrent.CountDownLatch(2);
        org.mockito.Mockito.doAnswer(call -> {
            entered.countDown();
            while (true) {
                try {
                    if (release.await(30, java.util.concurrent.TimeUnit.SECONDS)) break;
                    throw new AssertionError("Read not released");
                } catch (InterruptedException ignored) {
                    // Keep both workers blocked until the test releases them.
                }
            }
            try {
                return call.callRealMethod();
            } finally {
                exited.countDown();
            }
        }).when(files).read(owner, epoch, key);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var firstDone = new java.util.concurrent.CountDownLatch(1);
            var first = executor.submit(() -> {
                try { return service.download(id); } finally { firstDone.countDown(); }
            });
            var second = executor.submit(() -> service.download(id));
            try {
                assertThat(entered.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                UUID action = UUID.randomUUID();
                var token = grants.issue(owner, "fixture", "cv_delete", id, action, null,
                        com.nextora.workspace.common.approval.IntentFingerprint.cvDelete(id, action));
                deletion.begin(id, action, token, "fixture");
                assertThat(deletion.cleanPending(id)).isFalse();

                assertThat(first.cancel(true)).isTrue();
                assertThat(firstDone.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                assertThat(deletion.cleanPending(id)).isFalse();
                assertThat(files.original(owner, epoch, key)).exists();
            } finally {
                release.countDown();
            }
            assertThat(exited.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            try (var response = second.get(3, java.util.concurrent.TimeUnit.SECONDS)) {
                assertThat(response.bytes).isEqualTo(bytes);
                assertThat(deletion.cleanPending(id)).isTrue();
                assertThat(files.original(owner, epoch, key)).doesNotExist();
            }
        }
    }

    @Test
    void stalledReadsKeepTheirWorkerSlotsUntilExitThenReleaseThem() throws Exception {
        UUID owner = currentUser.userId();
        UUID id = UUID.randomUUID();
        UUID key = files.newKey();
        long epoch = gate.currentEpoch();
        byte[] bytes = {7, 8, 9};
        try (var staged = files.stage(owner, epoch, key, new java.io.ByteArrayInputStream(bytes))) { staged.place(); }
        cvs.insert(owner, epoch, id, key, "busy.pdf", null, null,
                new CvTextExtractor.Extraction(CvTextExtractor.Format.PDF, "test text"));
        var entered = new java.util.concurrent.CountDownLatch(4);
        var release = new java.util.concurrent.CountDownLatch(1);
        var exited = new java.util.concurrent.CountDownLatch(4);
        org.mockito.Mockito.doAnswer(call -> {
            entered.countDown();
            while (true) {
                try {
                    if (release.await(30, java.util.concurrent.TimeUnit.SECONDS)) break;
                    throw new AssertionError("Read not released");
                } catch (InterruptedException ignored) {
                    // Keep stalled workers alive to exercise the worker-slot cap.
                }
            }
            try {
                return call.callRealMethod();
            } finally {
                exited.countDown();
            }
        }).when(files).read(owner, epoch, key);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var stalled = new java.util.ArrayList<java.util.concurrent.Future<CvContentReader.Download>>();
            try {
                for (int i = 0; i < 4; i++) stalled.add(executor.submit(() -> service.download(id)));
                assertThat(entered.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                for (var reading : stalled) {
                    org.assertj.core.api.Assertions.assertThatThrownBy(
                                    () -> reading.get(8, java.util.concurrent.TimeUnit.SECONDS))
                            .isInstanceOf(java.util.concurrent.ExecutionException.class)
                            .satisfies(e -> assertThat(
                                    ((com.nextora.workspace.common.api.RequestFailure) e.getCause()).code())
                                    .isEqualTo("CV_STORAGE_UNAVAILABLE"));
                }
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.download(id))
                        .isInstanceOf(com.nextora.workspace.common.api.RequestFailure.class)
                        .satisfies(e -> assertThat(
                                ((com.nextora.workspace.common.api.RequestFailure) e).code())
                                .isEqualTo("CV_BUSY"));
                assertThat(exited.getCount()).isEqualTo(4);
            } finally {
                release.countDown();
            }
            assertThat(exited.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            try (var recovered = executor.submit(() -> service.download(id)).get(3, java.util.concurrent.TimeUnit.SECONDS)) {
                assertThat(recovered.bytes).isEqualTo(bytes);
            }
        }
        Files.deleteIfExists(files.original(owner, epoch, key));
    }

    @Test
    void admissionRollbackDoesNotLeaveAReadLeaseBehind() throws Exception {
        UUID owner = currentUser.userId();
        UUID id = UUID.randomUUID();
        UUID key = files.newKey();
        long epoch = gate.currentEpoch();
        byte[] bytes = {1, 2, 3};
        try (var upload = files.stage(owner, epoch, key, new java.io.ByteArrayInputStream(bytes))) { upload.place(); }
        cvs.insert(owner, epoch, id, key, "rollback.pdf", null, null,
                new CvTextExtractor.Extraction(CvTextExtractor.Format.PDF, "test text"));
        org.mockito.Mockito.doAnswer(call -> {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void beforeCommit(boolean readOnly) { throw new IllegalStateException("commit fault"); }
                    });
            return call.callRealMethod();
        }).when(cvs).file(owner, id);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.download(id))
                .isInstanceOf(IllegalStateException.class).hasMessage("commit fault");
        org.mockito.Mockito.doCallRealMethod().when(cvs).file(owner, id);
        jdbc.sql("CREATE TABLE IF NOT EXISTS evidence_cleanup_probe(cv_id uuid, confirmed boolean)").update();
        cvs.markPending(owner, id);
        assertThat(deletion.cleanPending(id)).isTrue();
        assertThat(files.original(owner, epoch, key)).doesNotExist();
    }

    @Test
    void uploadPausedBeforeStagingDoesNotCreateFilesAfterPurgeIsAccepted() throws Exception {
        UUID owner = currentUser.userId();
        long epoch = gate.inOwnerTransaction(() -> {
            jdbc.sql("UPDATE workspace_state SET epoch=epoch+1 WHERE user_id=:u").param("u", owner).update();
            return gate.currentEpoch();
        });
        var entered = new java.util.concurrent.CountDownLatch(1);
        var proceed = new java.util.concurrent.CountDownLatch(1);
        org.mockito.Mockito.doAnswer(call -> {
            entered.countDown();
            if (!proceed.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("newKey not released");
            return call.callRealMethod();
        }).when(files).newKey();
        byte[] pdf;
        try (var in = getClass().getResourceAsStream("/cv/synthetic.pdf")) { pdf = in.readAllBytes(); }
        String name = "paused-before-stage-" + UUID.randomUUID() + ".pdf";
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var upload = executor.submit(() -> service.upload(new org.springframework.mock.web.MockMultipartFile(
                    "file", name, "application/pdf", pdf), null, null));
            try {
                assertThat(entered.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                jdbc.sql("UPDATE workspace_state SET purge_pending=TRUE WHERE user_id=:u")
                        .param("u", owner).update();
            } finally {
                proceed.countDown();
            }
            org.assertj.core.api.Assertions.assertThatThrownBy(
                            () -> upload.get(15, java.util.concurrent.TimeUnit.SECONDS))
                    .hasCauseInstanceOf(com.nextora.workspace.common.api.ConflictException.class);
        } finally {
            org.mockito.Mockito.doCallRealMethod().when(files).newKey();
            jdbc.sql("UPDATE workspace_state SET purge_pending=FALSE WHERE user_id=:u")
                    .param("u", owner).update();
        }
        assertThat(root.resolve("files").resolve(owner.toString()).resolve(Long.toString(epoch))).doesNotExist();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM cv_version WHERE file_name=:name").param("name", name)
                .query(Long.class).single()).isZero();
    }

    @Test
    void epochChangeDuringAnUploadPreventsPublicationAndRemovesTheStagedBytes() throws Exception {
        UUID owner = currentUser.userId();
        long epoch = gate.currentEpoch();
        var entered = new java.util.concurrent.CountDownLatch(1);
        var proceed = new java.util.concurrent.CountDownLatch(1);
        org.mockito.Mockito.doAnswer(call -> {
            var staged = (CvFileStore.StagedUpload) call.callRealMethod();
            entered.countDown();
            if (!proceed.await(5, java.util.concurrent.TimeUnit.SECONDS)) {
                staged.close();
                throw new AssertionError("Upload not released");
            }
            return staged;
        }).when(files).stage(org.mockito.ArgumentMatchers.eq(owner), org.mockito.ArgumentMatchers.eq(epoch),
                org.mockito.ArgumentMatchers.any(UUID.class), org.mockito.ArgumentMatchers.any(java.io.InputStream.class));
        byte[] pdf;
        try (var in = getClass().getResourceAsStream("/cv/synthetic.pdf")) { pdf = in.readAllBytes(); }
        String name = "epoch-" + UUID.randomUUID() + ".pdf";
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var upload = executor.submit(() -> service.upload(new org.springframework.mock.web.MockMultipartFile(
                    "file", name, "application/pdf", pdf), null, null));
            try {
                assertThat(entered.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                gate.inOwnerTransaction(() -> jdbc.sql("UPDATE workspace_state SET epoch=epoch+1 WHERE user_id=:u")
                        .param("u", owner).update());
            } finally { proceed.countDown(); }
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> upload.get(8, java.util.concurrent.TimeUnit.SECONDS))
                    .hasCauseInstanceOf(com.nextora.workspace.common.api.ConflictException.class);
        }
        assertThat(jdbc.sql("SELECT COUNT(*) FROM cv_version WHERE file_name=:name").param("name", name).query(Long.class).single()).isZero();
        try (var paths = Files.list(root.resolve("files").resolve(owner.toString()).resolve(Long.toString(epoch)))) {
            assertThat(paths).isEmpty();
        }
    }

    @Test
    void onlyFinalizesWhenBytesAndUnconfirmedCleanupAreGone() throws Exception {
        UUID owner = currentUser.userId();
        UUID id = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        UUID parent = UUID.randomUUID();
        UUID child = UUID.randomUUID();
        UUID job = UUID.randomUUID();
        UUID application = UUID.randomUUID();
        long epoch = gate.currentEpoch();
        var text = new CvTextExtractor.Extraction(CvTextExtractor.Format.PDF, "test text");
        cvs.insert(owner, epoch, parent, UUID.randomUUID(), "parent.pdf", null, null, text);
        cvs.insert(owner, epoch, id, key, "test.pdf", "redact me", parent, text);
        cvs.insert(owner, epoch, child, UUID.randomUUID(), "child.pdf", null, id, text);
        jdbc.sql("INSERT INTO job(user_id,id,status) VALUES(:u,:id,'manual')").param("u", owner).param("id", job).update();
        jdbc.sql("INSERT INTO application(user_id,id,job_id,submitted_cv_version_id) VALUES(:u,:id,:job,:cv)")
                .param("u", owner).param("id", application).param("job", job).param("cv", id).update();
        jdbc.sql("CREATE TABLE IF NOT EXISTS evidence_cleanup_probe(cv_id uuid, confirmed boolean)").update();
        jdbc.sql("INSERT INTO evidence_cleanup_probe VALUES (:id,true),(:id,false)").param("id", id).update();
        cvs.markPending(owner, id);

        Path blocked = Files.createDirectories(root.resolve("files").resolve(owner.toString()).resolve(Long.toString(epoch))
                .resolve(key + ".cv"));
        Path childFile = Files.writeString(blocked.resolve("blocking-cleanup"), "synthetic");
        assertThat(deletion.cleanPending(id)).isFalse();
        assertThat(row(id)).containsEntry("lifecycle", "deletion_pending").containsEntry("extracted_text", text.text());
        Files.delete(childFile);
        Files.delete(blocked);
        Files.writeString(blocked, "synthetic original");
        failHook.set(true);
        try {
            assertThat(deletion.cleanPending(id)).isFalse();
            assertThat(blocked).doesNotExist();
            assertThat(row(id)).containsEntry("lifecycle", "deletion_pending").containsEntry("extracted_text", text.text());
            assertThat(probeCount(id)).isEqualTo(2);
        } finally { failHook.set(false); }

        assertThat(deletion.cleanPending(id)).isTrue();
        var marker = row(id);
        assertThat(marker).containsEntry("lifecycle", "deleted").containsEntry("user_id", owner);
        assertThat(marker.get("deleted_at")).isNotNull();
        for (String field : new String[]{"file_name", "file_key", "storage_epoch", "extracted_text", "parent_version_id",
                "content_type", "extraction_state", "label", "created_at", "updated_at"}) {
            assertThat(marker.get(field)).as(field).isNull();
        }
        assertThat(row(child).get("parent_version_id")).isNull();
        assertThat(jdbc.sql("SELECT submitted_cv_version_id FROM application WHERE id=:id").param("id", application)
                .query(UUID.class).single()).isEqualTo(id);
        assertThat(probeCount(id)).isEqualTo(1);
        assertThat(jdbc.sql("SELECT confirmed FROM evidence_cleanup_probe WHERE cv_id=:id").param("id", id)
                .query(Boolean.class).single()).isTrue();
    }

    private java.util.Map<String, Object> row(UUID id) {
        return jdbc.sql("SELECT * FROM cv_version WHERE id=:id").param("id", id).query().singleRow();
    }

    private long probeCount(UUID id) {
        return jdbc.sql("SELECT COUNT(*) FROM evidence_cleanup_probe WHERE cv_id=:id").param("id", id).query(Long.class).single();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeConfig {
        @Bean AtomicBoolean failHook() { return new AtomicBoolean(); }
        @Bean @org.springframework.context.annotation.Primary CvDerivedEvidenceCleanup fakeEvidenceCleanup(JdbcClient jdbc, AtomicBoolean failHook) {
            return (owner, cv) -> {
                jdbc.sql("DELETE FROM evidence_cleanup_probe WHERE cv_id=:id AND NOT confirmed").param("id", cv).update();
                if (failHook.get()) throw new IllegalStateException("fixture failure");
            };
        }
    }
}
