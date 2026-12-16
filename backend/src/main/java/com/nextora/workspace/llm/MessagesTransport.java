package com.nextora.workspace.llm;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.LogLevel;
import com.anthropic.core.RequestOptions;
import com.anthropic.core.http.HttpRequestBody;
import com.anthropic.core.http.Interceptor;
import com.anthropic.errors.AnthropicInvalidDataException;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.StopReason;

import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.Proxy;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/** Shared hardened SDK transport for one Messages request. Retries and task validation stay in the gateway. */
final class MessagesTransport implements AutoCloseable {
    private final AnthropicClient client;

    MessagesTransport(String key, URI base) {
        if (key.isBlank()) throw new IllegalStateException("MODEL_UNAVAILABLE");
        client = AnthropicOkHttpClient.builder().baseUrl(base.toString()).apiKey(key).proxy(Proxy.NO_PROXY)
                .logLevel(LogLevel.OFF).openTelemetry(false).maxRetries(0)
                // OkHttp can still follow 503 Retry-After: 0 or 421 for repeatable bodies.
                .addInterceptor(Interceptor.syncOnly((next, request, options) -> next.execute(
                        request.toBuilder().body(new OneShotBody(request.body().orElseThrow())).build(), options)))
                .build();
    }

    static boolean isLoopbackOrigin(URI base) {
        return "http".equals(base.getScheme()) && "127.0.0.1".equals(base.getHost()) && base.getPort() > 0
                && base.getRawUserInfo() == null && base.getRawPath().isEmpty()
                && base.getRawQuery() == null && base.getRawFragment() == null;
    }

    static TaskProvider.ErrorKind stopError(StopReason stop) {
        return StopReason.REFUSAL.equals(stop) ? TaskProvider.ErrorKind.REFUSAL
                : StopReason.MAX_TOKENS.equals(stop) ? TaskProvider.ErrorKind.TRUNCATED
                : !StopReason.END_TURN.equals(stop) ? TaskProvider.ErrorKind.INVALID_OUTPUT : null;
    }

    Message send(MessageCreateParams params, Duration timeout) {
        var options = RequestOptions.builder().timeout(timeout).followRedirects(false).build();
        if (Thread.currentThread().isInterrupted()) throw new TaskProvider.Failure(TaskProvider.ErrorKind.CANCELLED);
        try {
            var reply = client.messages().create(params, options);
            reply.validate();
            return reply;
        } catch (AnthropicServiceException e) {
            int status = e.statusCode();
            var kind = switch (status) {
                case 408, 504 -> TaskProvider.ErrorKind.TIMEOUT;
                case 429 -> TaskProvider.ErrorKind.RATE_LIMITED;
                default -> status >= 500 ? TaskProvider.ErrorKind.TRANSIENT_HTTP : TaskProvider.ErrorKind.PROVIDER_REJECTED;
            };
            throw new TaskProvider.Failure(kind, retryAfter(e), null, null);
        } catch (AnthropicIoException e) {
            throw new TaskProvider.Failure(ioFailure(e, TaskProvider.ErrorKind.CONNECTION));
        } catch (AnthropicInvalidDataException | IllegalStateException | NullPointerException | ArithmeticException e) {
            throw new TaskProvider.Failure(TaskProvider.ErrorKind.INVALID_OUTPUT);
        }
    }

    private static TaskProvider.ErrorKind ioFailure(Throwable error, TaskProvider.ErrorKind fallback) {
        if (Thread.currentThread().isInterrupted()) return TaskProvider.ErrorKind.CANCELLED;
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof InterruptedIOException) return TaskProvider.ErrorKind.TIMEOUT;
            if (cause instanceof java.io.IOException && !(cause instanceof com.fasterxml.jackson.core.JacksonException)) {
                return TaskProvider.ErrorKind.CONNECTION;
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
