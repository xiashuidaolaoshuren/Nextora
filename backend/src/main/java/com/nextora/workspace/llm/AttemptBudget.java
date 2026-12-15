package com.nextora.workspace.llm;

import java.time.Duration;
import java.util.function.LongSupplier;

/** One monotonic deadline across preparation, waits and at most three provider attempts. */
final class AttemptBudget {
    static final int MAX_ATTEMPTS = 3;
    private static final Duration ACTION_LIMIT = Duration.ofSeconds(120);
    private static final Duration ATTEMPT_LIMIT = Duration.ofSeconds(60);
    private final long deadline;
    private final LongSupplier nanoTime;
    private final Waiter waiter;

    AttemptBudget(LongSupplier nanoTime, Waiter waiter) {
        this.nanoTime = nanoTime;
        this.waiter = waiter;
        this.deadline = nanoTime.getAsLong() + ACTION_LIMIT.toNanos();
    }

    Duration timeout() {
        long remainingMs = (deadline - nanoTime.getAsLong()) / 1_000_000;
        return Duration.ofMillis(Math.clamp(remainingMs, 0, ATTEMPT_LIMIT.toMillis()));
    }

    boolean awaitRetry(int ordinal, TaskProvider.Failure failure) {
        if (ordinal >= MAX_ATTEMPTS || !failure.kind.retryable || Thread.currentThread().isInterrupted()) return false;
        var wait = Duration.ofMillis(100L * ordinal);
        if (failure.retryAfter.compareTo(wait) > 0) wait = failure.retryAfter;
        if (wait.compareTo(Duration.ofNanos(deadline - nanoTime.getAsLong())) >= 0) return false;
        try {
            waiter.pause(wait);
            return !timeout().isZero();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @FunctionalInterface
    interface Waiter {
        void pause(Duration wait) throws InterruptedException;
    }
}
