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

class DeepSeekTaskProviderTest {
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
    void sendsOneMessagesRequestToDeepSeekCompatibleLoopbackPath() throws IOException {
        server.createContext("/anthropic/v1/messages", req -> {
            capture(req);
            respond(req, 200, message("end_turn", "{\"mappings\":[]}"));
        });
        try (var provider = provider()) {
            var reply = provider.complete("map_requirements", "synthetic input", Duration.ofSeconds(5));
            assertThat(reply.text()).isEqualTo("{\"mappings\":[]}");
            assertThat(reply.inputTokens()).isEqualTo(12);
            assertThat(reply.outputTokens()).isEqualTo(8);
        }
        assertThat(requests).hasValue(1);
        assertThat(captured.get().path()).isEqualTo("/anthropic/v1/messages");
        assertThat(captured.get().method()).isEqualTo("POST");
        assertThat(captured.get().authorization()).isEqualTo("Bearer fixture-key");
        assertThat(captured.get().key()).isNull();
        var body = json.readTree(captured.get().body());
        assertThat(body.path("model").asString()).isEqualTo("deepseek-v4-pro");
        assertThat(body.path("messages").toString()).contains("synthetic input");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"extract_job", "suggest_evidence", "map_requirements"})
    void statesTheSchemaAndJsonOnlyRuleInThePromptWithoutChangingTheTemplate(String purpose) throws IOException {
        server.createContext("/anthropic/v1/messages", req -> {
            capture(req);
            respond(req, 200, message("end_turn", "{}"));
        });
        try (var provider = provider()) {
            assertThat(provider.complete(purpose, "synthetic input", Duration.ofSeconds(5)).text()).isEqualTo("{}");
        }
        var body = json.readTree(captured.get().body());
        var template = templates.forPurpose(purpose);
        String system = body.path("system").asString();
        assertThat(system).startsWith(template.system());
        assertThat(system).contains("JSON only");
        assertThat(system).contains(json.writeValueAsString(template.schema()));
        assertThat(system).doesNotContain("synthetic input");
        var messages = body.path("messages");
        assertThat(messages.size()).isEqualTo(1);
        assertThat(messages.get(0).path("role").asString()).isEqualTo("user");
        assertThat(messages.get(0).path("content").asString()).isEqualTo("synthetic input");
    }

    @Test
    void disablesThinkingAndSendsOnlyCompatibleRequestFields() throws IOException {
        server.createContext("/anthropic/v1/messages", req -> {
            capture(req);
            respond(req, 200, message("end_turn", "{}"));
        });
        try (var provider = provider()) {
            provider.complete("extract_job", "synthetic input", Duration.ofSeconds(5));
        }
        var body = json.readTree(captured.get().body());
        assertThat(body.path("thinking").path("type").asString()).isEqualTo("disabled");
        assertThat(body.propertyNames()).containsOnly(
                "model", "max_tokens", "messages", "system", "thinking");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "refusal,REFUSAL", "max_tokens,TRUNCATED", "tool_use,INVALID_OUTPUT", "pause_turn,INVALID_OUTPUT"})
    void incompleteStopsAreNotUsable(String stopReason, String error) throws IOException {
        server.createContext("/anthropic/v1/messages", req -> {
            capture(req);
            respond(req, 200, message(stopReason, "{}"));
        });
        try (var provider = provider()) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                            provider.complete("extract_job", "synthetic input", Duration.ofSeconds(5)))
                    .isInstanceOf(TaskProvider.Failure.class).hasMessage(error).hasNoCause()
                    .satisfies(failure -> {
                        assertThat(((TaskProvider.Failure) failure).inputTokens).isEqualTo(12);
                        assertThat(((TaskProvider.Failure) failure).outputTokens).isEqualTo(8);
                    });
        }
        assertThat(requests).hasValue(1);
    }

    @Test
    void missingStopReasonIsInvalidOutput() throws IOException {
        server.createContext("/anthropic/v1/messages", req -> {
            capture(req);
            respond(req, 200, message(null, "{}"));
        });
        try (var provider = provider()) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                            provider.complete("extract_job", "synthetic input", Duration.ofSeconds(5)))
                    .isInstanceOf(TaskProvider.Failure.class).hasMessage("INVALID_OUTPUT").hasNoCause();
        }
        assertThat(requests).hasValue(1);
    }

    @Test
    void replyRequiresExactlyOneNonBlankTextBlock() throws IOException {
        for (String content : java.util.List.of(
                "[]",
                "[{\"type\":\"text\",\"text\":\"\"}]",
                "[{\"type\":\"text\",\"text\":\"  \\n  \"}]",
                "[{\"type\":\"text\",\"text\":\"{}\"},{\"type\":\"text\",\"text\":\"{}\"}]",
                "[{\"type\":\"text\",\"text\":\"{}\"},{\"type\":\"tool_use\",\"id\":\"toolu_fixture\","
                        + "\"name\":\"synthetic\",\"input\":{}}]",
                "[{\"type\":\"thinking\",\"thinking\":\"synthetic\",\"signature\":\"fixture\"}]",
                "[{\"type\":\"thinking\",\"thinking\":\"synthetic\",\"signature\":\"fixture\"},"
                        + "{\"type\":\"text\",\"text\":\"{}\"}]",
                "[{\"type\":\"tool_use\",\"id\":\"toolu_fixture\",\"name\":\"synthetic\",\"input\":{}}]")) {
            server.createContext("/anthropic/v1/messages", req -> {
                capture(req);
                respond(req, 200, messageWithContent(content));
            });
            try (var provider = provider()) {
                org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                                provider.complete("map_requirements", "synthetic input", Duration.ofSeconds(5)))
                        .as(content)
                        .isInstanceOf(TaskProvider.Failure.class).hasMessage("INVALID_OUTPUT").hasNoCause();
            }
            assertThat(requests).hasValue(1);
            server.removeContext("/anthropic/v1/messages");
            requests.set(0);
        }
    }

    @Test
    void cachedInputTokensAreCountedAsInputOnSuccessAndFailure() throws IOException {
        String cachedUsage = "{\"input_tokens\":12,\"cache_read_input_tokens\":5,"
                + "\"cache_creation_input_tokens\":3,\"output_tokens\":8}";
        server.createContext("/anthropic/v1/messages", req -> {
            capture(req);
            respond(req, 200, messageWithUsage("end_turn", cachedUsage));
        });
        try (var provider = provider()) {
            var reply = provider.complete("extract_job", "synthetic input", Duration.ofSeconds(5));
            assertThat(reply.inputTokens()).isEqualTo(20);
            assertThat(reply.outputTokens()).isEqualTo(8);
        }
        server.removeContext("/anthropic/v1/messages");
        server.createContext("/anthropic/v1/messages", req -> {
            capture(req);
            respond(req, 200, messageWithUsage("max_tokens", cachedUsage));
        });
        try (var provider = provider()) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                            provider.complete("extract_job", "synthetic input", Duration.ofSeconds(5)))
                    .isInstanceOf(TaskProvider.Failure.class).hasMessage("TRUNCATED").hasNoCause()
                    .satisfies(failure -> {
                        assertThat(((TaskProvider.Failure) failure).inputTokens).isEqualTo(20);
                        assertThat(((TaskProvider.Failure) failure).outputTokens).isEqualTo(8);
                    });
        }
    }

    @Test
    void invalidOrOverflowingUsageFailsClosedAsInvalidOutput() throws IOException {
        for (String usage : java.util.List.of(
                "{}",
                "{\"input_tokens\":-1,\"output_tokens\":8}",
                "{\"input_tokens\":12,\"output_tokens\":-1}",
                "{\"input_tokens\":12,\"cache_read_input_tokens\":-1,\"output_tokens\":8}",
                "{\"input_tokens\":3000000000,\"output_tokens\":8}",
                "{\"input_tokens\":2147483640,\"cache_read_input_tokens\":10,\"output_tokens\":8}",
                "{\"input_tokens\":12,\"output_tokens\":3000000000}",
                "{\"input_tokens\":12,\"output_tokens\":8,\"cache_read_input_tokens\":\"many\"}")) {
            server.createContext("/anthropic/v1/messages", req -> {
                capture(req);
                respond(req, 200, messageWithUsage("end_turn", usage));
            });
            try (var provider = provider()) {
                org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                                provider.complete("extract_job", "synthetic input", Duration.ofSeconds(5)))
                        .as(usage)
                        .isInstanceOf(TaskProvider.Failure.class).hasMessage("INVALID_OUTPUT").hasNoCause();
            }
            server.removeContext("/anthropic/v1/messages");
            requests.set(0);
        }
    }

    @Test
    void loopbackFactoryAcceptsOnlyBareLoopbackOrigins() {
        for (String origin : java.util.List.of(
                "https://127.0.0.1:443", "http://localhost:8080", "http://127.0.0.1",
                "http://127.0.0.1:0", "http://127.0.0.1:8080/other", "http://user@127.0.0.1:8080",
                "http://127.0.0.1:8080?query", "http://127.0.0.1:8080#fragment")) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                            DeepSeekTaskProvider.forLoopback("fixture-key", "deepseek-v4-pro", templates,
                                    URI.create(origin)))
                    .as(origin)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Expected a loopback fixture endpoint");
        }
    }

    @Test
    void blankKeyCannotConstructTheAdapter() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        new DeepSeekTaskProvider(" ", "deepseek-v4-pro", templates))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("MODEL_UNAVAILABLE");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "null",
            "{\"content\":[{\"type\":\"text\",\"text\":\"{}\"}],\"stop_reason\":\"end_turn\","
                    + "\"usage\":{\"input_tokens\":0,\"output_tokens\":0}}"})
    void completePayloadRequiresAValidProviderEnvelope(String envelope) throws IOException {
        server.createContext("/anthropic/v1/messages", req -> {
            capture(req);
            respond(req, 200, envelope);
        });
        try (var provider = provider()) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                            provider.complete("extract_job", "synthetic input", Duration.ofSeconds(5)))
                    .isInstanceOf(TaskProvider.Failure.class).hasMessage("INVALID_OUTPUT").hasNoCause();
        }
        assertThat(requests).hasValue(1);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "503,0,TRANSIENT_HTTP", "429,2,RATE_LIMITED", "408,0,TIMEOUT", "504,0,TIMEOUT",
            "302,0,PROVIDER_REJECTED", "401,0,PROVIDER_REJECTED", "400,0,PROVIDER_REJECTED"})
    void failedHttpResponseCannotTriggerAnSdkResend(int code, int retrySeconds, String error) throws IOException {
        server.createContext("/anthropic/v1/messages", req -> {
            capture(req);
            req.getResponseHeaders().set("Retry-After", String.valueOf(retrySeconds));
            req.getResponseHeaders().set("Location", "/redirected");
            respond(req, code, "{\"error\":{\"type\":\"fixture\",\"message\":\"private-body-sentinel\"}}");
        });
        server.createContext("/redirected", req -> {
            capture(req);
            respond(req, 200, message("end_turn", "{}"));
        });
        try (var provider = provider()) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                            provider.complete("map_requirements", "synthetic input", Duration.ofSeconds(5)))
                    .isInstanceOf(TaskProvider.Failure.class).hasMessage(error).hasNoCause()
                    .satisfies(failure -> {
                        if (code == 429) {
                            assertThat(((TaskProvider.Failure) failure).retryAfter).isEqualTo(Duration.ofSeconds(2));
                        }
                        assertThat(failure.toString())
                                .doesNotContain("private-body-sentinel", "fixture-key", "synthetic input");
                    });
        }
        assertThat(requests).hasValue(1);
    }

    @Test
    void rateLimitRetryAfterDateIsMapped() throws IOException {
        String date = java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME.format(
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC).plusSeconds(90));
        server.createContext("/anthropic/v1/messages", req -> {
            capture(req);
            req.getResponseHeaders().set("Retry-After", date);
            respond(req, 429, "{}");
        });
        try (var provider = provider()) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                            provider.complete("extract_job", "synthetic input", Duration.ofSeconds(5)))
                    .isInstanceOf(TaskProvider.Failure.class).hasMessage("RATE_LIMITED").hasNoCause()
                    .satisfies(failure -> assertThat(((TaskProvider.Failure) failure).retryAfter)
                            .isBetween(Duration.ofSeconds(80), Duration.ofSeconds(92)));
        }
        assertThat(requests).hasValue(1);
    }

    @Test
    void interruptedRequestStopsBeforeAnySend() {
        Thread.currentThread().interrupt();
        try (var provider = provider()) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                            provider.complete("extract_job", "synthetic input", Duration.ofSeconds(5)))
                    .isInstanceOf(TaskProvider.Failure.class).hasMessage("CANCELLED").hasNoCause();
        } finally {
            Thread.interrupted();
        }
        assertThat(requests).hasValue(0);
    }

    @Test
    void deadlineIncludesAStalledResponseBody() throws IOException {
        var release = new java.util.concurrent.CountDownLatch(1);
        server.createContext("/anthropic/v1/messages", req -> {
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

    private DeepSeekTaskProvider provider() {
        return DeepSeekTaskProvider.forLoopback("fixture-key", "deepseek-v4-pro", templates,
                URI.create("http://127.0.0.1:" + server.getAddress().getPort()));
    }

    private void capture(HttpExchange req) throws IOException {
        requests.incrementAndGet();
        try (var body = req.getRequestBody()) {
            captured.set(new Captured(req.getRequestURI().getRawPath(), req.getRequestMethod(),
                    req.getRequestHeaders().getFirst("x-api-key"),
                    req.getRequestHeaders().getFirst("authorization"),
                    new String(body.readAllBytes(), StandardCharsets.UTF_8)));
        }
    }

    private static void respond(HttpExchange req, int code, String body) throws IOException {
        var bytes = body.getBytes(StandardCharsets.UTF_8);
        req.getResponseHeaders().set("Content-Type", "application/json");
        req.sendResponseHeaders(code, bytes.length);
        try (req; var output = req.getResponseBody()) { output.write(bytes); }
    }

    private static String message(String stopReason, String text) {
        String stop = stopReason == null ? "null" : "\"" + stopReason + "\"";
        return """
                {"id":"msg_fixture","type":"message","model":"deepseek-v4-pro","role":"assistant",
                 "content":[{"type":"text","text":"%s"}],"stop_reason":%s,"stop_sequence":null,
                 "usage":{"input_tokens":12,"output_tokens":8}}
                """.formatted(text.replace("\\", "\\\\").replace("\"", "\\\""), stop);
    }

    private static String messageWithContent(String content) {
        return """
                {"id":"msg_fixture","type":"message","model":"deepseek-v4-pro","role":"assistant",
                 "content":%s,"stop_reason":"end_turn","stop_sequence":null,
                 "usage":{"input_tokens":12,"output_tokens":8}}
                """.formatted(content);
    }

    private static String messageWithUsage(String stopReason, String usage) {
        return """
                {"id":"msg_fixture","type":"message","model":"deepseek-v4-pro","role":"assistant",
                 "content":[{"type":"text","text":"{}"}],"stop_reason":"%s","stop_sequence":null,
                 "usage":%s}
                """.formatted(stopReason, usage);
    }

    private record Captured(String path, String method, String key, String authorization, String body) {}
}
