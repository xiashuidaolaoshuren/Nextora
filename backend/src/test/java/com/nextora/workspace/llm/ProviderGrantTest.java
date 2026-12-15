package com.nextora.workspace.llm;

import com.nextora.workspace.common.api.ConflictException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@Import(ProviderGrantTest.Probe.class)
@TestPropertySource(properties = {
        "ANTHROPIC_API_KEY=test-key",
        "ANTHROPIC_MODEL=claude-opus-5-5"
})
class ProviderGrantTest {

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

    @LocalServerPort
    int port;

    @Autowired
    LlmGateway gateway;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    Probe.Created providerCreated;

    @Test
    void missingGrantDoesNotAdmitOrConstructProvider() {
        var calls = new AtomicInteger();
        assertThatThrownBy(() -> gateway.extractJob(
                        new TaskAction(UUID.randomUUID(), UUID.randomUUID(), "missing-token", "session"),
                        () -> {
                            calls.incrementAndGet();
                            return admitted(new ExtractionSource("job text"));
                        },
                        draft -> { calls.incrementAndGet(); return true; }))
                .isInstanceOf(ConflictException.class)
                .extracting(error -> ((ConflictException) error).code())
                .isEqualTo("CONFIRMATION_REQUIRED");
        assertThat(calls).hasValue(0);
        assertThat(providerCreated.value).isFalse();
    }

    @Test
    void wrongSessionDoesNotAdmitARealGrant() throws Exception {
        UUID targetId = UUID.randomUUID();
        UUID actionId = UUID.randomUUID();
        Issued issued = issue(targetId, actionId);
        var calls = new AtomicInteger();

        assertThatThrownBy(() -> gateway.extractJob(
                        new TaskAction(targetId, actionId, issued.token(), "wrong-session"),
                        () -> {
                            calls.incrementAndGet();
                            return admitted(new ExtractionSource("job text"));
                        },
                        draft -> { calls.incrementAndGet(); return true; }))
                .isInstanceOf(ConflictException.class)
                .extracting(error -> ((ConflictException) error).code())
                .isEqualTo("CONFIRMATION_REQUIRED");
        assertThat(calls).hasValue(0);

        assertThatThrownBy(() -> gateway.extractJob(
                        new TaskAction(targetId, UUID.randomUUID(), issued.token(), issued.sessionId()),
                        () -> {
                            calls.incrementAndGet();
                            return admitted(new ExtractionSource("job text"));
                        },
                        draft -> { calls.incrementAndGet(); return true; }))
                .isInstanceOf(ConflictException.class)
                .extracting(error -> ((ConflictException) error).code())
                .isEqualTo("CONFIRMATION_REQUIRED");
        assertThat(calls).hasValue(0);
        assertThat(providerCreated.value).isFalse();
    }

    @Test
    void changedTargetConflictsWithTheReservedAction() throws Exception {
        UUID targetId = UUID.randomUUID();
        UUID actionId = UUID.randomUUID();
        Issued issued = issue(targetId, actionId);
        var calls = new AtomicInteger();
        try {
            gateway.extractJob(
                    new TaskAction(targetId, actionId, issued.token(), issued.sessionId()),
                    () -> {
                        calls.incrementAndGet();
                        return admitted(new ExtractionSource("job text"));
                    },
                    draft -> { calls.incrementAndGet(); return true; });
        } catch (UnsupportedOperationException expected) {
            // The fake provider stops after the action is reserved.
        }
        int admittedByFirstAttempt = calls.get();

        assertThatThrownBy(() -> gateway.extractJob(
                        new TaskAction(UUID.randomUUID(), actionId, issued.token(), issued.sessionId()),
                        () -> {
                            calls.incrementAndGet();
                            return admitted(new ExtractionSource("other text"));
                        },
                        draft -> { calls.incrementAndGet(); return true; }))
                .isInstanceOf(ConflictException.class)
                .extracting(error -> ((ConflictException) error).code())
                .isEqualTo("ACTION_ID_CONFLICT");
        assertThat(calls).hasValue(admittedByFirstAttempt);
    }

    private Issued issue(UUID targetId, UUID actionId) throws Exception {
        var session = client()
                .get()
                .uri("/api/v1/confirmations/session")
                .header("X-Nextora-Interaction", "browser")
                .retrieve()
                .toEntity(String.class);
        String cookie = session.getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";")[0];
        String csrf = objectMapper.readTree(session.getBody()).get("csrfToken").asString();
        String body = client()
                .post()
                .uri("/api/v1/confirmations")
                .header(HttpHeaders.COOKIE, cookie)
                .header("X-CSRF-Token", csrf)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"purpose\":\"extract_job\",\"resourceId\":\"" + targetId
                        + "\",\"actionId\":\"" + actionId
                        + "\",\"intent\":{\"provider\":\"Anthropic\",\"model\":\"claude-opus-5-5\","
                        + "\"disclosureVersion\":1,\"categories\":[\"sanitized_job_text\"]}}")
                .retrieve()
                .body(String.class);
        String token = objectMapper.readTree(body).get("confirmationToken").asString();
        String sessionId = cookie.substring(cookie.indexOf('=') + 1);
        return new Issued(token, sessionId);
    }

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    private record Issued(String token, String sessionId) {}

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
