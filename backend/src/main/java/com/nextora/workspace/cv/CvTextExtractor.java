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

    CvTextExtractor(Path scratch) {
        this(scratch, Duration.ofSeconds(15));
    }

    CvTextExtractor(Path scratch, Duration deadline) {
        this.scratch = scratch;
        this.deadline = deadline;
    }

    synchronized Extraction extract(Path file, String suffix) throws IOException {
        Files.createDirectories(scratch);
        Path run = Files.createTempDirectory(scratch, "cv-parse-");
        try {
            Path result = run.resolve("result");
            ProcessBuilder builder = new ProcessBuilder(command(file, suffix, run, result));
            builder.environment().clear();
            builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            builder.redirectError(ProcessBuilder.Redirect.DISCARD);
            Process process = builder.start();
            try {
                boolean finished = process.waitFor(deadline);
                if (!finished) {
                    stop(process);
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
                stop(process);
                Thread.currentThread().interrupt();
                throw new IOException("CV parser interrupted");
            }
        } finally {
            removeScratch(run);
        }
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
        return command;
    }

    private static void stop(Process process) {
        process.destroyForcibly();
        process.onExit().join();
    }

    void reconcileScratch() throws IOException {
        var noFollow = LinkOption.NOFOLLOW_LINKS;
        if (!Files.exists(scratch, noFollow)) return;
        if (!Files.isDirectory(scratch, noFollow)) throw new IOException("Invalid CV scratch directory");
        try (var runs = Files.newDirectoryStream(scratch, "cv-parse-*")) {
            for (Path run : runs) {
                if (Files.isDirectory(run, noFollow)) removeScratch(run);
            }
        }
    }

    private static void removeScratch(Path run) throws IOException {
        try (var entries = Files.walk(run)) {
            for (Path entry : entries.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(entry);
            }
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
