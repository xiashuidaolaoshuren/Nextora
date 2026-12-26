package com.nextora.workspace.cv;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/** In-process file writers that a workspace purge must let finish or abandon before sweeping. */
final class CvFileActivity {

    record Key(UUID owner, long epoch) {}

    private final ConcurrentHashMap<Key, Integer> writers = new ConcurrentHashMap<>();

    Lease begin(UUID owner, long epoch) {
        Key key = new Key(owner, epoch);
        writers.merge(key, 1, Integer::sum);
        Lease lease = new Lease(key);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) lease.close();
                }
            });
        }
        return lease;
    }

    boolean writing(UUID owner, long epoch) {
        return writers.containsKey(new Key(owner, epoch));
    }

    boolean writing(UUID owner) {
        return writers.keySet().stream().anyMatch(key -> key.owner().equals(owner));
    }

    final class Lease implements AutoCloseable {
        private final Key key;
        private final AtomicBoolean released = new AtomicBoolean();

        private Lease(Key key) {
            this.key = key;
        }

        long epoch() {
            return key.epoch();
        }

        @Override
        public void close() {
            if (released.compareAndSet(false, true)) {
                writers.computeIfPresent(key, (ignored, count) -> count == 1 ? null : count - 1);
            }
        }
    }
}
