package com.example.aifinance.knowledge;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Stream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Makes the index mirror the knowledge folder. Each document (.txt, .md or .pdf) needs a sidecar named
 * {@code <file name>.properties} with its source and dates. The index never keeps a version of a document that
 * is no longer in the folder: a removed, rejected or failed file loses its passages.
 */
public class KnowledgeIndexer {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndexer.class);
    private static final int EMBEDDING_BATCH = 64;

    /** rejected holds "file: reason" lines. */
    public record Report(List<String> indexed, List<String> unchanged, List<String> removed, List<String> rejected) {
    }

    private record PageText(Integer page, String text) {
    }

    private final Path folder;
    private final KnowledgeStore store;
    private final Embedder embedder;
    private final String embeddingModel;

    public KnowledgeIndexer(Path folder, KnowledgeStore store, Embedder embedder, String embeddingModel) {
        this.folder = folder;
        this.store = store;
        this.embedder = embedder;
        this.embeddingModel = embeddingModel;
    }

    public Report sync() throws IOException {
        Report report = new Report(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        if (!Files.isDirectory(folder)) {
            // Probably a wrong path or working directory: leave the index as it is.
            log.warn("Knowledge folder {} does not exist; nothing indexed.", folder.toAbsolutePath());
            return report;
        }
        List<Path> documents;
        try (Stream<Path> files = Files.list(folder)) {
            documents = files.filter(Files::isRegularFile).filter(KnowledgeIndexer::isDocument).sorted().toList();
        }
        Map<String, String> indexed = store.indexedFiles();
        for (Path document : documents) {
            String name = document.getFileName().toString();
            String previousHash = indexed.remove(name);
            try {
                index(document, name, previousHash, report);
            } catch (IOException | RuntimeException e) {
                store.delete(name);
                report.rejected().add(name + ": " + e.getMessage());
            }
        }
        for (String gone : indexed.keySet()) {
            store.delete(gone);
            report.removed().add(gone);
        }
        return report;
    }

    private void index(Path document, String name, String previousHash, Report report) throws IOException {
        Path sidecar = document.resolveSibling(name + ".properties");
        if (!Files.isRegularFile(sidecar)) {
            throw new IllegalArgumentException("no " + sidecar.getFileName() + " next to it");
        }
        Properties properties = new Properties();
        // Notepad and PowerShell can start a UTF-8 file with a byte-order mark, which would corrupt the first key.
        String text = Files.readString(sidecar, StandardCharsets.UTF_8).replace("\uFEFF", "");
        properties.load(new StringReader(text));
        SourceMetadata metadata = SourceMetadata.from(properties);

        byte[] bytes = Files.readAllBytes(document);
        String hash = hash(bytes, metadata);
        if (hash.equals(previousHash)) {
            report.unchanged().add(name);
            return;
        }

        List<PageText> passages = new ArrayList<>();
        for (PageText page : read(name, bytes)) {
            Chunker.split(page.text()).forEach(c -> passages.add(new PageText(page.page(), c)));
        }
        if (passages.isEmpty()) {
            throw new IllegalArgumentException("no text found (a scanned PDF needs OCR first)");
        }

        List<KnowledgeStore.NewChunk> chunks = new ArrayList<>();
        for (int from = 0; from < passages.size(); from += EMBEDDING_BATCH) {
            List<PageText> batch = passages.subList(from, Math.min(from + EMBEDDING_BATCH, passages.size()));
            // The title is embedded with each passage: a passage on its own often does not say what it is about.
            List<float[]> vectors = embedder.embed(batch.stream()
                    .map(p -> metadata.title() + "\n" + p.text())
                    .toList());
            for (int i = 0; i < batch.size(); i++) {
                chunks.add(new KnowledgeStore.NewChunk(batch.get(i).page(), batch.get(i).text(), vectors.get(i)));
            }
        }
        store.replace(name, hash, metadata, chunks);
        report.indexed().add(name);
    }

    private static boolean isDocument(Path file) {
        String n = file.getFileName().toString().toLowerCase(Locale.ROOT);
        return n.endsWith(".txt") || n.endsWith(".md") || n.endsWith(".pdf");
    }

    private static List<PageText> read(String name, byte[] bytes) throws IOException {
        if (!name.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            return List.of(new PageText(null, new String(bytes, StandardCharsets.UTF_8)));
        }
        try (PDDocument pdf = Loader.loadPDF(bytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            List<PageText> pages = new ArrayList<>();
            for (int p = 1; p <= pdf.getNumberOfPages(); p++) {
                stripper.setStartPage(p);
                stripper.setEndPage(p);
                pages.add(new PageText(p, stripper.getText(pdf)));
            }
            return pages;
        }
    }

    /** Changes when the file, its metadata, the embedding model or the chunking changes. */
    private String hash(byte[] bytes, SourceMetadata metadata) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(bytes);
            digest.update((metadata + "|" + embeddingModel + "|" + Chunker.MAX_CHARS + "|" + Chunker.OVERLAP_CHARS)
                    .getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
