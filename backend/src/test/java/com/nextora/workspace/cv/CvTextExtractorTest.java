package com.nextora.workspace.cv;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CvTextExtractorTest {
    @TempDir Path temp;

    @Test
    void validatesActualDocumentTypeAgainstTheSuffix() throws Exception {
        Path unknown = Files.writeString(temp.resolve("unknown"), "not a PDF");
        Path pdf = Files.writeString(temp.resolve("pdf"), "%PDF-1.4\n");
        Path otherOle = Files.write(temp.resolve("ole"), new byte[]{
                (byte) 0xd0, (byte) 0xcf, 0x11, (byte) 0xe0, (byte) 0xa1, (byte) 0xb1, 0x1a, (byte) 0xe1});
        Path otherZip = zip("other-zip", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml");
        Path macro = zip("macro", "application/vnd.ms-word.document.macroEnabled.main+xml");
        assertThat(CvTextExtractor.detect(unknown, "pdf")).isNull();
        assertThat(CvTextExtractor.detect(pdf, "doc")).isNull();
        assertThat(CvTextExtractor.detect(pdf, "pdf")).isEqualTo(CvTextExtractor.Format.PDF);
        assertThat(CvTextExtractor.detect(otherOle, "doc")).isNull();
        assertThat(CvTextExtractor.detect(otherZip, "docx")).isNull();
        assertThat(CvTextExtractor.detect(macro, "docx")).isNull();
    }

    @Test
    void extractsTextFromRealPdfAndBothWordFormats() throws Exception {
        var extractor = new CvTextExtractor(temp);
        for (String suffix : new String[]{"pdf", "doc", "docx"}) {
            Path file = temp.resolve("fixture." + suffix);
            try (var in = getClass().getResourceAsStream("/cv/synthetic." + suffix)) {
                Files.copy(in, file);
            }
            var result = extractor.extract(file, suffix);
            assertThat(result.format()).isEqualTo(CvTextExtractor.Format.valueOf(suffix.toUpperCase(java.util.Locale.ROOT)));
            assertThat(result.text()).as(suffix).contains("Synthetic applicant", "香港繁體中文");
        }
    }

    @Test
    void keepsRecognizedPdfWithNoExtractableText() throws Exception {
        Path blank = temp.resolve("blank.pdf");
        try (var document = new org.apache.pdfbox.pdmodel.PDDocument()) {
            document.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            document.save(blank.toFile());
        }
        var result = new CvTextExtractor(temp.resolve("scratch")).extract(blank, "pdf");
        assertThat(result.format()).isEqualTo(CvTextExtractor.Format.PDF);
        assertThat(result.state()).isEqualTo("no_text");
    }

    @Test
    void classifiesByNonWhitespaceCodePointsWithoutRewritingText() {
        var format = CvTextExtractor.Format.PDF;
        assertThat(new CvTextExtractor.Extraction(format, "\n\t　").state()).isEqualTo("no_text");
        assertThat(new CvTextExtractor.Extraction(format, "繁").state()).isEqualTo("low_text");
        assertThat(new CvTextExtractor.Extraction(format, "𠮷 ".repeat(99)).state()).isEqualTo("low_text");
        String text = "𠮷 \n".repeat(100);
        var result = new CvTextExtractor.Extraction(format, text);
        assertThat(result.state()).isEqualTo("ready");
        assertThat(result.text()).isEqualTo(text);
    }

    @Test
    void workerReceivesAPrivateCopyInsteadOfTheStagedPath() throws Exception {
        Path scratch = temp.resolve("scratch");
        Path staged = Files.writeString(temp.resolve("upload.part"), "%PDF-1.4\nprivate");
        var observed = new java.util.concurrent.atomic.AtomicReference<Path>();
        var observedBytes = new java.util.concurrent.atomic.AtomicReference<String>();
        var extractor = new CvTextExtractor(scratch, java.time.Duration.ofSeconds(2)) {
            @Override java.util.List<String> command(Path file, String suffix, Path run, Path result) {
                observed.set(file);
                try {
                    observedBytes.set(Files.readString(file));
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
                return simulatedCommand(result, "parse");
            }
        };

        extractor.extract(staged, "pdf");

        assertThat(observed.get()).isNotEqualTo(staged.toAbsolutePath());
        assertThat(observed.get().toAbsolutePath().toString()).startsWith(scratch.toAbsolutePath().toString());
        assertThat(observedBytes.get()).isEqualTo("%PDF-1.4\nprivate");
        assertThat(scratch).isEmptyDirectory();
    }

    @Test
    void uncooperativeWorkerIsQuarantinedAfterGraceAndUploadFailsBoundedly() throws Exception {
        Path scratch = temp.resolve("scratch");
        Path staged = Files.writeString(temp.resolve("upload.part"), "%PDF-1.4\nprivate");
        var stuck = new StubbornProcess();
        var extractor = new CvTextExtractor(scratch, java.time.Duration.ofMillis(40), java.time.Duration.ofMillis(80)) {
            @Override Process launch(ProcessBuilder builder) {
                return stuck;
            }
        };
        var executor = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            var pending = executor.submit(() -> extractor.extract(staged, "pdf"));
            org.assertj.core.api.Assertions.assertThatThrownBy(
                            () -> pending.get(2, java.util.concurrent.TimeUnit.SECONDS))
                    .isInstanceOf(java.util.concurrent.ExecutionException.class)
                    .hasCauseInstanceOf(IOException.class);
            assertThat(stuck.destroyRequested).isTrue();
            assertThat(stuck.isAlive()).isTrue();
        } finally {
            stuck.release();
            executor.shutdownNow();
        }
    }

    @Test
    void interruptionDuringParseOrGraceIsRestoredAndFailsPromptly() throws Exception {
        for (int interruptAt : new int[]{1, 2}) {
            Path scratch = temp.resolve("scratch-" + interruptAt);
            Path staged = Files.writeString(temp.resolve("upload-" + interruptAt + ".part"), "%PDF-1.4\nprivate");
            var stuck = new InterruptingProcess(interruptAt);
            var extractor = new CvTextExtractor(scratch, java.time.Duration.ofMillis(40),
                    java.time.Duration.ofMillis(500)) {
                @Override Process launch(ProcessBuilder builder) {
                    return stuck;
                }
            };
            try {
                assertThatThrownBy(() -> extractor.extract(staged, "pdf"))
                        .isInstanceOf(IOException.class)
                        .hasMessageContaining("interrupted");
                assertThat(Thread.currentThread().isInterrupted()).as("interrupt flag at wait %s", interruptAt).isTrue();
                assertThat(stuck.destroyRequested).isTrue();
            } finally {
                Thread.interrupted();
                stuck.release();
            }
        }
    }

    private static class StubbornProcess extends Process {
        private final java.util.concurrent.atomic.AtomicBoolean alive = new java.util.concurrent.atomic.AtomicBoolean(true);
        private final java.util.concurrent.CompletableFuture<Process> exit = new java.util.concurrent.CompletableFuture<>();
        volatile boolean destroyRequested;

        @Override public java.io.OutputStream getOutputStream() { return java.io.OutputStream.nullOutputStream(); }
        @Override public java.io.InputStream getInputStream() { return java.io.InputStream.nullInputStream(); }
        @Override public java.io.InputStream getErrorStream() { return java.io.InputStream.nullInputStream(); }
        @Override public int waitFor() throws InterruptedException {
            while (alive.get()) Thread.sleep(10);
            return 1;
        }
        @Override public boolean waitFor(long timeout, java.util.concurrent.TimeUnit unit) throws InterruptedException {
            return !alive.get();
        }
        @Override public boolean waitFor(java.time.Duration timeout) throws InterruptedException {
            return !alive.get();
        }
        @Override public int exitValue() {
            if (alive.get()) throw new IllegalThreadStateException();
            return 1;
        }
        @Override public void destroy() {}
        @Override public Process destroyForcibly() {
            destroyRequested = true;
            return this;
        }
        @Override public boolean isAlive() { return alive.get(); }
        @Override public java.util.concurrent.CompletableFuture<Process> onExit() { return exit; }
        void release() {
            alive.set(false);
            exit.complete(this);
        }
    }

    @Test
    void lateExitingWorkerIsReapedAndItsSlotCanBeReused() throws Exception {
        Path scratch = temp.resolve("scratch");
        Path staged = Files.writeString(temp.resolve("upload.part"), "%PDF-1.4\nprivate");
        var stuck = new StubbornProcess();
        var firstLaunch = new java.util.concurrent.atomic.AtomicBoolean(true);
        var extractor = new CvTextExtractor(scratch, java.time.Duration.ofSeconds(5), java.time.Duration.ofMillis(80)) {
            @Override Process launch(ProcessBuilder builder) throws IOException {
                return firstLaunch.getAndSet(false) ? stuck : super.launch(builder);
            }
            @Override java.util.List<String> command(Path file, String suffix, Path run, Path result) {
                return simulatedCommand(result, "parse");
            }
        };
        try {
            assertThatThrownBy(() -> extractor.extract(staged, "pdf")).isInstanceOf(IOException.class);
            try (var runs = Files.list(scratch)) {
                assertThat(runs.count()).isEqualTo(1);
            }
            stuck.release();

            assertThat(extractor.reapStopped()).isTrue();

            assertThat(scratch).isEmptyDirectory();
            var second = extractor.extract(staged, "pdf");
            assertThat(second.format()).isEqualTo(CvTextExtractor.Format.PDF);
            assertThat(second.state()).isEqualTo("failed");
            assertThat(scratch).isEmptyDirectory();
        } finally {
            stuck.release();
        }
    }

    @Test
    void transientScratchDeletionFailureIsRetainedAndRetried() throws Exception {
        Path scratch = temp.resolve("scratch");
        Path staged = Files.writeString(temp.resolve("upload.part"), "%PDF-1.4\nprivate");
        var failures = new java.util.concurrent.atomic.AtomicInteger(1);
        var extractor = new CvTextExtractor(scratch, java.time.Duration.ofSeconds(5)) {
            @Override void deleteScratch(Path run) throws IOException {
                if (failures.getAndDecrement() > 0) throw new IOException("transient cleanup");
                super.deleteScratch(run);
            }
            @Override java.util.List<String> command(Path file, String suffix, Path run, Path result) {
                return simulatedCommand(result, "parse");
            }
        };

        assertThatThrownBy(() -> extractor.extract(staged, "pdf"))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("transient cleanup");
        try (var runs = Files.list(scratch)) {
            assertThat(runs.count()).isEqualTo(1);
        }

        assertThat(extractor.reapStopped()).isTrue();
        assertThat(scratch).isEmptyDirectory();
    }

    @Test
    void scratchCleanupFailureDoesNotReplaceThePrimaryFailure() throws Exception {
        Path scratch = temp.resolve("scratch");
        Path staged = Files.writeString(temp.resolve("upload.part"), "%PDF-1.4\nprivate");
        var cleanupFailures = new java.util.concurrent.atomic.AtomicInteger(1);
        var extractor = new CvTextExtractor(scratch, java.time.Duration.ofSeconds(2)) {
            @Override java.util.List<String> command(Path file, String suffix, Path run, Path result) {
                throw new IllegalStateException("primary parser failure");
            }
            @Override void deleteScratch(Path run) throws IOException {
                if (cleanupFailures.getAndDecrement() > 0) throw new IOException("cleanup failure");
                super.deleteScratch(run);
            }
        };

        assertThatThrownBy(() -> extractor.extract(staged, "pdf"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("primary parser failure");
        try (var runs = Files.list(scratch)) {
            assertThat(runs.count()).isEqualTo(1);
        }
        assertThat(extractor.reapStopped()).isTrue();
        assertThat(scratch).isEmptyDirectory();
    }

    private static final class InterruptingProcess extends StubbornProcess {
        private final int interruptAt;
        private int waits;

        InterruptingProcess(int interruptAt) {
            this.interruptAt = interruptAt;
        }

        @Override public boolean waitFor(long timeout, java.util.concurrent.TimeUnit unit) throws InterruptedException {
            if (++waits == interruptAt) throw new InterruptedException();
            return false;
        }
    }

    private static java.util.List<String> simulatedCommand(Path result, String mode) {
        return java.util.List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                SimulatedWorker.class.getName(), result.toString(), mode);
    }

    @Test
    void discardsOverBudgetOrFailedResultsAndCleansScratch() throws Exception {
        Path scratch = temp.resolve("scratch");
        Path fake = Files.writeString(temp.resolve("input"), "%PDF-");
        for (String mode : new String[]{"timeout", "text", "parse"}) {
            var extractor = new CvTextExtractor(scratch, java.time.Duration.ofSeconds(2)) {
                @Override java.util.List<String> command(Path file, String suffix, Path run, Path result) {
                    return java.util.List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                            "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                            SimulatedWorker.class.getName(), result.toString(), mode);
                }
            };
            var result = extractor.extract(fake, "pdf");
            assertThat(result.format()).as(mode).isEqualTo(CvTextExtractor.Format.PDF);
            assertThat(result.state()).as(mode).isEqualTo("failed");
            assertThat(result.text()).isNull();
            assertThat(scratch).isEmptyDirectory();
        }
    }

    public static class SimulatedWorker {
        public static void main(String[] args) throws Exception {
            Path result = Path.of(args[0]);
            Files.writeString(result.resolveSibling("detected"), "PDF");
            switch (args[1]) {
                case "timeout" -> {
                    Files.writeString(result, "partial");
                    Thread.sleep(3500);
                }
                case "text" -> Files.writeString(result, "a".repeat(100_001));
                default -> System.exit(3);
            }
        }
    }

    private Path zip(String path, String mainType) throws IOException {
        Path file = temp.resolve(path);
        try (var zip = new ZipOutputStream(Files.newOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zip.write(("""
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                      <Override PartName="/word/document.xml" ContentType="%s"/>
                    </Types>
                    """.formatted(mainType)).getBytes(StandardCharsets.UTF_8));
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write("test".getBytes(StandardCharsets.UTF_8));
        }
        return file;
    }
}
