package com.example.aifinance.ai.tools;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.aifinance.ai.guard.NumberConsistencyChecker;
import com.example.aifinance.knowledge.KnowledgeSearch;
import com.example.aifinance.knowledge.KnowledgeStore;
import com.example.aifinance.knowledge.SourceIssuer;
import com.example.aifinance.knowledge.SourceMetadata;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class KnowledgeToolsTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-06-01T00:00:00Z"), ZoneOffset.UTC);

    private final List<String> sentToProvider = new ArrayList<>();

    private KnowledgeTools tools(KnowledgeStore.Match... matches) {
        KnowledgeStore store = new KnowledgeStore() {
            public Map<String, String> indexedFiles() {
                return Map.of();
            }

            public void replace(String f, String h, SourceMetadata m, List<NewChunk> c) {
            }

            public void delete(String f) {
            }

            public List<Match> nearest(float[] query, int limit) {
                return List.of(matches);
            }
        };
        return new KnowledgeTools(new KnowledgeSearch(store, texts -> {
            sentToProvider.addAll(texts);
            return List.of(new float[] {1f});
        }, 5, 0.3), CLOCK);
    }

    private static KnowledgeStore.Match match(String effective, double score, String text) {
        return new KnowledgeStore.Match(new SourceMetadata(SourceIssuer.EPFO, "Sample", "https://epfindia.gov.in/x",
                LocalDate.parse("2026-01-01"), LocalDate.parse(effective)), 3, text, score);
    }

    @Test
    void returnsDatedPassagesAndDropsWeakMatches() {
        var result = tools(match("2026-04-01", 0.8, "Current"), match("2027-04-01", 0.5, "Upcoming"),
                match("2026-04-01", 0.1, "Unrelated")).searchOfficialRules("withdrawal");

        assertThat(result.passages()).extracting(KnowledgeTools.Passage::text).containsExactly("Current", "Upcoming");
        assertThat(result.passages()).extracting(KnowledgeTools.Passage::notYetInEffect).containsExactly(false, true);
        assertThat(result.passages().getFirst().effectiveDate()).isEqualTo("2026-04-01");
    }

    @Test
    void saysSoWhenNothingMatches() {
        assertThat(tools(match("2026-04-01", 0.1, "Unrelated")).searchOfficialRules("crypto").note())
                .isEqualTo(KnowledgeTools.NOTHING_FOUND);
    }

    @Test
    void amountsAreRemovedFromTheQueryBeforeItLeaves() {
        tools().searchOfficialRules("withdraw ₹12,00,000 from EPF at 8.25%");

        assertThat(sentToProvider).containsExactly("withdraw [amount] from EPF at [rate]");
    }

    @Test
    void aFailedSearchIsReportedNotThrown() {
        var failing = new KnowledgeTools(new KnowledgeSearch(null, texts -> {
            throw new IllegalStateException("down");
        }, 5, 0.3), CLOCK);

        assertThat(failing.searchOfficialRules("tax").note()).isEqualTo(KnowledgeTools.UNAVAILABLE);
    }

    @Test
    void numberCheckerAcceptsAmountsWrittenInThePassageButNotSectionNumbersOrYears() {
        var result = tools(match("2026-04-01", 0.8,
                "Section 80 of 2025: the limit is ₹1.5 lakh; a table shows 50,000 and Rs. 2 to 3 lakh."))
                .searchOfficialRules("limit");
        NumberConsistencyChecker checker = new NumberConsistencyChecker();

        assertThat(checker.check("₹1,50,000, ₹50,000, ₹2 lakh and ₹3 lakh", "", List.of(result))).isEmpty();
        assertThat(checker.check("₹80 or ₹2,025 or ₹7 lakh", "", List.of(result))).hasSize(3);
    }
}
