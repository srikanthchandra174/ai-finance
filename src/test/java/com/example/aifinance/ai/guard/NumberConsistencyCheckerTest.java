package com.example.aifinance.ai.guard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class NumberConsistencyCheckerTest {

    record FakeResult(BigDecimal futureValue, BigDecimal totalInvested, List<String> assumptions) {
    }

    /** Stands in for a JPA entity such as Asset: a plain class with getters. */
    public static class FakeEntity {
        public BigDecimal getCurrentValue() {
            return new BigDecimal("1000000.00");
        }
    }

    private final NumberConsistencyChecker checker = new NumberConsistencyChecker();
    private final FakeResult result = new FakeResult(new BigDecimal("27595720.67"), new BigDecimal("7200000.00"),
            List.of("12%"));

    @Test
    void acceptsExactAndRoundedNumbersFromToolResults() {
        String reply = "Your corpus could be ₹2,75,95,721, roughly ₹2.76 crore, from ₹72 lakh invested.";
        assertTrue(checker.check(reply, "invest 30k for 20 years", List.of(result)).isEmpty());
    }

    @Test
    void flagsInventedNumbers() {
        String reply = "Your corpus could be ₹3.5 crore.";
        List<String> warnings = checker.check(reply, "invest 30k", List.of(result));
        assertEquals(1, warnings.size());
        assertTrue(warnings.getFirst().startsWith("₹3.5 crore"));
    }

    record FakeGap(BigDecimal futureValueGap) {
    }

    @Test
    void aNegativeGapIsMatchedByItsSize() {
        // Golden case n: plan B minus plan A was -35,88,661.93 and the reply said "₹35,88,662 less".
        var gap = new FakeGap(new BigDecimal("-3588661.93"));
        assertTrue(checker.check("Plan B ends ₹35,88,662 (35.89 lakh) less.", "compare", List.of(gap)).isEmpty());
        assertEquals(1, checker.check("Plan B ends ₹45 lakh less.", "compare", List.of(gap)).size());
    }

    @Test
    void acceptsNumbersTheUserStated() {
        String reply = "Got it, I've updated your savings to ₹12 lakh.";
        assertTrue(checker.check(reply, "Actually, it's 12 lakh", List.of()).isEmpty());
    }

    @Test
    void readsNumbersFromEntitiesInsideToolResults() {
        String reply = "Your HDFC savings balance is ₹10,00,000.";
        assertTrue(checker.check(reply, "how much cash do I have", List.of(List.of(new FakeEntity()))).isEmpty());
    }

    record FakeScenarioSet(@NumericEcho java.util.Map<String, String> inputsUsed, List<String> notes) {
    }

    record FakeChange(@NumericEcho String before, @NumericEcho String after) {
    }

    @Test
    void acceptsBeforeAndAfterValuesOfASave() {
        var change = new FakeChange("BANK_ACCOUNT 1000000.00 as of 2026-11-25", "BANK_ACCOUNT 1200000.00 as of 2026-11-25");
        assertTrue(checker.check("Updated from ₹10,00,000 to ₹12,00,000.", "yes", List.of(change)).isEmpty());
    }

    @Test
    void acceptsInputsTheToolEchoedFromAnEarlierMessage() {
        // Follow-up turn: "What if I retire at 55?" — ₹60,000 came from the previous message, and the tool
        // confirms it used that value in inputsUsed.
        var set = new FakeScenarioSet(java.util.Map.of("monthlyExpenseToday", "user: 60000.0"),
                List.of("Costs ₹99,999 more"));
        assertTrue(checker.check("Based on spending of ₹60,000 a month", "What if I retire at 55?",
                List.of(set)).isEmpty());
        // Free-text notes are not a source of numbers.
        assertEquals(1, checker.check("That costs ₹99,999", "What if I retire at 55?", List.of(set)).size());
    }

    record FakeRange(BigDecimal min, BigDecimal max) {
    }

    @Test
    void readsRangesWithTheUnitWrittenOnce() {
        var range = new FakeRange(new BigDecimal("22033166.59"), new BigDecimal("37216219.09"));
        assertTrue(checker.check("Fees come out of the ₹2.20–3.72 crore projected.", "q", List.of(range)).isEmpty());
        assertTrue(checker.check("Between ₹2.20 to ₹3.72 crore.", "q", List.of(range)).isEmpty());
        // Still catches an invented end of a range.
        assertEquals(1, checker.check("Between ₹2.20–5.00 crore.", "q", List.of(range)).size());
        // A range without a unit is left alone and read as written.
        assertTrue(checker.check("Between ₹22,033,167 - ₹37,216,219.", "q", List.of(range)).isEmpty());
    }

    @Test
    void understandsIndianUnits() {
        assertEquals(1_200_000, NumberConsistencyChecker.toRupees("12", "lakh"), 1e-9);
        assertEquals(15_000_000, NumberConsistencyChecker.toRupees("1.5", "crore"), 1e-9);
        assertEquals(30_000, NumberConsistencyChecker.toRupees("30", "k"), 1e-9);
        assertEquals(123_456, NumberConsistencyChecker.toRupees("1,23,456", null), 1e-9);
    }
}
