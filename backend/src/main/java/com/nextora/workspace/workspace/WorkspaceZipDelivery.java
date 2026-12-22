package com.nextora.workspace.workspace;

import com.nextora.workspace.cv.CvExportMetadata;
import com.nextora.workspace.cv.CvService;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Bounded, non-blocking delivery of a prepared export without staging it on disk. */
@Component
class WorkspaceZipDelivery {
    private final CvService cvs;
    private final Duration timeout;
    private final ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("workspace-zip-deadline").daemon().factory());

    WorkspaceZipDelivery(CvService cvs, @Value("${nextora.export.timeout:60s}") Duration timeout) {
        this.cvs = cvs;
        this.timeout = timeout;
    }

    StreamingResponseBody body(
            WorkspaceExportService.PreparedExport prepared,
            HttpServletRequest request,
            HttpServletResponse response) {
        return output -> deliver(prepared, request, response);
    }

    private void deliver(
            WorkspaceExportService.PreparedExport prepared,
            HttpServletRequest request,
            HttpServletResponse response) {
        long deadlineNanos = System.nanoTime() + timeout.toNanos();
        CountDownLatch done = new CountDownLatch(1);
        Exchange exchange = new Exchange(request, response, prepared, deadlineNanos, done);
        ScheduledFuture<?> timer = watchdog.schedule(exchange::expire, timeout.toNanos(), TimeUnit.NANOSECONDS);
        try {
            exchange.begin();
            if (!done.await(timeout.toMillis() + 5_000, TimeUnit.MILLISECONDS)) {
                exchange.expire();
                done.await(1, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            exchange.fail();
            Thread.currentThread().interrupt();
        } finally {
            timer.cancel(false);
            exchange.cleanup();
        }
    }

    @PreDestroy
    void stop() {
        watchdog.shutdownNow();
    }

    private final class Exchange {
        private static final int CHUNK_SIZE = 8 * 1024;
        private static final int END_KIND = 1;
        private static final int ABORT_KIND = 2;
        private final HttpServletRequest request;
        private final HttpServletResponse response;
        private final WorkspaceExportService.PreparedExport prepared;
        private final long deadlineNanos;
        private final CountDownLatch done;
        private final BlockingQueue<Chunk> queue = new ArrayBlockingQueue<>(4);
        private final AtomicBoolean aborted = new AtomicBoolean();
        private final AtomicBoolean completed = new AtomicBoolean();
        private final AtomicBoolean draining = new AtomicBoolean();
        private final AtomicBoolean wakeScheduled = new AtomicBoolean();
        private volatile Thread producer;
        private volatile ServletOutputStream output;

        private Exchange(
                HttpServletRequest request,
                HttpServletResponse response,
                WorkspaceExportService.PreparedExport prepared,
                long deadlineNanos,
                CountDownLatch done) {
            this.request = request;
            this.response = response;
            this.prepared = prepared;
            this.deadlineNanos = deadlineNanos;
            this.done = done;
        }

        void begin() {
            try {
                output = response.getOutputStream();
                output.setWriteListener(new WriteListener() {
                    @Override public void onWritePossible() throws IOException {
                        drainThrowing();
                    }
                    @Override public void onError(Throwable throwable) {
                        fail();
                    }
                });
            } catch (IOException | RuntimeException e) {
                fail();
                return;
            }
            Thread.ofVirtual().name("workspace-zip-" + prepared.owner()).start(this::produce);
        }

        private void produce() {
            producer = Thread.currentThread();
            try {
                ChunkOutputStream sink = new ChunkOutputStream();
                ZipOutputStream zip = new ZipOutputStream(sink, StandardCharsets.UTF_8);
                for (WorkspaceExportService.Entry entry : prepared.entries()) {
                    checkCanContinue();
                    zip.putNextEntry(new ZipEntry(entry.name()));
                    zip.write(entry.bytes());
                    zip.closeEntry();
                }
                for (CvExportMetadata version : prepared.cvSnapshot().versions()) {
                    if (version.fileEntry() == null) continue;
                    checkCanContinue();
                    long remaining = deadlineNanos - System.nanoTime();
                    if (remaining <= 0) throw new ExportStopped();
                    Duration wait = Duration.ofNanos(Math.min(Duration.ofSeconds(5).toNanos(), remaining));
                    byte[] bytes = cvs.readExportFile(prepared.cvSnapshot(), version.id(), wait);
                    checkCanContinue();
                    zip.putNextEntry(new ZipEntry(version.fileEntry()));
                    zip.write(bytes);
                    zip.closeEntry();
                }
                zip.finish();
                zip.close();
                sink.finish();
                checkCanContinue();
                enqueue(Chunk.END);
            } catch (Throwable failure) {
                if (!completed.get()) {
                    aborted.set(true);
                    queue.clear();
                    queue.offer(Chunk.ABORT);
                    wake();
                }
            } finally {
                prepared.cvSnapshot().close();
            }
        }

        private void checkCanContinue() throws IOException {
            if (aborted.get() || completed.get() || !prepared.cvSnapshot().isOpen()) throw new ExportStopped();
            if (System.nanoTime() >= deadlineNanos) throw new ExportStopped();
            if (Thread.currentThread().isInterrupted()) throw new ExportStopped();
        }

        private void enqueue(Chunk chunk) throws IOException {
            try {
                while (!queue.offer(chunk, 50, TimeUnit.MILLISECONDS)) {
                    checkCanContinue();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ExportStopped();
            }
            wake();
        }

        private void wake() {
            if (completed.get() || !wakeScheduled.compareAndSet(false, true)) return;
            try {
                AsyncContext async = request.getAsyncContext();
                if (async == null) {
                    wakeScheduled.set(false);
                    return;
                }
                async.start(() -> {
                    wakeScheduled.set(false);
                    try {
                        drainThrowing();
                    } catch (IOException | RuntimeException e) {
                        fail();
                    }
                });
            } catch (IllegalStateException e) {
                wakeScheduled.set(false);
            }
        }

        private void drainThrowing() throws IOException {
            if (completed.get() || aborted.get()) {
                if (aborted.get() && !completed.get()) fail();
                return;
            }
            if (!draining.compareAndSet(false, true)) return;
            try {
                ServletOutputStream out = output;
                if (out == null || !out.isReady()) return;
                while (!completed.get() && !aborted.get()) {
                    if (System.nanoTime() >= deadlineNanos) {
                        expire();
                        return;
                    }
                    Chunk chunk = queue.peek();
                    if (chunk == null) return;
                    if (chunk.kind == END_KIND) {
                        queue.poll();
                        succeed();
                        return;
                    }
                    if (chunk.kind == ABORT_KIND) {
                        queue.poll();
                        fail();
                        return;
                    }
                    out.write(chunk.bytes, 0, chunk.length);
                    queue.poll();
                    if (!out.isReady()) return;
                }
            } finally {
                draining.set(false);
            }
        }

        private void succeed() {
            if (!completed.compareAndSet(false, true)) return;
            cleanup();
            done.countDown();
        }

        void expire() {
            if (completed.get()) return;
            aborted.set(true);
            fail();
        }

        void fail() {
            if (!completed.compareAndSet(false, true)) return;
            aborted.set(true);
            cleanup();
            try {
                if (!response.isCommitted()) {
                    ServletOutputStream out = output;
                    response.reset();
                    response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
                    response.setContentType("application/problem+json");
                    response.setHeader(org.springframework.http.HttpHeaders.CACHE_CONTROL, "no-store");
                    byte[] problem = ("{\"type\":\"about:blank\",\"title\":\"Service Unavailable\",\"status\":503,"
                            + "\"code\":\"EXPORT_UNAVAILABLE\"}").getBytes(StandardCharsets.UTF_8);
                    response.setContentLength(problem.length);
                    if (out != null && out.isReady()) out.write(problem);
                }
            } catch (IOException | RuntimeException ignored) {
                // The connection is already failing; cleanup and release still happen below.
            }
            done.countDown();
        }

        void cleanup() {
            aborted.set(true);
            queue.clear();
            prepared.cvSnapshot().close();
            Thread running = producer;
            if (running != null && running != Thread.currentThread()) running.interrupt();
        }

        private final class ChunkOutputStream extends OutputStream {
            private final byte[] buffer = new byte[CHUNK_SIZE];
            private int count;

            @Override
            public void write(int value) throws IOException {
                checkCanContinue();
                if (count == buffer.length) flushChunk();
                buffer[count++] = (byte) value;
            }

            @Override
            public void write(byte[] source, int offset, int length) throws IOException {
                checkCanContinue();
                while (length > 0) {
                    if (count == 0 && length >= buffer.length) {
                        enqueue(new Chunk(java.util.Arrays.copyOfRange(source, offset, offset + buffer.length)));
                        offset += buffer.length;
                        length -= buffer.length;
                        continue;
                    }
                    int copy = Math.min(length, buffer.length - count);
                    System.arraycopy(source, offset, buffer, count, copy);
                    count += copy;
                    offset += copy;
                    length -= copy;
                    if (count == buffer.length) flushChunk();
                }
            }

            private void flushChunk() throws IOException {
                if (count == 0) return;
                enqueue(new Chunk(java.util.Arrays.copyOf(buffer, count)));
                count = 0;
            }

            void finish() throws IOException {
                flushChunk();
            }

            @Override
            public void close() throws IOException {
                flushChunk();
            }
        }
    }

    private static final class ExportStopped extends IOException {
        ExportStopped() {
            super("Export stopped");
        }
    }

    private static final class Chunk {
        static final int DATA = 0;
        static final int END_KIND = 1;
        static final int ABORT_KIND = 2;
        static final Chunk END = new Chunk(END_KIND);
        static final Chunk ABORT = new Chunk(ABORT_KIND);
        final int kind;
        final byte[] bytes;
        final int length;

        Chunk(byte[] bytes) {
            this.kind = DATA;
            this.bytes = bytes;
            this.length = bytes.length;
        }

        private Chunk(int kind) {
            this.kind = kind;
            this.bytes = null;
            this.length = 0;
        }
    }
}
