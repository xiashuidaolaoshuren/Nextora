package com.nextora.workspace.cv;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import jakarta.annotation.PreDestroy;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** A wake-up is only a hint. Pending rows are the durable work queue. */
@Component
class CvCleanupWorker {
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("cv-cleanup").daemon().factory());
    private final AtomicBoolean queued = new AtomicBoolean();
    private final CurrentUser currentUser;
    private final CvRepository repository;
    private final CvDeletionService deletion;
    private final CvService cvs;
    private final OwnerWorkGate gate;
    private UUID cursor;

    CvCleanupWorker(CurrentUser currentUser, CvRepository repository, CvDeletionService deletion, CvService cvs,
                    OwnerWorkGate gate) {
        this.currentUser = currentUser;
        this.repository = repository;
        this.deletion = deletion;
        this.cvs = cvs;
        this.gate = gate;
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        scheduler.scheduleWithFixedDelay(this::scan, 0, 2, TimeUnit.SECONDS);
    }

    @EventListener(CvDeletionService.DeletionAccepted.class)
    void wake() {
        if (!queued.compareAndSet(false, true)) return;
        try {
            scheduler.execute(() -> {
                try { scan(); }
                finally { queued.set(false); }
            });
        } catch (RejectedExecutionException ignored) {
            queued.set(false); // Shutdown; the next startup will recover the pending row.
        }
    }

    void scan() {
        try {
            if (gate.state().purgePending()) return;
        } catch (RuntimeException e) {
            return;
        }
        try {
            cvs.retryParserCleanup();
        } catch (RuntimeException e) {
            LoggerFactory.getLogger(CvCleanupWorker.class).debug("CV_PARSER_CLEANUP_RETRY_NEEDED");
        }
        try {
            var ids = repository.pendingAfter(currentUser.userId(), cursor);
            for (UUID id : ids) {
                if (Thread.currentThread().isInterrupted()) return;
                deletion.cleanPending(id);
                cursor = id;
            }
            if (ids.size() < 16) cursor = null;
        } catch (RuntimeException e) {
            LoggerFactory.getLogger(CvCleanupWorker.class).debug("CV_CLEANUP_SCAN_RETRY_NEEDED");
        }
    }

    @PreDestroy
    void stop() {
        scheduler.shutdownNow();
        try { scheduler.awaitTermination(5, TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
