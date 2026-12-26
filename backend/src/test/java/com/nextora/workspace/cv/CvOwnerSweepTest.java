package com.nextora.workspace.cv;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Testcontainers
@Import(CvOwnerSweepTest.ProbeConfig.class)
class CvOwnerSweepTest {
    @Container @ServiceConnection static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");
    @TempDir static Path root;
    @DynamicPropertySource static void paths(DynamicPropertyRegistry registry) {
        registry.add("nextora.cv.root", () -> root.resolve("files").toString());
        registry.add("nextora.cv.scratch", () -> root.resolve("scratch").toString());
    }

    @TestConfiguration
    static class ProbeConfig {
        @Bean java.util.concurrent.atomic.AtomicBoolean unused() { return new java.util.concurrent.atomic.AtomicBoolean(); }
    }

    @Autowired CvService service;
    @Autowired CurrentUser currentUser;
    @Autowired OwnerWorkGate gate;
    @Autowired CvRepository cvs;
    @Autowired JdbcClient jdbc;
    @MockitoSpyBean CvFileStore files;

    @Test
    void sweepRetriesWhileAnAdmittedReadIsActiveThenRemovesEverything() throws Exception {
        UUID owner = currentUser.userId();
        UUID id = UUID.randomUUID();
        UUID key = files.newKey();
        long epoch = gate.currentEpoch();
        byte[] bytes = {4, 5, 6};
        try (var upload = files.stage(owner, epoch, key, new java.io.ByteArrayInputStream(bytes))) {
            upload.place();
        }
        cvs.insert(owner, epoch, id, key, "sweep-read.pdf", null, null,
                new CvTextExtractor.Extraction(CvTextExtractor.Format.PDF, "text"));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        org.mockito.Mockito.doAnswer(call -> {
            entered.countDown();
            if (!release.await(10, TimeUnit.SECONDS)) throw new AssertionError("read not released");
            return call.callRealMethod();
        }).when(files).read(owner, epoch, key);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var reading = executor.submit(() -> service.download(id));
            try {
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(service.sweepOwnerFiles(owner)).isFalse();
                assertThat(files.original(owner, epoch, key)).exists();
            } finally {
                release.countDown();
            }
            try (var download = reading.get(5, TimeUnit.SECONDS)) {
                assertThat(download.bytes).isEqualTo(bytes);
            }
        }
        assertThat(service.sweepOwnerFiles(owner)).isTrue();
        assertThat(root.resolve("files").resolve(owner.toString())).doesNotExist();
    }

    @Test
    void sweepRetriesWhileAnUploadWriterIsRegistered() throws Exception {
        UUID owner = currentUser.userId();
        long epoch = gate.currentEpoch();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        org.mockito.Mockito.doAnswer(call -> {
            entered.countDown();
            if (!release.await(10, TimeUnit.SECONDS)) throw new AssertionError("stage not released");
            return call.callRealMethod();
        }).when(files).stage(org.mockito.ArgumentMatchers.eq(owner), org.mockito.ArgumentMatchers.eq(epoch),
                org.mockito.ArgumentMatchers.any(UUID.class), org.mockito.ArgumentMatchers.any(java.io.InputStream.class));
        byte[] pdf;
        try (var in = getClass().getResourceAsStream("/cv/synthetic.pdf")) { pdf = in.readAllBytes(); }
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var upload = executor.submit(() -> service.upload(new org.springframework.mock.web.MockMultipartFile(
                    "file", "writer-sweep.pdf", "application/pdf", pdf), null, null));
            try {
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(service.sweepOwnerFiles(owner)).isFalse();
            } finally {
                release.countDown();
            }
            assertThat(upload.get(15, TimeUnit.SECONDS).fileName()).isEqualTo("writer-sweep.pdf");
        }
        assertThat(service.sweepOwnerFiles(owner)).isTrue();
        assertThat(root.resolve("files").resolve(owner.toString())).doesNotExist();
    }
}
