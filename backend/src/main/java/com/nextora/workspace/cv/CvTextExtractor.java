package com.nextora.workspace.cv;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.zip.ZipFile;

/** Local document format checks. Container inspection runs in the parser process. */
class CvTextExtractor {
    enum Format {
        PDF("application/pdf"),
        DOC("application/msword"),
        DOCX("application/vnd.openxmlformats-officedocument.wordprocessingml.document");

        final String mediaType;

        Format(String mediaType) {
            this.mediaType = mediaType;
        }
    }

    static final int MAX_TEXT = 100_000;
    static final int MAX_EXPANDED = 64 * 1024 * 1024;

    record Extraction(Format format, String text) {
        String state() {
            if (text == null) {
                return "failed";
            }
            long count = text.codePoints()
                    .filter(cp -> !Character.isWhitespace(cp) && !Character.isSpaceChar(cp))
                    .limit(100)
                    .count();
            return count == 0 ? "no_text" : count < 100 ? "low_text" : "ready";
        }
    }

    private final Path scratch;
    private final Duration deadline;
    private final Duration grace;
    private final Object cleanupLock = new Object();
    private Retained retained;

    private record Retained(Process process, Path run) {}

    CvTextExtractor(Path scratch) {
        this(scratch, Duration.ofSeconds(15));
    }

    CvTextExtractor(Path scratch, Duration deadline) {
        this(scratch, deadline, Duration.ofSeconds(1));
    }

    CvTextExtractor(Path scratch, Duration deadline, Duration grace) {
        this.scratch = scratch;
        this.deadline = deadline;
        this.grace = grace;
    }

    synchronized Extraction extract(Path file, String suffix) throws IOException {
        return extractIn(null, null, file, suffix);
    }

    synchronized Extraction extract(UUID owner, long epoch, Path file, String suffix) throws IOException {
        return extractIn(java.util.Objects.requireNonNull(owner), epoch, file, suffix);
    }

