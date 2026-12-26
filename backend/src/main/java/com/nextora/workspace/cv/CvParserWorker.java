package com.nextora.workspace.cv;

import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.tika.extractor.EmbeddedDocumentExtractor;
import org.apache.tika.io.TikaInputStream;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.parser.Parser;
import org.apache.tika.parser.microsoft.OfficeParser;
import org.apache.tika.parser.microsoft.OfficeParserConfig;
import org.apache.tika.parser.microsoft.ooxml.OOXMLParser;
import org.apache.tika.parser.pdf.PDFParser;
import org.apache.tika.parser.pdf.PDFParserConfig;
import org.apache.tika.sax.BodyContentHandler;
import org.xml.sax.ContentHandler;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;

/** The only entry point that invokes the document parsers. It never starts Spring. */
public final class CvParserWorker {
    private CvParserWorker() {}

    public static void main(String[] args) throws Exception {
        Path lock = Path.of(args[3]);
        if (!java.nio.file.Files.isRegularFile(lock, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
        try (var channel = java.nio.channels.FileChannel.open(lock, java.nio.file.StandardOpenOption.WRITE);
             var held = channel.tryLock()) {
            if (held == null) return;
            if (java.nio.file.Files.exists(lock.resolveSibling("revoked"), java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    || !java.nio.file.Files.isRegularFile(lock, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
            parse(args);
        }
    }

    private static void parse(String[] args) throws Exception {
        Path source = Path.of(args[0]);
        var format = CvTextExtractor.detect(source, args[1]);
        if (format == null) {
            System.exit(2);
            return;
        }
        Path result = Path.of(args[2]);
        Files.writeString(result.resolveSibling("detected"), format.name());
        if (format == CvTextExtractor.Format.DOCX) {
            checkZipBudget(source);
        }
        var context = new ParseContext();
        context.set(EmbeddedDocumentExtractor.class, new EmbeddedDocumentExtractor() {
            @Override public boolean shouldParseEmbedded(Metadata metadata) { return false; }
            @Override public void parseEmbedded(InputStream stream, ContentHandler handler, Metadata metadata,
                                                boolean outputHtml) { }
        });
        var office = new OfficeParserConfig();
        office.setExtractMacros(false);
        context.set(OfficeParserConfig.class, office);
        var pdf = new PDFParserConfig();
        pdf.setOcrStrategy(PDFParserConfig.OCR_STRATEGY.NO_OCR);
        context.set(PDFParserConfig.class, pdf);
        Parser parser = switch (format) {
            case PDF -> new PDFParser();
            case DOC -> new OfficeParser();
            case DOCX -> new OOXMLParser();
        };
        // The SAX limit counts UTF-16 units. The parent enforces the exact code-point budget.
        var handler = new BodyContentHandler(2 * CvTextExtractor.MAX_TEXT);
        var metadata = new Metadata();
        metadata.set(Metadata.CONTENT_TYPE, format.mediaType);
        try (var in = TikaInputStream.get(source)) {
            parser.parse(in, handler, metadata, context);
        }
        Files.writeString(result, handler.toString());
    }

    private static void checkZipBudget(Path source) throws IOException {
        try (var zip = new java.util.zip.ZipFile(source.toFile())) {
            byte[] buffer = new byte[16 * 1024];
            int total = 0;
            var entries = zip.entries();
            var names = new HashSet<String>();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                if (!names.add(entry.getName()) || names.size() > 2048) {
                    throw new IOException("Invalid CV entries");
                }
                try (var in = zip.getInputStream(entry)) {
                    for (int read; (read = in.read(buffer)) != -1; ) {
                        total += read;
                        if (total > CvTextExtractor.MAX_EXPANDED) {
                            throw new IOException("CV expansion limit");
                        }
                    }
                }
            }
        }
        ZipSecureFile.setMaxEntrySize(CvTextExtractor.MAX_EXPANDED);
    }
}
