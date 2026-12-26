package com.nextora.workspace.cv;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** One admitted export. Closing or cancelling it prevents new file reads for this snapshot. */
public final class CvExportSnapshot implements AutoCloseable {
    record ExpectedFile(UUID key, long epoch) {}

    private final UUID owner;
    private final long generation;
    private final List<CvExportMetadata> versions;
    private final Map<UUID, ExpectedFile> files;
    private final Runnable release;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();

    CvExportSnapshot(
            UUID owner,
            long generation,
            List<CvExportMetadata> versions,
            Map<UUID, ExpectedFile> files,
            Runnable release) {
        this.owner = owner;
        this.generation = generation;
        this.versions = List.copyOf(versions);
        this.files = Map.copyOf(files);
        this.release = release;
    }

    public List<CvExportMetadata> versions() {
        return versions;
    }

    public boolean isOpen() {
        return !closed.get() && !cancelled.get();
    }

    UUID owner() {
        return owner;
    }

    long generation() {
        return generation;
    }

    ExpectedFile expected(UUID cvVersionId) {
        return files.get(cvVersionId);
    }

    boolean contains(UUID cvVersionId) {
        return files.containsKey(cvVersionId);
    }

    void cancel() {
        cancelled.set(true);
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            release.run();
        }
    }
}
