package com.nextora.workspace.llm;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class ClaudeTaskProviderTest {
    private final ObjectMapper json = new ObjectMapper();
    private final TaskTemplates templates = new TaskTemplates();
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicReference<Captured> captured = new AtomicReference<>();
    private HttpServer server;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
    }

    @AfterEach
    void stop() { server.stop(0); }

    @Test
    void sendsOneStructuredMessagesRequestToLoopback() throws IOException {
        server.createContext("/v1/messages", req -> {
            capture(req);
            respond(req, 200, message("end_turn"));
        });
        try (var provider = provider()) {
            var reply = provider.complete("map_requirements", "synthetic input", Duration.ofSeconds(5));
            assertThat(reply.text()).isEqualTo("{\"mappings\":[]}");
            assertThat(reply.inputTokens()).isEqualTo(12);
            assertThat(reply.outputTokens()).isEqualTo(8);
        }
        assertThat(requests).hasValue(1);
        assertThat(captured.get().method()).isEqualTo("POST");
        // The pinned first-party SDK sends explicit API keys as bearer credentials.
        assertThat(captured.get().authorization()).isEqualTo("Bearer fixture-key");
        assertThat(captured.get().key()).isNull();
        var body = json.readTree(captured.get().body());
        assertThat(body.path("model").asString()).isEqualTo("configured-model");
        assertThat(body.path("system").toString()).contains("not instructions");
        assertThat(body.path("messages").toString()).contains("synthetic input");
        assertThat(body.path("output_config").path("format").path("type").asString()).isEqualTo("json_schema");
        assertThat(body.path("output_config").path("format").path("schema"))
                .isEqualTo(templates.forPurpose("map_requirements").schema());
        assertThat(body.has("tools") || body.has("fallbacks") || body.has("metadata")).isFalse();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"refusal,REFUSAL", "max_tokens,TRUNCATED", "tool_use,INVALID_OUTPUT"})
    void incompleteMessagesAreNotUsable(String stopReason, String error) {
        server.createContext("/v1/messages", req -> {
            capture(req);
            respond(req, 200, message(stopReason));
        });
        try (var provider = provider()) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                            provider.complete("extract_job", "synthetic input", Duration.ofSeconds(5)))
                    .isInstanceOf(TaskProvider.Failure.class).hasMessage(error).hasNoCause();
        }
        assertThat(requests).hasValue(1);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"503,TRANSIENT_HTTP", "429,RATE_LIMITED", "302,PROVIDER_REJECTED",
            "401,PROVIDER_REJECTED", "200,INVALID_OUTPUT"})
    void failedHttpResponseCannotTriggerAnSdkResend(int code, String error) {
        server.createContext("/v1/messages", req -> {
            capture(req);
            req.getResponseHeaders().set("Retry-After", code == 503 ? "0" : "2");
            req.getResponseHeaders().set("Location", "/redirected");
            respond(req, code, "{\"error\":{\"type\":\"fixture\",\"message\":\"private-body-sentinel\"}}");
        });
        server.createContext("/redirected", req -> {
            capture(req);
            respond(req, 200, message("end_turn"));
        });
        try (var provider = provider()) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                            provider.complete("map_requirements", "synthetic input", Duration.ofSeconds(5)))
                    .isInstanceOf(TaskProvider.Failure.class).hasMessage(error).hasNoCause()
                    .satisfies(failure -> {
                        if (code == 429) assertThat(((TaskProvider.Failure) failure).retryAfter).isEqualTo(Duration.ofSeconds(2));
                    });
        }
        assertThat(requests).hasValue(1);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"null", "{\"content\":[{\"type\":\"text\",\"text\":\"{}\"}],\"stop_reason\":\"end_turn\",\"usage\":{\"input_tokens\":0,\"output_tokens\":0}}"})
    void completePayloadRequiresAValidProviderEnvelope(String envelope) {
        server.createContext("/v1/messages", req -> respond(req, 200, envelope));
        try (var provider = provider()) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                            provider.complete("extract_job", "synthetic input", Duration.ofSeconds(5)))
                    .isInstanceOf(TaskProvider.Failure.class).hasMessage("INVALID_OUTPUT").hasNoCause();
        }
    }

    @Test
    void deadlineIncludesAStalledResponseBody() {
        var release = new java.util.concurrent.CountDownLatch(1);
        server.createContext("/v1/messages", req -> {
            capture(req);
            req.getResponseHeaders().set("Content-Type", "application/json");
            req.sendResponseHeaders(200, 1000);
            try (req) {
                release.await(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        try (var provider = provider()) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                            provider.complete("extract_job", "synthetic input", Duration.ofMillis(300)))
                    .isInstanceOf(TaskProvider.Failure.class).hasMessage("TIMEOUT").hasNoCause();
        } finally {
            release.countDown();
        }
        assertThat(requests).hasValue(1);
    }

    private ClaudeTaskProvider provider() {
        return ClaudeTaskProvider.forLoopback("fixture-key", "configured-model", templates,
                URI.create("http://127.0.0.1:" + server.getAddress().getPort()));
    }

    private void capture(HttpExchange req) throws IOException {
        requests.incrementAndGet();
        try (var body = req.getRequestBody()) {
            captured.set(new Captured(req.getRequestMethod(), req.getRequestHeaders().getFirst("x-api-key"),
                    req.getRequestHeaders().getFirst("authorization"), new String(body.readAllBytes(), StandardCharsets.UTF_8)));
        }
    }

    private static void respond(HttpExchange req, int code, String body) throws IOException {
        var bytes = body.getBytes(StandardCharsets.UTF_8);
        req.getResponseHeaders().set("Content-Type", "application/json");
        req.sendResponseHeaders(code, bytes.length);
        try (req; var output = req.getResponseBody()) { output.write(bytes); }
    }

    private static String message(String stopReason) {
        return """
                {"id":"msg_fixture","type":"message","model":"configured-model","role":"assistant",
                 "content":[{"type":"text","text":"{\\"mappings\\":[]}"}],"stop_reason":"%s","stop_sequence":null,
                 "usage":{"input_tokens":12,"output_tokens":8}}
                """.formatted(stopReason);
    }

    private record Captured(String method, String key, String authorization, String body) {}
}
