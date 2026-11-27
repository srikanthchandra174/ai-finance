package com.example.aifinance.ai.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import com.example.aifinance.ai.tools.FinanceTools.Range;
import com.example.aifinance.calculation.EmergencyFundCalculator;
import com.example.aifinance.calculation.GoalCalculator;
import com.example.aifinance.calculation.LoanCalculator;
import com.example.aifinance.calculation.LumpsumCalculator;
import com.example.aifinance.calculation.PrepayVsInvestCalculator;
import com.example.aifinance.calculation.RetirementCalculator;
import com.example.aifinance.calculation.SipCalculator;
import com.example.aifinance.profile.ProfileService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class FinanceToolsSummaryTest {

    private final FinanceTools tools = new FinanceTools(mock(ProfileService.class), new SipCalculator(),
            new LumpsumCalculator(), new LoanCalculator(), new RetirementCalculator(), new GoalCalculator(), new PrepayVsInvestCalculator(), new EmergencyFundCalculator(),
            null, new PendingChanges());

    private static Map<String, Range> byField(List<Range> summary) {
        return summary.stream().collect(Collectors.toMap(Range::field, Function.identity()));
    }

    @Test
    void retirementSummaryGivesTheRangesTheModelWouldOtherwiseCompute() {
        var set = tools.calculateRetirementPlan(50, 30_000, 31, 60_000.0, 1_500_000.0, null, null, null, null, null);
        Map<String, Range> s = byField(set.summary());

        Range additional = s.get("additionalMonthlyInvestmentNeeded");
        assertEquals(34_661.65, additional.min().doubleValue(), 0.05);
        assertEquals(83_399.77, additional.max().doubleValue(), 0.05);
        assertEquals("₹34,662", additional.minReadable());
        assertEquals("₹83,400", additional.maxReadable());

        Range total = s.get("totalMonthlyInvestmentNeeded");
        assertEquals(64_661.65, total.min().doubleValue(), 0.05);
        assertEquals(113_399.77, total.max().doubleValue(), 0.05);
        assertEquals("₹1,13,400 (1.13 lakh)", total.maxReadable());

        Range projected = s.get("projectedCorpus");
        assertEquals(22_033_166.59, projected.min().doubleValue(), 0.5);
        assertEquals(37_216_219.09, projected.max().doubleValue(), 0.5);

        Range required = s.get("requiredCorpus");
        assertEquals(65_288_776.65, required.min().doubleValue(), 0.5);
        assertEquals(required.min(), required.max());
    }

    @Test
    void sipSummaryCoversAllScenarios() {
        var set = tools.calculateSip(30_000, 20, null, null, null);
        Range fv = byField(set.summary()).get("futureValue");
        assertEquals(17_179_801, fv.min().doubleValue(), 1.0);
        assertEquals(27_595_721, fv.max().doubleValue(), 1.0);
        // The gap the model kept computing itself ("about X less at 8%").
        assertEquals(0, fv.max().subtract(fv.min()).compareTo(fv.difference()));
        assertEquals(10_415_920, fv.difference().doubleValue(), 2.0);
        assertTrue(fv.differenceReadable().endsWith("crore)"));
    }

    @Test
    void lumpsumDifferenceIsTheGapBetweenBestAndWorstScenario() {
        var set = tools.calculateLumpsum(100_000, 10, null, null);
        Range fv = byField(set.summary()).get("futureValue");
        assertEquals(94_692, fv.difference().doubleValue(), 1.0); // 3,10,585 - 2,15,892
        assertEquals("₹94,692", fv.differenceReadable());
    }

    @Test
    void lumpsumReturnsTheRealGainSoTheModelNeverSubtractsIt() {
        // Golden case c: the model wrote "real gain about ₹73,429" by subtracting 1,00,000 from ₹1,73,429.
        var r = tools.calculateLumpsum(100_000, 10, List.of(12.0), null).scenarios().get(0).result();
        assertEquals(173_429, r.futureValueInTodaysRupees().doubleValue(), 1.0);
        assertEquals(0, r.futureValueInTodaysRupees().subtract(BigDecimal.valueOf(100_000))
                .compareTo(r.estimatedGainsInTodaysRupees()));
        // Below inflation the real gain is a loss, not clamped to zero.
        var low = tools.calculateLumpsum(100_000, 10, List.of(4.0), null).scenarios().get(0).result();
        assertTrue(low.estimatedGainsInTodaysRupees().signum() < 0);
    }
}
