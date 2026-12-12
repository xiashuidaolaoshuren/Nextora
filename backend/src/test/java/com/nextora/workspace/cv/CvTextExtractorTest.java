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
