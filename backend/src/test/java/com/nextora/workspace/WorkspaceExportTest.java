package com.nextora.workspace;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.common.approval.ConfirmationStore;
import com.nextora.workspace.common.approval.IntentFingerprint;
import com.nextora.workspace.cv.CvService;
import com.nextora.workspace.workspace.WorkspacePurgeService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class WorkspaceExportTest {
    @Container @ServiceConnection
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");
    @TempDir static Path root;

    @DynamicPropertySource
    static void paths(DynamicPropertyRegistry registry) {
        registry.add("nextora.cv.root", () -> root.resolve("files").toString());
        registry.add("nextora.cv.scratch", () -> root.resolve("scratch").toString());
    }

    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient jdbc;
    @Autowired CurrentUser currentUser;
    @Autowired OwnerWorkGate gate;
    @Autowired ConfirmationStore grants;
    @Autowired WorkspacePurgeService purge;
    @MockitoSpyBean CvService cvs;

    @Test
    void acceptedCvDeletionAndPurgeCancelAnAdmittedExportWithoutASilentCompleteZip() throws Exception {
        byte[] pdf;
        try (var in = getClass().getResourceAsStream("/cv/synthetic.pdf")) { pdf = in.readAllBytes(); }
        UUID firstCv = upload(pdf);
        AtomicReference<CountDownLatch> enteredRef = new AtomicReference<>();
        AtomicReference<CountDownLatch> releaseRef = new AtomicReference<>();
        pauseNextExportRead(firstCv, enteredRef, releaseRef);

        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var exporting = executor.submit(this::attemptExport);
            assertThat(enteredRef.get().await(10, TimeUnit.SECONDS)).isTrue();
            confirmCvDeletion(firstCv);
            releaseRef.get().countDown();
            ExportAttempt aborted = exporting.get(15, TimeUnit.SECONDS);
            assertThat(aborted.validZip()).isFalse();
        }
        MockitoReset.real(cvs);
        await().atMost(Duration.ofSeconds(8)).untilAsserted(() -> {
            String lifecycle = jdbc.sql("SELECT lifecycle FROM cv_version WHERE id=:id").param("id", firstCv)
                    .query(String.class).single();
            assertThat(lifecycle).isIn("deletion_pending", "deleted");
        });
        ExportAttempt afterDeletion = attemptExport();
        assertThat(afterDeletion.validZip()).isTrue();
        var deletedEntries = zipEntries(afterDeletion.body());
        assertThat(deletedEntries).doesNotContainKey("cvs/" + firstCv + ".pdf");
        String versions = new String(deletedEntries.get("cv-versions.json"), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(versions).contains(firstCv.toString());
        assertThat(versions).doesNotContain("Synthetic applicant");

        UUID secondCv = upload(pdf);
        AtomicReference<CountDownLatch> entered2 = new AtomicReference<>();
        AtomicReference<CountDownLatch> release2 = new AtomicReference<>();
        pauseNextExportRead(secondCv, entered2, release2);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var exporting = executor.submit(this::attemptExport);
            assertThat(entered2.get().await(10, TimeUnit.SECONDS)).isTrue();
            long generation = gate.state().generation();
            UUID action = UUID.randomUUID();
            String token = grants.issue(currentUser.userId(), "fixture", "workspace_delete_all",
                    currentUser.userId(), action, null,
                    IntentFingerprint.workspaceDelete(currentUser.userId(), action, generation));
            assertThat(purge.accept(action, token, "fixture").state()).isEqualTo("pending");
            release2.get().countDown();
            ExportAttempt aborted = exporting.get(15, TimeUnit.SECONDS);
            assertThat(aborted.validZip()).isFalse();
        }
        MockitoReset.real(cvs);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(gate.state().purgePending()).isFalse());
        ExportAttempt empty = attemptExport();
        assertThat(empty.validZip()).isTrue();
        var emptyEntries = zipEntries(empty.body());
        assertThat(emptyEntries.keySet()).noneMatch(name -> name.startsWith("cvs/"));
        assertThat(json.readTree(emptyEntries.get("manifest.json")).get("cvFiles").isEmpty()).isTrue();
        assertThat(json.readTree(emptyEntries.get("cv-versions.json"))).isEmpty();
        assertThat(producerThreadsStillBlockedOnReleaseLatch(releaseRef.get())).isFalse();
    }

    private void confirmCvDeletion(UUID cvId) throws Exception {
        var bootstrap = client().get().uri("/api/v1/confirmations/session")
                .header("X-Nextora-Interaction", "browser").retrieve().toEntity(String.class);
        String cookie = bootstrap.getHeaders().getFirst(org.springframework.http.HttpHeaders.SET_COOKIE)
                .split(";")[0];
        String csrf = json.readTree(bootstrap.getBody()).get("csrfToken").asString();
        UUID action = UUID.randomUUID();
        var grant = client().post().uri("/api/v1/confirmations")
                .header(org.springframework.http.HttpHeaders.COOKIE, cookie)
                .header("X-CSRF-Token", csrf)
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .body("{\"purpose\":\"cv_delete\",\"resourceId\":\"" + cvId + "\",\"actionId\":\""
                        + action + "\",\"intent\":{}}")
                .retrieve().toEntity(String.class);
        assertThat(grant.getStatusCode().value()).isEqualTo(200);
        String token = json.readTree(grant.getBody()).get("confirmationToken").asString();
        ResponseEntity<String> accepted = client().delete().uri("/api/v1/cv-versions/{id}", cvId)
                .header(org.springframework.http.HttpHeaders.COOKIE, cookie)
                .header("X-Action-Id", action.toString())
                .header("X-Confirmation-Token", token)
                .retrieve().toEntity(String.class);
        assertThat(accepted.getStatusCode().value()).isEqualTo(202);
    }

    private void pauseNextExportRead(UUID cvId, AtomicReference<CountDownLatch> entered,
                                     AtomicReference<CountDownLatch> release) {
        CountDownLatch e = new CountDownLatch(1);
        CountDownLatch r = new CountDownLatch(1);
        entered.set(e);
        release.set(r);
        org.mockito.Mockito.doAnswer(call -> {
            e.countDown();
            if (!r.await(15, TimeUnit.SECONDS)) throw new AssertionError("export read not released");
            return call.callRealMethod();
        }).when(cvs).readExportFile(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq(cvId), org.mockito.ArgumentMatchers.any(Duration.class));
    }

    private static boolean producerThreadsStillBlockedOnReleaseLatch(CountDownLatch release) {
        return release.getCount() > 0;
    }

    private static final class MockitoReset {
        static void real(CvService spy) {
            org.mockito.Mockito.reset(spy);
            // Re-stub the real methods used by other collaborators after reset.
            org.mockito.Mockito.doCallRealMethod().when(spy).readExportFile(
                    org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                    org.mockito.ArgumentMatchers.any(Duration.class));
        }
    }

    private record ExportAttempt(int status, byte[] body, String error) {
        boolean validZip() {
            if (status != 200 || body == null) return false;
            try {
                Path file = Files.createTempFile(root, "check-", ".zip");
                Files.write(file, body);
                try (var zip = new java.util.zip.ZipFile(file.toFile())) {
                    return zip.size() > 0;
                } finally {
                    Files.deleteIfExists(file);
                }
            } catch (Exception e) {
                return false;
            }
        }
    }

    private ExportAttempt attemptExport() {
        try {
            ResponseEntity<byte[]> response = client().get().uri("/api/v1/workspace/export")
                    .retrieve().toEntity(byte[].class);
            return new ExportAttempt(response.getStatusCode().value(), response.getBody(), null);
        } catch (RestClientResponseException e) {
            return new ExportAttempt(e.getStatusCode().value(), e.getResponseBodyAsByteArray(), null);
        } catch (RuntimeException e) {
            return new ExportAttempt(-1, null, e.getClass().getSimpleName());
        }
    }

    private java.util.Map<String, byte[]> zipEntries(byte[] archive) throws Exception {
        Path file = root.resolve("export-" + UUID.randomUUID() + ".zip");
        Files.write(file, archive);
        var entries = new java.util.LinkedHashMap<String, byte[]>();
        try (var zip = new java.util.zip.ZipFile(file.toFile())) {
            var enumeration = zip.entries();
            while (enumeration.hasMoreElements()) {
                var entry = enumeration.nextElement();
                try (var in = zip.getInputStream(entry)) {
                    entries.put(entry.getName(), in.readAllBytes());
                }
            }
        }
        return entries;
    }

    private UUID upload(byte[] pdf) throws Exception {
        var form = new LinkedMultiValueMap<String, Object>();
        form.add("file", new ByteArrayResource(pdf) {
            @Override public String getFilename() { return "export-race.pdf"; }
        });
        ResponseEntity<String> response = client().post().uri("/api/v1/cv-versions")
                .contentType(org.springframework.http.MediaType.MULTIPART_FORM_DATA)
                .body(form).retrieve().toEntity(String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        return UUID.fromString(json.readTree(response.getBody()).get("id").asString());
    }

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }
}
