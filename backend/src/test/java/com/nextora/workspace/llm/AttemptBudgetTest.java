package com.nextora.workspace.llm;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class AttemptBudgetTest {
    @Test
    void capsTimeoutAndWaitsAtOneMonotonicDeadline() {
        var now = new AtomicLong(1_000);
        var budget = new AttemptBudget(now::get, duration -> now.addAndGet(duration.toNanos()));
        assertThat(budget.timeout()).isEqualTo(Duration.ofSeconds(60));
        now.addAndGet(Duration.ofSeconds(85).toNanos());
        assertThat(budget.timeout()).isEqualTo(Duration.ofSeconds(35));
        assertThat(budget.awaitRetry(1, new TaskProvider.Failure(TaskProvider.ErrorKind.RATE_LIMITED,
                Duration.ofSeconds(30), null, null))).isTrue();
        assertThat(budget.timeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(budget.awaitRetry(2, new TaskProvider.Failure(TaskProvider.ErrorKind.RATE_LIMITED,
                Duration.ofSeconds(5), null, null))).isFalse();
        assertThat(budget.awaitRetry(3, new TaskProvider.Failure(TaskProvider.ErrorKind.TIMEOUT))).isFalse();
        now.addAndGet(Duration.ofSeconds(5).toNanos());
        assertThat(budget.timeout()).isZero();
    }
}