    private Extraction extractIn(UUID owner, Long epoch, Path file, String suffix) throws IOException {
        if (!reapStopped()) throw new IOException("CV parser is still stopping");
        Path parent = owner == null ? scratch : scratch.resolve(owner.toString()).resolve(Long.toString(epoch));
        Files.createDirectories(parent);
        Path run = Files.createTempDirectory(parent, "cv-parse-");
        Files.write(run.resolve("lock"), new byte[0], java.nio.file.StandardOpenOption.CREATE_NEW,
                java.nio.file.StandardOpenOption.WRITE);
        boolean kept = false;
        Process process = null;
        Throwable primary = null;
        try {
            Path input = run.resolve("input");
            copyInput(file, input);
            Path result = run.resolve("result");
            ProcessBuilder builder = new ProcessBuilder(command(input, suffix, run, result));
            builder.environment().clear();
            builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            builder.redirectError(ProcessBuilder.Redirect.DISCARD);
            process = launch(builder);
            try {
                boolean finished = process.waitFor(deadline.toNanos(), java.util.concurrent.TimeUnit.NANOSECONDS);
                if (!finished) {
                    process.destroyForcibly();
                    if (!process.waitFor(grace.toNanos(), java.util.concurrent.TimeUnit.NANOSECONDS)) {
                        retain(process, run);
                        kept = true;
                        throw new IOException("CV parser did not stop");
                    }
                }
                if (finished && process.exitValue() == 2) {
                    return new Extraction(null, null);
                }
                Path detected = run.resolve("detected");
                if (!Files.isRegularFile(detected, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("CV parser could not verify the format");
                }
                Format format = Format.valueOf(suffix.toUpperCase(Locale.ROOT));
                if (!finished || process.exitValue() != 0 || Files.size(result) > 4L * MAX_TEXT) {
                    return new Extraction(format, null);
                }
                String text = Files.readString(result);
                return new Extraction(format, text.codePointCount(0, text.length()) <= MAX_TEXT ? text : null);
            } catch (InterruptedException e) {
                process.destroyForcibly();
                retain(process, run);
                kept = true;
                Thread.currentThread().interrupt();
                throw new IOException("CV parser interrupted");
            }
        } catch (IOException | RuntimeException | Error e) {
            primary = e;
            throw e;
        } finally {
            if (!kept) {
                try {
                    deleteScratch(run);
                } catch (IOException cleanup) {
                    retain(process, run);
                    if (primary == null) throw cleanup;
                }
            }
        }
    }

    /** Removes only this owner's parser runs. Returns false when a live parser still holds a run. */
    synchronized boolean sweepOwner(UUID owner) {
        try {
            Path ownerDir = scratch.resolve(owner.toString());
            if (attributesOrNull(ownerDir) == null) return true;
            if (!Files.isDirectory(ownerDir, LinkOption.NOFOLLOW_LINKS)) return false;
            try (var epochs = Files.newDirectoryStream(ownerDir)) {
                for (Path epoch : epochs) {
                    if (!Files.isDirectory(epoch, LinkOption.NOFOLLOW_LINKS)) return false;
                    try (var runs = Files.newDirectoryStream(epoch)) {
                        for (Path run : runs) {
                            if (!Files.isDirectory(run, LinkOption.NOFOLLOW_LINKS)) return false;
                            if (!sweepRun(run)) return false;
                        }
                    }
                    Files.deleteIfExists(epoch);
                }
            }
            Files.deleteIfExists(ownerDir);
            return attributesOrNull(ownerDir) == null;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static java.nio.file.attribute.BasicFileAttributes attributesOrNull(Path path) throws IOException {
        try {
            return Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (java.nio.file.NoSuchFileException absent) {
            return null;
        }
    }

    private boolean sweepRun(Path run) throws IOException {
        if (retained != null && retained.run().equals(run)) {
            if (retained.process() != null && retained.process().isAlive()) return false;
            deleteScratch(run);
            retained = null;
            return true;
        }
        Path lock = run.resolve("lock");
        if (!Files.isRegularFile(lock, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.exists(lock, LinkOption.NOFOLLOW_LINKS)) return false;
            removeScratch(run);
            return true;
        }
        Path revoked = run.resolve("revoked");
        try {
            Files.write(revoked, new byte[0], java.nio.file.StandardOpenOption.CREATE_NEW,
                    java.nio.file.StandardOpenOption.WRITE);
        } catch (java.nio.file.FileAlreadyExistsException ignored) {
            // A previous sweep left the revocation marker in place.
        }
        try (var channel = java.nio.channels.FileChannel.open(lock, java.nio.file.StandardOpenOption.WRITE)) {
            var held = channel.tryLock();
            if (held == null) return false;
            try {
                try (var entries = Files.newDirectoryStream(run)) {
                    for (Path entry : entries) {
                        String name = entry.getFileName().toString();
                        if (name.equals("lock") || name.equals("revoked")) continue;
                        removeScratch(entry);
                    }
                }
                boolean lockDeleted = false;
                try {
                    Files.deleteIfExists(lock);
                    lockDeleted = true;
                } catch (IOException lockedFile) {
                    // Windows may refuse to unlink an open locked file; retry while the marker remains.
                }
                if (lockDeleted) {
                    Files.deleteIfExists(revoked);
                    Files.deleteIfExists(run);
                    return true;
                }
                held.release();
                try {
                    Files.deleteIfExists(lock);
                } catch (IOException stillBusy) {
                    return false;
                }
                Files.deleteIfExists(revoked);
                Files.deleteIfExists(run);
                return true;
            } finally {
                if (held.isValid()) held.release();
            }
        } catch (java.nio.channels.OverlappingFileLockException | IOException busy) {
            return false;
        }
    }

    /** Retries only a retained run whose worker has exited; never waits for a process or a running parse. */
    boolean reapStopped() {
        synchronized (cleanupLock) {
            if (retained == null) return true;
            if (retained.process() != null && retained.process().isAlive()) return false;
            try {
                deleteScratch(retained.run());
            } catch (IOException e) {
                return false;
            }
            retained = null;
            return true;
        }
    }

    void deleteScratch(Path run) throws IOException {
        removeScratch(run);
    }

    private void retain(Process process, Path run) {
        synchronized (cleanupLock) {
            retained = new Retained(process, run);
        }
    }

    Process launch(ProcessBuilder builder) throws IOException {
        return builder.start();
    }

    List<String> command(Path file, String suffix, Path run, Path result) {
        var command = new ArrayList<String>();
        String exe = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        command.add(Path.of(System.getProperty("java.home"), "bin", exe).toString());
        command.add("-Xmx256m");
        command.add("-Djava.awt.headless=true");
        command.add("-Djavax.xml.accessExternalDTD=");
        command.add("-Djavax.xml.accessExternalSchema=");
        command.add("-Djavax.xml.accessExternalStylesheet=");
        command.add("-Djava.io.tmpdir=" + run.toAbsolutePath());
        String cp = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        if (cp.endsWith(".jar") && !cp.contains(File.pathSeparator)) {
            command.add("-Dloader.main=" + CvParserWorker.class.getName());
            command.add("-cp");
            command.add(cp);
            command.add("org.springframework.boot.loader.launch.PropertiesLauncher");
        } else {
            command.add("-cp");
            command.add(cp);
            command.add(CvParserWorker.class.getName());
        }
        command.add(file.toAbsolutePath().toString());
        command.add(suffix);
        command.add(result.toAbsolutePath().toString());
        command.add(run.resolve("lock").toAbsolutePath().toString());
        return command;
    }

    private static void copyInput(Path source, Path target) throws IOException {
        try (var in = Files.newInputStream(source); var out = Files.newOutputStream(target)) {
            byte[] buffer = new byte[8192];
            long total = 0;
            for (int read; (read = in.read(buffer)) != -1; ) {
                total += read;
                if (total > CvFileStore.MAX_BYTES) throw new IOException("CV file exceeds the parser input limit");
                out.write(buffer, 0, read);
            }
        }
    }

    /** Legacy flat runs have no owner attribution and are removed only during ordinary startup. */
    void reconcileScratch() throws IOException {
        var noFollow = LinkOption.NOFOLLOW_LINKS;
        if (!Files.exists(scratch, noFollow)) return;
        if (!Files.isDirectory(scratch, noFollow)) throw new IOException("Invalid CV scratch directory");
        try (var runs = Files.newDirectoryStream(scratch, "cv-parse-*")) {
            for (Path run : runs) {
                if (Files.isDirectory(run, noFollow)) sweepRun(run);
            }
        }
    }

    private static void removeScratch(Path run) throws IOException {
        java.util.List<Path> entries;
        try (var walk = Files.walk(run)) {
            entries = walk.sorted(Comparator.reverseOrder()).toList();
        }
        for (Path entry : entries) {
            Files.deleteIfExists(entry);
        }
    }

    private static final String TYPES_NS = "http://schemas.openxmlformats.org/package/2006/content-types";
    private static final String WORD_MAIN =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml";

    static Format detect(Path file, String suffix) {
        return switch (suffix) {
            case "pdf" -> hasPdfHeader(file) ? Format.PDF : null;
            case "doc" -> isWordOle(file) ? Format.DOC : null;
            case "docx" -> isWordZip(file) ? Format.DOCX : null;
            default -> null;
        };
    }

    private static boolean hasPdfHeader(Path file) {
        try (var in = Files.newInputStream(file)) {
            return new String(in.readNBytes(5), StandardCharsets.US_ASCII).equals("%PDF-");
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean isWordOle(Path file) {
        try (var ole = new POIFSFileSystem(file.toFile(), true)) {
            return ole.getRoot().getEntry("WordDocument").isDocumentEntry();
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static boolean isWordZip(Path file) {
        try (var zip = new ZipFile(file.toFile())) {
            var types = zip.getEntry("[Content_Types].xml");
            if (types == null || zip.getEntry("word/document.xml") == null
                    || zip.getEntry("word/vbaProject.bin") != null) {
                return false;
            }
            byte[] xml;
            try (var in = zip.getInputStream(types)) {
                xml = in.readNBytes(128 * 1024 + 1);
            }
            if (xml.length > 128 * 1024) {
                return false;
            }
            var factory = DocumentBuilderFactory.newDefaultNSInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            var doc = factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
            var overrides = doc.getElementsByTagNameNS(TYPES_NS, "Override");
            for (int i = 0; i < overrides.getLength(); i++) {
                var entry = (Element) overrides.item(i);
                if ("/word/document.xml".equals(entry.getAttribute("PartName"))) {
                    return WORD_MAIN.equals(entry.getAttribute("ContentType"));
                }
            }
        } catch (IOException | ParserConfigurationException | SAXException e) {
            return false;
        }
        return false;
    }
}
