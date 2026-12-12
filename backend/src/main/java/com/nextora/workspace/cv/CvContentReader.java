package com.nextora.workspace.cv;

import com.nextora.workspace.common.api.RequestFailure;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/** Separate in-flight file leases from response buffers, so a slow client never holds a file open. */
final class CvContentReader {
    private final CvFileStore files;
    private final Semaphore readers = new Semaphore(4);
    private final Semaphore buffers = new Semaphore(4);
    private final ConcurrentHashMap<UUID, Integer> active = new ConcurrentHashMap<>();

    CvContentReader(CvFileStore files) { this.files = files; }

    // Called under the owner gate before releasing the availability snapshot.
    CvRepository.FileRef admit(CvRepository.FileRef ref) {
        if (!readers.tryAcquire()) throw busy();
        active.merge(ref.key(), 1, Integer::sum);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) releaseRead(ref.key());
            }
        });
        return ref;
    }

    boolean reading(UUID key) { return active.containsKey(key); }

    Download read(UUID owner, Supplier<CvRepository.FileRef> admit) {
        if (!buffers.tryAcquire()) throw busy();
        try {
            var ref = admit.get();
            var result = new CompletableFuture<byte[]>();
            Thread worker;
            try {
                worker = Thread.startVirtualThread(() -> {
                    try {
                        byte[] bytes = files.read(owner, ref.epoch(), ref.key());
                        releaseRead(ref.key());
                        result.complete(bytes);
                    } catch (IOException | RuntimeException e) {
                        releaseRead(ref.key());
                        result.completeExceptionally(e);
                    }
                });
            } catch (RuntimeException e) {
                releaseRead(ref.key());
                throw e;
            }
            try {
                return new Download(ref, result.get(5, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                worker.interrupt();
                Thread.currentThread().interrupt();
                throw CvService.storageUnavailable();
            } catch (TimeoutException e) {
                worker.interrupt();
                throw CvService.storageUnavailable();
            } catch (ExecutionException e) {
                throw CvService.storageUnavailable();
            }
        } catch (RuntimeException e) {
            buffers.release();
            throw e;
        }
    }

    private void releaseRead(UUID key) {
        active.computeIfPresent(key, (id, count) -> count == 1 ? null : count - 1);
        readers.release();
    }

    private static RequestFailure busy() { return new RequestFailure(HttpStatus.SERVICE_UNAVAILABLE, "CV_BUSY"); }

    final class Download implements AutoCloseable {
        final CvRepository.FileRef ref;
        final byte[] bytes;
        private boolean closed;

        Download(CvRepository.FileRef ref, byte[] bytes) { this.ref = ref; this.bytes = bytes; }

        @Override public void close() {
            if (!closed) {
                closed = true;
                buffers.release();
            }
        }
    }
}
