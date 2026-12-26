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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/** Keeps file reads, deletion leases and response buffers separate so a stalled read cannot block cleanup. */
final class CvContentReader {
    private final CvFileStore files;
    private final Semaphore readers = new Semaphore(4);
    private final Semaphore buffers = new Semaphore(4);
    private final ConcurrentHashMap<ReadKey, Integer> active = new ConcurrentHashMap<>();

    record ReadKey(UUID owner, long epoch, UUID key) {}

    CvContentReader(CvFileStore files) { this.files = files; }

    /** One admitted read. Its deletion lease ends when the bounded wait ends, not when the worker exits. */
    record Admission(CvRepository.FileRef ref, Lease lease) {}

    // Called under the owner gate before releasing the availability snapshot.
    Admission admit(UUID owner, CvRepository.FileRef ref) {
        if (!readers.tryAcquire()) throw busy();
        ReadKey key = new ReadKey(owner, ref.epoch(), ref.key());
        active.merge(key, 1, Integer::sum);
        var lease = new Lease(key);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    lease.release();
                    readers.release();
                }
            }
        });
        return new Admission(ref, lease);
    }

    boolean reading(UUID owner, long epoch, UUID key) {
        return active.containsKey(new ReadKey(owner, epoch, key));
    }

    boolean activeForOwner(UUID owner) {
        return active.keySet().stream().anyMatch(key -> key.owner().equals(owner));
    }

    Download read(UUID owner, Supplier<Admission> admit) {
        return read(owner, admit, java.time.Duration.ofSeconds(5));
    }

    Download read(UUID owner, Supplier<Admission> admit, java.time.Duration wait) {
        if (!buffers.tryAcquire()) throw busy();
        long waitNanos = wait.toNanos();
        try {
            var admission = admit.get();
            var ref = admission.ref();
            var lease = admission.lease();
            var result = new CompletableFuture<byte[]>();
            Thread worker;
            try {
                worker = Thread.startVirtualThread(() -> {
                    try {
                        byte[] bytes = files.read(owner, ref.epoch(), ref.key());
                        result.complete(bytes);
                    } catch (IOException | RuntimeException e) {
                        result.completeExceptionally(e);
                    } finally {
                        readers.release();
                    }
                });
            } catch (RuntimeException e) {
                lease.release();
                readers.release();
                throw e;
            }
            try {
                byte[] bytes = result.get(Math.max(1L, waitNanos), TimeUnit.NANOSECONDS);
                return new Download(ref, bytes);
            } catch (InterruptedException e) {
                abandon(result);
                worker.interrupt();
                Thread.currentThread().interrupt();
                throw CvService.storageUnavailable();
            } catch (TimeoutException e) {
                abandon(result);
                worker.interrupt();
                throw CvService.storageUnavailable();
            } catch (ExecutionException e) {
                throw CvService.storageUnavailable();
            } finally {
                lease.release();
            }
        } catch (RuntimeException e) {
            buffers.release();
            throw e;
        }
    }

    // Detaches the worker from the response so late bytes are dropped instead of delivered.
    private static void abandon(CompletableFuture<byte[]> result) {
        result.complete(null);
    }

    private final class Lease {
        private final ReadKey key;
        private final AtomicBoolean released = new AtomicBoolean();

        private Lease(ReadKey key) { this.key = key; }

        void release() {
            if (released.compareAndSet(false, true)) {
                active.computeIfPresent(key, (id, count) -> count == 1 ? null : count - 1);
            }
        }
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
