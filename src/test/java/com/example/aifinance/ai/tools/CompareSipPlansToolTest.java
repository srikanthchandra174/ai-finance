package com.example.aifinance.ai.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import com.example.aifinance.ai.tools.FinanceTools.Range;
import com.example.aifinance.calculation.EmergencyFundCalculator;
import com.example.aifinance.calculation.GoalCalculator;
import com.example.aifinance.calculation.LoanCalculator;
import com.example.aifinance.calculation.LumpsumCalculator;
import com.example.aifinance.calculation.PlanChoice;
import com.example.aifinance.calculation.PrepayVsInvestCalculator;
import com.example.aifinance.calculation.RetirementCalculator;
import com.example.aifinance.calculation.SipCalculator;
import com.example.aifinance.profile.ProfileService;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** compareSipPlans: same returns for both plans, gaps computed in Java, defaults listed. */
class CompareSipPlansToolTest {

    private final FinanceTools tools = new FinanceTools(mock(ProfileService.class), new SipCalculator(),
            new LumpsumCalculator(), new LoanCalculator(), new RetirementCalculator(), new GoalCalculator(),
            new PrepayVsInvestCalculator(), new EmergencyFundCalculator(), null, new PendingChanges());

    private static Map<String, Range> byField(List<Range> summary) {
        return summary.stream().collect(Collectors.toMap(Range::field, Function.identity()));
    }

    @Test
    void twoPlansAcrossTheDefaultScenarios() {
        var set = tools.compareSipPlans(30_000, 20, 40_000, 15, null, null, null, null);
        assertEquals(3, set.scenarios().size());
        assertEquals("default: [8.0, 10.0, 12.0]", set.inputsUsed().get("returnScenarios"));
        assertEquals("default: 0.0", set.inputsUsed().get("planBAnnualStepUpPercent"));
        assertEquals("default: 6.0", set.inputsUsed().get("inflationPercent"));

        // Plan A in each scenario is exactly what calculateSip returns for it.
        var sip = tools.calculateSip(30_000, 20, null, null, null);
        for (int k = 0; k < 3; k++) {
            assertEquals(0, set.scenarios().get(k).result().planA().futureValue()
                    .compareTo(sip.scenarios().get(k).result().futureValue()));
        }
        Map<String, Range> s = byField(set.summary());
        assertEquals(0, s.get("planAFutureValue").max().compareTo(sip.summary().stream()
                .filter(r -> r.field().equals("futureValue")).findFirst().orElseThrow().max()));
        assertEquals(0, s.get("totalInvestedGap").difference().signum()); // 72 lakh in both plans
        assertTrue(set.notes().stream().anyMatch(n -> n.contains("different numbers of years")));
    }

    @Test
    void stepUpVersusFlatOnTheSameDuration() {
        var set = tools.compareSipPlans(10_000, 10, 10_000, 10, null, 10.0, List.of(12.0), null);
        var c = set.scenarios().get(0).result();
        assertEquals(1_028_539.58, c.futureValueGap().doubleValue(), 0.02); // 32,68,898.48 - 22,40,358.90
        assertEquals(PlanChoice.PLAN_B, c.higherInTodaysRupees());
        assertEquals("user: 10.0", set.inputsUsed().get("planBAnnualStepUpPercent"));
        assertTrue(set.notes().stream().noneMatch(n -> n.contains("different numbers of years")));
    }
}
