package com.example.aifinance.ai.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.aifinance.ai.tools.FinanceTools.Range;
import com.example.aifinance.calculation.EmergencyFundCalculator;
import com.example.aifinance.calculation.GoalCalculator;
import com.example.aifinance.calculation.LoanCalculator;
import com.example.aifinance.calculation.LumpsumCalculator;
import com.example.aifinance.calculation.PlanChoice;
import com.example.aifinance.calculation.PrepayVsInvestCalculator;
import com.example.aifinance.calculation.RetirementCalculator;
import com.example.aifinance.calculation.SipCalculator;
import com.example.aifinance.common.model.Enums.GoalType;
import com.example.aifinance.profile.FinancialGoal;
import com.example.aifinance.profile.ProfileDtos.ProfileView;
import com.example.aifinance.profile.ProfileDtos.UserView;
import com.example.aifinance.profile.ProfileService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** compareRetirementPlans and compareGoalPlans: inputs resolved like the single-plan tools, gaps from Java. */
class ComparePlansToolTest {

    private ProfileService profile;
    private FinanceTools tools;

    @BeforeEach
    void setUp() {
        profile = mock(ProfileService.class);
        tools = new FinanceTools(profile, new SipCalculator(), new LumpsumCalculator(), new LoanCalculator(),
                new RetirementCalculator(), new GoalCalculator(), new PrepayVsInvestCalculator(),
                new EmergencyFundCalculator(), null, new PendingChanges());
    }

    private static Map<String, Range> byField(List<Range> summary) {
        return summary.stream().collect(Collectors.toMap(Range::field, Function.identity()));
    }

    @Test
    void retireAtFiftyOrFiftyFiveMatchesTwoSinglePlans() {
        var set = tools.compareRetirementPlans(50, 30_000, 55, 30_000, null, null, 31, 60_000.0, 1_500_000.0,
                null, null, null, null);
        var at50 = tools.calculateRetirementPlan(50, 30_000, 31, 60_000.0, 1_500_000.0, null, null, null, null, null);
        var at55 = tools.calculateRetirementPlan(55, 30_000, 31, 60_000.0, 1_500_000.0, null, null, null, null, null);
        for (int k = 0; k < 3; k++) {
            var c = set.scenarios().get(k).result();
            assertEquals(at50.scenarios().get(k).result(), c.planA());
            assertEquals(at55.scenarios().get(k).result(), c.planB());
            assertEquals(PlanChoice.PLAN_B, c.lowerTotalMonthlyInvestment());
        }
        Map<String, Range> s = byField(set.summary());
        assertEquals(11_288_186.42, s.get("requiredCorpusGap").max().doubleValue(), 0.01);
        assertEquals(113_399.77, s.get("planATotalMonthlyInvestmentNeeded").max().doubleValue(), 0.05);
        assertEquals("default: 85.0", set.inputsUsed().get("lifeExpectancy"));
        assertTrue(set.notes().stream().anyMatch(n -> n.contains("retire at different ages")));
    }

    @Test
    void retirementComparisonAsksForAMissingAge() {
        when(profile.profile()).thenReturn(new ProfileView(new UserView(null, null, (short) 0, null), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), null, List.of()));
        var e = assertThrows(IllegalArgumentException.class, () -> tools.compareRetirementPlans(50, 30_000, 55,
                30_000, null, null, null, 60_000.0, 1_500_000.0, null, null, null, null));
        assertTrue(e.getMessage().contains("Current age is unknown"));
    }

    @Test
    void houseInFiveOrSevenYearsFromTheChat() {
        var set = tools.compareGoalPlans(null, 5_000_000.0, 5, null, 7, 500_000.0, null, null, null,
                List.of(10.0), null);
        var c = set.scenarios().get(0).result();
        assertEquals("same as plan A", set.inputsUsed().get("planBTargetAmountToday"));
        assertEquals("same as plan A", set.inputsUsed().get("planBCurrentAmount"));
        assertEquals("user: 7", set.inputsUsed().get("planBYearsToGoal"));
        assertEquals(PlanChoice.PLAN_B, c.lowerTotalMonthlyInvestment());
        assertEquals(21_703.15, c.totalMonthlyInvestmentSaving().doubleValue(), 0.01);
        assertEquals(0, c.planA().totalMonthlyInvestmentNeeded().compareTo(tools.calculateGoalPlan(null,
                5_000_000.0, 5, 500_000.0, null, null, List.of(10.0), null).scenarios().get(0).result()
                .totalMonthlyInvestmentNeeded()));
        assertTrue(set.notes().stream().anyMatch(n -> n.contains("different goal dates")));
    }

    @Test
    void aSavedGoalSuppliesPlanAAndACheaperPlanB() {
        FinancialGoal g = new FinancialGoal();
        g.setName("House");
        g.setType(GoalType.HOUSE_PURCHASE);
        g.setTargetAmountToday(BigDecimal.valueOf(7_000_000));
        g.setTargetDate(LocalDate.now().plusYears(6));
        g.setCurrentAmount(BigDecimal.valueOf(1_000_000));
        g.setInflationRate(new BigDecimal("7.0"));
        when(profile.profile()).thenReturn(new ProfileView(new UserView(null, null, (short) 0, null), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(g), null, List.of()));

        var set = tools.compareGoalPlans("house", null, null, 5_000_000.0, null, null, null, null, null, null, null);
        assertEquals("profile goal: 7000000.0", set.inputsUsed().get("planATargetAmountToday"));
        assertEquals("profile goal: 1000000.0", set.inputsUsed().get("planACurrentAmount"));
        assertEquals("profile goal: 7.0", set.inputsUsed().get("inflationPercent"));
        assertTrue(set.inputsUsed().get("planAMonthsToGoal").endsWith(": 72 months"));
        assertEquals("same as plan A", set.inputsUsed().get("planBYearsToGoal"));
        set.scenarios().forEach(s -> assertEquals(PlanChoice.PLAN_B, s.result().lowerTotalMonthlyInvestment()));
        assertTrue(set.notes().stream().noneMatch(n -> n.contains("different goal dates")));
    }

    @Test
    void goalComparisonNeverGuessesACost() {
        var e = assertThrows(IllegalArgumentException.class,
                () -> tools.compareGoalPlans(null, null, 5, null, 7, null, null, null, null, null, null));
        assertTrue(e.getMessage().contains("Do not suggest an amount"));
    }
}
