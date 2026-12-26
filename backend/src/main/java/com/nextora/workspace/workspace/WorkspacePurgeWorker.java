package com.nextora.workspace.workspace;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import jakarta.annotation.PreDestroy;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Durable pending state is the work queue; wakeups are only hints. */
@Component
@ConditionalOnProperty(name = "nextora.workspace.purge-scheduler", havingValue = "true", matchIfMissing = true)
class WorkspacePurgeWorker {
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("workspace-purge").daemon().factory());
    private final AtomicBoolean queued = new AtomicBoolean();
    private final CurrentUser currentUser;
    private final OwnerWorkGate gate;
    private final WorkspacePurgeService purge;

    WorkspacePurgeWorker(CurrentUser currentUser, OwnerWorkGate gate, WorkspacePurgeService purge) {
        this.currentUser = currentUser;
        this.gate = gate;
        this.purge = purge;
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        scheduler.scheduleWithFixedDelay(this::scan, 0, 2, TimeUnit.SECONDS);
    }

    @EventListener(WorkspacePurgeService.DeletionAccepted.class)
    void wake() {
        if (!queued.compareAndSet(false, true)) return;
        try {
            scheduler.execute(() -> {
                try {
                    scan();
                } finally {
                    queued.set(false);
                }
            });
        } catch (RejectedExecutionException ignored) {
            queued.set(false);
        }
    }

    void scan() {
        try {
            OwnerWorkGate.WorkspaceState state = gate.state();
            if (state.purgePending()) {
                purge.runPendingPurge(currentUser.userId(), state.generation());
            }
        } catch (RuntimeException e) {
            LoggerFactory.getLogger(WorkspacePurgeWorker.class).debug("WORKSPACE_PURGE_SCAN_RETRY_NEEDED");
        }
    }

    @PreDestroy
    void stop() {
        scheduler.shutdownNow();
        try {
            scheduler.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
