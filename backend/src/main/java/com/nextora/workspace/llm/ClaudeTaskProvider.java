package com.nextora.workspace.llm;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.LogLevel;
import com.anthropic.core.RequestOptions;
import com.anthropic.core.http.HttpRequestBody;
import com.anthropic.core.http.Interceptor;
import com.anthropic.errors.AnthropicInvalidDataException;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.JsonOutputFormat;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StopReason;
import com.nextora.workspace.common.approval.ProviderDisclosure;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.Proxy;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;

@Component
@Lazy
final class ClaudeTaskProvider implements TaskProvider, AutoCloseable {
    private static final URI ANTHROPIC = URI.create("https://api.anthropic.com");
    private final AnthropicClient client;
    private final String model;
    private final TaskTemplates templates;
    private final JsonMapper json = JsonMapper.builder().build();

    @Autowired
    ClaudeTaskProvider(@Value("${ANTHROPIC_API_KEY:}") String key, ProviderDisclosure disclosure, TaskTemplates templates) {
        this(key, disclosure.model(), templates, ANTHROPIC);
    }

    static ClaudeTaskProvider forLoopback(String key, String model, TaskTemplates templates, URI base) {
        if (!"http".equals(base.getScheme()) || !"127.0.0.1".equals(base.getHost()) || base.getPort() <= 0
                || base.getRawUserInfo() != null || !base.getRawPath().isEmpty()
                || base.getRawQuery() != null || base.getRawFragment() != null) {
            throw new IllegalArgumentException("Expected a loopback fixture endpoint");
        }
        return new ClaudeTaskProvider(key, model, templates, base);
    }

    private ClaudeTaskProvider(String key, String model, TaskTemplates templates, URI base) {
        if (key.isBlank()) throw new IllegalStateException("MODEL_UNAVAILABLE");
        this.model = model;
        this.templates = templates;
        client = AnthropicOkHttpClient.builder().baseUrl(base.toString()).apiKey(key).proxy(Proxy.NO_PROXY)
                .logLevel(LogLevel.OFF).openTelemetry(false).maxRetries(0)
                // OkHttp can still follow 503 Retry-After: 0 or 421 for repeatable bodies.
                .addInterceptor(Interceptor.syncOnly((next, request, options) -> next.execute(
                        request.toBuilder().body(new OneShotBody(request.body().orElseThrow())).build(), options)))
                .build();
    }

    @Override
    public ProviderReply complete(String purpose, String input, Duration timeout) {
        var template = templates.forPurpose(purpose);
        Map<String, Object> properties = json.convertValue(template.schema(), new TypeReference<>() {});
        Map<String, JsonValue> schemaProperties = new HashMap<>();
        properties.forEach((key, value) -> schemaProperties.put(key, JsonValue.from(value)));
        var schema = JsonOutputFormat.Schema.builder().putAllAdditionalProperties(schemaProperties).build();
        var params = MessageCreateParams.builder().model(model).maxTokens(4096L)
                .system(template.system()).addUserMessage(input)
                .outputConfig(OutputConfig.builder().format(JsonOutputFormat.of(schema)).build()).build();
        var options = RequestOptions.builder().timeout(timeout).followRedirects(false).build();
        if (Thread.currentThread().isInterrupted()) throw new Failure(ErrorKind.CANCELLED);
        try {
            var reply = client.messages().create(params, options);
            reply.validate();
            var stop = reply.stopReason().orElse(null);
            int inputTokens = Math.toIntExact(reply.usage().inputTokens());
            int outputTokens = Math.toIntExact(reply.usage().outputTokens());
            var error = StopReason.REFUSAL.equals(stop) ? ErrorKind.REFUSAL
                    : StopReason.MAX_TOKENS.equals(stop) ? ErrorKind.TRUNCATED
                    : !StopReason.END_TURN.equals(stop) ? ErrorKind.INVALID_OUTPUT : null;
            if (error != null) throw new Failure(error, Duration.ZERO, inputTokens, outputTokens);
            String text = null;
            for (var block : reply.content()) {
                if (block.isThinking() || block.isRedactedThinking()) continue;
                if (!block.isText() || text != null) {
                    throw new Failure(ErrorKind.INVALID_OUTPUT, Duration.ZERO, inputTokens, outputTokens);
                }
                text = block.asText().text();
            }
            if (text == null) throw new Failure(ErrorKind.INVALID_OUTPUT, Duration.ZERO, inputTokens, outputTokens);
            return new ProviderReply(text, inputTokens, outputTokens);
        } catch (AnthropicServiceException e) {
            int status = e.statusCode();
            var kind = switch (status) {
                case 408, 504 -> ErrorKind.TIMEOUT;
                case 429 -> ErrorKind.RATE_LIMITED;
                default -> status >= 500 ? ErrorKind.TRANSIENT_HTTP : ErrorKind.PROVIDER_REJECTED;
            };
            throw new Failure(kind, retryAfter(e), null, null);
        } catch (AnthropicIoException e) {
            throw new Failure(ioFailure(e, ErrorKind.CONNECTION));
        } catch (AnthropicInvalidDataException | IllegalStateException | NullPointerException | ArithmeticException e) {
            throw new Failure(ErrorKind.INVALID_OUTPUT);
        }
    }

    private static ErrorKind ioFailure(Throwable error, ErrorKind fallback) {
        if (Thread.currentThread().isInterrupted()) return ErrorKind.CANCELLED;
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof InterruptedIOException) return ErrorKind.TIMEOUT;
            if (cause instanceof java.io.IOException && !(cause instanceof com.fasterxml.jackson.core.JacksonException)) {
                return ErrorKind.CONNECTION;
            }
        }
        return fallback;
    }

    private static Duration retryAfter(AnthropicServiceException failure) {
        var values = failure.headers().values("Retry-After");
        if (values.isEmpty()) return Duration.ZERO;
        String raw = values.getFirst().strip();
        try {
            if (raw.matches("[0-9]+")) {
                return Duration.ofSeconds(raw.length() > 9 ? 121 : Math.min(121, Long.parseLong(raw)));
            }
            var delay = Duration.between(Instant.now(), ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
            return delay.isNegative() ? Duration.ZERO : delay;
        } catch (DateTimeParseException e) {
            return Duration.ZERO;
        }
    }

    private record OneShotBody(HttpRequestBody delegate) implements HttpRequestBody {
        @Override public void writeTo(OutputStream stream) { delegate.writeTo(stream); }
        @Override public String contentType() { return delegate.contentType(); }
        @Override public long contentLength() { return delegate.contentLength(); }
        @Override public boolean repeatable() { return false; }
        @Override public void close() { delegate.close(); }
    }

    @Override
    public void close() { client.close(); }
}
