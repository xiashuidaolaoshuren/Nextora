package com.nextora.workspace;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.common.api.RequestFailure;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.ObjectMapper;

import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Random;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestPropertySource(properties = "nextora.export.timeout=2s")
class WorkspaceExportLimitsTest {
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
    @Autowired CurrentUser currentUser;
    @Autowired OwnerWorkGate gate;
    @Autowired ConfirmationStore grants;
    @Autowired WorkspacePurgeService purge;
    @MockitoSpyBean CvService cvs;

    @Test
    void stalledClientIsBoundedAndDisconnectAndTimeoutReleaseTheOnlyExportSlot() throws Exception {
        byte[] large = largePdf(6 * 1024 * 1024);
        UUID cv = upload(large, "large.pdf");

        try (Socket stalled = requestWithoutReading()) {
            Thread.sleep(300);
            await().atMost(Duration.ofSeconds(2)).untilAsserted(() -> {
                ExportAttempt second = attemptExport();
                assertThat(second.status()).isEqualTo(503);
                assertThat(second.problem()).contains("EXPORT_BUSY");
            });
            await().atMost(Duration.ofSeconds(6)).untilAsserted(() -> {
                ExportAttempt recovered = attemptExport();
                assertThat(recovered.status()).isEqualTo(200);
                assertThat(validZip(recovered.archive())).isTrue();
            });
        }

        try (Socket disconnected = requestWithoutReading()) {
            Thread.sleep(250);
            disconnected.close();
            await().atMost(Duration.ofSeconds(6)).untilAsserted(() -> {
                ExportAttempt recovered = attemptExport();
                assertThat(recovered.status()).isEqualTo(200);
                assertThat(validZip(recovered.archive())).isTrue();
            });
        }

        long generation = gate.state().generation();
        UUID action = UUID.randomUUID();
        String token = grants.issue(currentUser.userId(), "fixture", "workspace_delete_all",
                currentUser.userId(), action, null,
                IntentFingerprint.workspaceDelete(currentUser.userId(), action, generation));
        assertThat(purge.accept(action, token, "fixture").state()).isEqualTo("pending");
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(gate.state().purgePending()).isFalse());
        assertThat(root.resolve("files").resolve(currentUser.userId().toString())).doesNotExist();
    }

    @Test
    void commitFailureReleasesTheExportSlotImmediately() {
        var faulted = new java.util.concurrent.atomic.AtomicBoolean();
        org.mockito.Mockito.doAnswer(call -> {
            var snapshot = call.callRealMethod();
            if (faulted.compareAndSet(false, true)) {
                org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                        new org.springframework.transaction.support.TransactionSynchronization() {
                            @Override public void beforeCommit(boolean readOnly) {
                                throw new IllegalStateException("export commit fault");
                            }
                        });
            }
            return snapshot;
        }).when(cvs).beginExport(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong());
        try {
            ExportAttempt failed = attemptExport();
            assertThat(failed.status()).isNotEqualTo(200);
        } finally {
            org.mockito.Mockito.reset(cvs);
        }
        ExportAttempt next = attemptExport();
        assertThat(next.status()).isEqualTo(200);
        assertThat(validZip(next.archive())).isTrue();
    }

    @Test
    void fileReadFailureReturnsNoCompleteArchiveAndReleasesTheSlot() throws Exception {
        byte[] pdf;
        try (var in = getClass().getResourceAsStream("/cv/synthetic.pdf")) { pdf = in.readAllBytes(); }
        UUID cv = upload(pdf, "fault.pdf");
        org.mockito.Mockito.doThrow(new RequestFailure(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                        "CV_STORAGE_UNAVAILABLE"))
                .when(cvs).readExportFile(org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.eq(cv), org.mockito.ArgumentMatchers.any(Duration.class));
        try {
            ExportAttempt failed = attemptExport();
            assertThat(validZip(failed.archive())).isFalse();
            assertThat(failed.status()).isIn(200, 503);
            if (failed.status() == 503) assertThat(failed.problem()).contains("EXPORT_UNAVAILABLE");
        } finally {
            org.mockito.Mockito.reset(cvs);
        }
        ExportAttempt next = attemptExport();
        assertThat(next.status()).isEqualTo(200);
        assertThat(validZip(next.archive())).isTrue();
        var entries = zipEntries(next.archive());
        assertThat(entries).containsKey("cvs/" + cv + ".pdf");
        assertThat(entries.get("cvs/" + cv + ".pdf")).isEqualTo(pdf);
    }

    private Socket requestWithoutReading() throws Exception {
        Socket socket = new Socket("127.0.0.1", port);
        socket.setReceiveBufferSize(16 * 1024);
        socket.getOutputStream().write(("GET /api/v1/workspace/export HTTP/1.1\r\nHost: localhost\r\n"
                + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        socket.getOutputStream().flush();
        return socket;
    }

    private byte[] largePdf(int extraBytes) throws Exception {
        byte[] base;
        try (var in = getClass().getResourceAsStream("/cv/synthetic.pdf")) { base = in.readAllBytes(); }
        byte[] result = new byte[base.length + extraBytes];
        System.arraycopy(base, 0, result, 0, base.length);
        byte[] noise = new byte[extraBytes];
        new Random(42).nextBytes(noise);
        System.arraycopy(noise, 0, result, base.length, extraBytes);
        return result;
    }

    private record ExportAttempt(int status, String problem, byte[] archive) {}

    private ExportAttempt attemptExport() {
        try {
            ResponseEntity<byte[]> response = client().get().uri("/api/v1/workspace/export")
                    .retrieve().toEntity(byte[].class);
            return new ExportAttempt(response.getStatusCode().value(), "", response.getBody());
        } catch (RestClientResponseException e) {
            return new ExportAttempt(e.getStatusCode().value(), e.getResponseBodyAsString(), null);
        } catch (RuntimeException e) {
            return new ExportAttempt(-1, e.getClass().getSimpleName(), null);
        }
    }

    private boolean validZip(byte[] archive) {
        if (archive == null || archive.length == 0) return false;
        try {
            Path file = root.resolve("check-" + UUID.randomUUID() + ".zip");
            Files.write(file, archive);
            try (var zip = new java.util.zip.ZipFile(file.toFile())) {
                return zip.size() > 0;
            } finally {
                Files.deleteIfExists(file);
            }
        } catch (Exception e) {
            return false;
        }
    }

    private java.util.Map<String, byte[]> zipEntries(byte[] archive) throws Exception {
        Path file = root.resolve("entries-" + UUID.randomUUID() + ".zip");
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

    private UUID upload(byte[] pdf, String name) throws Exception {
        var form = new LinkedMultiValueMap<String, Object>();
        form.add("file", new ByteArrayResource(pdf) {
            @Override public String getFilename() { return name; }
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
