package com.nextora.workspace.llm;

import java.time.Duration;

/** Internal transport seam: one bounded provider request; the gateway owns all retries. */
public interface TaskProvider {
    record ProviderReply(String text, Integer inputTokens, Integer outputTokens) {
        @Override public String toString() { return "ProviderReply[redacted]"; }
    }

    enum ErrorKind {
        INVALID_OUTPUT(true), TIMEOUT(true), CONNECTION(true), RATE_LIMITED(true), TRANSIENT_HTTP(true),
        REFUSAL(false), TRUNCATED(false), PROVIDER_REJECTED(false), CANCELLED(false);

        final boolean retryable;
        ErrorKind(boolean retryable) { this.retryable = retryable; }
    }

    final class Failure extends RuntimeException {
        final ErrorKind kind;
        final Duration retryAfter;
        final Integer inputTokens;
        final Integer outputTokens;

        Failure(ErrorKind kind, Duration retryAfter, Integer inputTokens, Integer outputTokens) {
            super(kind.name());
            this.kind = kind;
            this.retryAfter = retryAfter;
            this.inputTokens = inputTokens;
            this.outputTokens = outputTokens;
        }

        Failure(ErrorKind kind) { this(kind, Duration.ZERO, null, null); }
    }

    ProviderReply complete(String purpose, String input, Duration timeout);
}
