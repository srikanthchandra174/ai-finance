package com.example.aifinance.knowledge;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KnowledgeIndexerTest {

    static class InMemoryStore implements KnowledgeStore {
        final Map<String, String> hashes = new HashMap<>();
        final Map<String, List<NewChunk>> chunks = new HashMap<>();

        public Map<String, String> indexedFiles() {
            return new HashMap<>(hashes);
        }

        public void replace(String file, String hash, SourceMetadata metadata, List<NewChunk> newChunks) {
            hashes.put(file, hash);
            chunks.put(file, newChunks);
        }

        public void delete(String file) {
            hashes.remove(file);
            chunks.remove(file);
        }

        public List<Match> nearest(float[] query, int limit) {
            return List.of();
        }
    }

    @TempDir
    Path folder;

    private final InMemoryStore store = new InMemoryStore();
    private final List<String> embedded = new ArrayList<>();
    private boolean embeddingFails;

    private KnowledgeIndexer.Report sync() throws IOException {
        Embedder embedder = texts -> {
            if (embeddingFails) {
                throw new IllegalStateException("provider down");
            }
            embedded.addAll(texts);
            return texts.stream().map(t -> new float[] {1f}).toList();
        };
        return new KnowledgeIndexer(folder, store, embedder, "test-model").sync();
    }

    private void sidecar(String document, String effectiveDate) throws IOException {
        Files.writeString(folder.resolve(document + ".properties"), """
                source=RBI
                title=Sample circular
                url=https://www.rbi.org.in/sample
                source-date=2026-01-01
                effective-date=%s
                """.formatted(effectiveDate));
    }

    @Test
    void indexesOnceAndAgainOnlyWhenSomethingChanges() throws IOException {
        Files.writeString(folder.resolve("a.txt"), "A rule.");
        sidecar("a.txt", "2026-04-01");

        assertThat(sync().indexed()).containsExactly("a.txt");
        assertThat(embedded).containsExactly("Sample circular\nA rule.");
        assertThat(sync().unchanged()).containsExactly("a.txt");
        assertThat(embedded).hasSize(1);

        sidecar("a.txt", "2026-05-01");
        assertThat(sync().indexed()).containsExactly("a.txt");
    }

    @Test
    void acceptsMetadataSavedWithAByteOrderMark() throws IOException {
        Files.writeString(folder.resolve("a.txt"), "A rule.");
        sidecar("a.txt", "2026-04-01");
        Path properties = folder.resolve("a.txt.properties");
        Files.writeString(properties, "\uFEFF" + Files.readString(properties));

        assertThat(sync().indexed()).containsExactly("a.txt");
    }

    @Test
    void removesWhatIsNoLongerInTheFolder() throws IOException {
        Files.writeString(folder.resolve("a.txt"), "A rule.");
        sidecar("a.txt", "2026-04-01");
        sync();

        Files.delete(folder.resolve("a.txt"));

        assertThat(sync().removed()).containsExactly("a.txt");
        assertThat(store.chunks).isEmpty();
    }

    @Test
    void aDocumentWithoutMetadataIsRejected() throws IOException {
        Files.writeString(folder.resolve("a.txt"), "A rule.");

        assertThat(sync().rejected()).singleElement().asString().contains("a.txt.properties");
        assertThat(embedded).isEmpty();
    }

    @Test
    void aFailedUpdateDoesNotKeepTheOldVersion() throws IOException {
        Files.writeString(folder.resolve("a.txt"), "Old rule.");
        sidecar("a.txt", "2026-04-01");
        sync();

        Files.writeString(folder.resolve("a.txt"), "New rule.");
        embeddingFails = true;

        assertThat(sync().rejected()).hasSize(1);
        assertThat(store.chunks).isEmpty();
    }

    @Test
    void aMissingFolderLeavesTheIndexAlone() throws IOException {
        store.hashes.put("a.txt", "x");

        new KnowledgeIndexer(folder.resolve("nope"), store, t -> List.of(), "m").sync();

        assertThat(store.hashes).containsKey("a.txt");
    }

    @Test
    void readsPdfTextWithPageNumbers() throws IOException {
        try (PDDocument pdf = new PDDocument()) {
            for (String line : List.of("First page rule", "Second page rule")) {
                PDPage page = new PDPage();
                pdf.addPage(page);
                try (PDPageContentStream out = new PDPageContentStream(pdf, page)) {
                    out.beginText();
                    out.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    out.newLineAtOffset(50, 700);
                    out.showText(line);
                    out.endText();
                }
            }
            pdf.save(folder.resolve("b.pdf").toFile());
        }
        sidecar("b.pdf", "2026-04-01");

        assertThat(sync().indexed()).containsExactly("b.pdf");
        assertThat(store.chunks.get("b.pdf")).extracting(KnowledgeStore.NewChunk::page).containsExactly(1, 2);
        assertThat(store.chunks.get("b.pdf").get(1).content()).contains("Second page rule");
    }
}
