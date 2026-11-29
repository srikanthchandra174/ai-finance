package com.example.aifinance.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.Test;

class ChunkerAndMetadataTest {

    @Test
    void shortTextIsOnePassageAndBlankTextIsNone() {
        assertThat(Chunker.split("  A short rule.  ")).containsExactly("A short rule.");
        assertThat(Chunker.split(" \n\n ")).isEmpty();
    }

    @Test
    void longTextIsSplitWithinTheLimitWithoutLosingWords() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 600; i++) {
            text.append("word").append(i).append(i % 25 == 24 ? ".\n\n" : " ");
        }
        List<String> chunks = Chunker.split(text.toString());
        assertThat(chunks).hasSizeGreaterThan(1).allMatch(c -> c.length() <= Chunker.MAX_CHARS);
        String all = String.join(" ", chunks);
        for (int i = 0; i < 600; i++) {
            assertThat(all).contains("word" + i);
        }
    }

    @Test
    void textWithNoBreaksStillTerminates() {
        assertThat(Chunker.split("x".repeat(4000))).hasSize(3);
    }

    private static Properties valid() {
        Properties p = new Properties();
        p.setProperty("source", "sebi");
        p.setProperty("title", "Investor guide");
        p.setProperty("url", "https://investor.sebi.gov.in/guide.html");
        p.setProperty("source-date", "2026-01-15");
        p.setProperty("effective-date", "2026-04-01");
        return p;
    }

    @Test
    void readsCompleteMetadata() {
        assertThat(SourceMetadata.from(valid()).source()).isEqualTo(SourceIssuer.SEBI);
    }

    @Test
    void everyFieldIsRequired() {
        for (String key : valid().stringPropertyNames()) {
            Properties p = valid();
            p.remove(key);
            assertThatThrownBy(() -> SourceMetadata.from(p)).hasMessage("missing " + key);
        }
    }

    @Test
    void onlyTheIssuersOwnHttpsSiteIsAccepted() {
        for (String url : List.of("https://example.com/sebi.gov.in", "https://notsebi.gov.in/x",
                "https://sebi.gov.in.evil.com/x", "http://sebi.gov.in/x", "https://rbi.org.in/x")) {
            Properties p = valid();
            p.setProperty("url", url);
            assertThatThrownBy(() -> SourceMetadata.from(p)).hasMessageContaining("url must be");
        }
    }
}
