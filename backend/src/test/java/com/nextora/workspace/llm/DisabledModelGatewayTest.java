package com.nextora.workspace.llm;

import com.nextora.workspace.common.api.RequestFailure;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Testcontainers
@Import(DisabledModelGatewayTest.Probe.class)
@TestPropertySource(properties = {
        "ANTHROPIC_API_KEY= ",
        "ANTHROPIC_AUTH_TOKEN=unrelated-credential",
        "ANTHROPIC_MODEL=claude-opus-5-5"
})
class DisabledModelGatewayTest {

    private static <T> TaskAdmission<T> admitted(T input) {
        return new TaskAdmission<>(input, 0, () -> true);
    }

    @org.junit.jupiter.api.io.TempDir
    static java.nio.file.Path storage;

    @org.springframework.test.context.DynamicPropertySource
    static void storagePaths(org.springframework.test.context.DynamicPropertyRegistry registry) {
        registry.add("nextora.cv.root", () -> storage.resolve("files").toString());
        registry.add("nextora.cv.scratch", () -> storage.resolve("scratch").toString());
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    @Autowired
    LlmGateway gateway;

    @Autowired
    Probe.Created providerCreated;

    @Test
    void blankKeyDeniesTaskBeforeProvider() {
        var calls = new AtomicInteger();
        assertThatThrownBy(() -> gateway.extractJob(
                        new TaskAction(UUID.randomUUID(), UUID.randomUUID(), "token", "session"),
                        () -> {
                            calls.incrementAndGet();
                            return admitted(new ExtractionSource("cv text"));
                        },
                        draft -> { calls.incrementAndGet(); return true; }))
                .isInstanceOf(RequestFailure.class)
                .satisfies(error -> {
                    var failure = (RequestFailure) error;
                    assertThat(failure.status().value()).isEqualTo(503);
                    assertThat(failure.code()).isEqualTo("MODEL_UNAVAILABLE");
                    assertThat(failure.getMessage()).doesNotContain("unrelated-credential");
                });
        assertThat(calls).hasValue(0);
        assertThat(providerCreated.value).isFalse();
    }

    @TestConfiguration
    static class Probe {
        static final class Created {
            boolean value;
        }

        @Bean
        Created providerCreated() {
            return new Created();
        }

        @Bean
        @Lazy
        @Primary
        TaskProvider provider(Created created) {
            created.value = true;
            return (task, input, timeout) -> {
                throw new UnsupportedOperationException("provider task is not available yet");
            };
        }
    }
}
