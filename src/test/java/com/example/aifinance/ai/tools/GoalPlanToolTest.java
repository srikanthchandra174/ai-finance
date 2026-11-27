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

/** calculateGoalPlan: where each input comes from, and that the model gets ranges instead of doing arithmetic. */
class GoalPlanToolTest {

    private ProfileService profile;
    private FinanceTools tools;

    @BeforeEach
    void setUp() {
        profile = mock(ProfileService.class);
        tools = new FinanceTools(profile, new SipCalculator(), new LumpsumCalculator(), new LoanCalculator(),
                new RetirementCalculator(), new GoalCalculator(), new PrepayVsInvestCalculator(), new EmergencyFundCalculator(), null,
                new PendingChanges());
    }

    private void profileHasGoals(FinancialGoal... goals) {
        when(profile.profile()).thenReturn(new ProfileView(new UserView(null, null, (short) 0, null), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(goals), null, List.of()));
    }

    private static FinancialGoal goal(String name, long targetToday, LocalDate date, long saved, String inflation) {
        FinancialGoal g = new FinancialGoal();
        g.setName(name);
        g.setType(GoalType.CHILD_EDUCATION);
        g.setTargetAmountToday(BigDecimal.valueOf(targetToday));
        g.setTargetDate(date);
        g.setCurrentAmount(BigDecimal.valueOf(saved));
        g.setInflationRate(new BigDecimal(inflation));
        return g;
    }

    private static Map<String, Range> byField(List<Range> summary) {
        return summary.stream().collect(Collectors.toMap(Range::field, Function.identity()));
    }

    @Test
    void adHocGoalRunsThreeScenariosWithRanges() {
        // "College will cost ₹25 lakh in today's money, in 12 years. I've saved ₹3 lakh."
        var set = tools.calculateGoalPlan(null, 2_500_000.0, 12, 300_000.0, null, null, null, null);
        assertEquals(3, set.scenarios().size());
        assertEquals("user: 2500000.0", set.inputsUsed().get("targetAmountToday"));
        assertEquals("default: 6.0", set.inputsUsed().get("inflationPercent"));
        assertEquals("default: 0.0", set.inputsUsed().get("currentMonthlyInvestment"));

        Map<String, Range> s = byField(set.summary());
        // Same cost in every scenario: it depends on inflation, not on the return.
        assertEquals(0, s.get("targetAmountAtGoalDate").difference().signum());
        assertEquals(5_030_491.18, s.get("targetAmountAtGoalDate").max().doubleValue(), 0.01);
        Range sip = s.get("additionalMonthlyInvestmentNeeded");
        assertEquals(12_534.09, sip.min().doubleValue(), 0.01); // at 12%
        assertEquals(18_001.87, sip.max().doubleValue(), 0.01); // at 8%
        assertEquals(1_302_869.52, set.scenarios().get(1).result().oneTimeInvestmentNeededToday().doubleValue(), 0.01);
    }

    @Test
    void savedGoalSuppliesTargetDateSavingsAndItsOwnInflation() {
        LocalDate date = LocalDate.now().plusMonths(120);
        profileHasGoals(goal("Riya college", 2_000_000, date, 100_000, "8.000"));
        var set = tools.calculateGoalPlan("riya COLLEGE", null, null, null, null, null, List.of(10.0), null);

        var r = set.scenarios().get(0).result();
        assertEquals(120, r.monthsToGoal());
        assertEquals(2_000_000 * Math.pow(1.08, 10), r.targetAmountAtGoalDate().doubleValue(), 0.01);
        assertEquals(100_000 * Math.pow(1.10, 10), r.projectedAmount().doubleValue(), 0.01);
        assertEquals("profile goal: 8.0", set.inputsUsed().get("inflationPercent"));
        assertTrue(set.inputsUsed().get("monthsToGoal").contains(date.toString()));
    }

    @Test
    void userValuesOverrideTheSavedGoal() {
        profileHasGoals(goal("Riya college", 2_000_000, LocalDate.now().plusYears(10), 100_000, "8.000"));
        var set = tools.calculateGoalPlan("Riya college", 3_000_000.0, 5, null, null, 6.0, null, null);
        assertEquals("user: 3000000.0", set.inputsUsed().get("targetAmountToday"));
        assertEquals(60, set.scenarios().get(0).result().monthsToGoal());
        assertEquals("profile goal: 100000.0", set.inputsUsed().get("currentAmount"));
    }

    @Test
    void missingTargetOrDateOrUnknownGoalAsksTheUserInsteadOfGuessing() {
        var noTarget = assertThrows(IllegalArgumentException.class,
                () -> tools.calculateGoalPlan(null, null, 12, null, null, null, null, null));
        assertTrue(noTarget.getMessage().contains("Do not suggest an amount"));
        assertThrows(IllegalArgumentException.class,
                () -> tools.calculateGoalPlan(null, 2_500_000.0, null, null, null, null, null, null));

        profileHasGoals(goal("House", 5_000_000, LocalDate.now().plusYears(5), 0, "6.000"));
        var unknown = assertThrows(IllegalArgumentException.class,
                () -> tools.calculateGoalPlan("College", null, null, null, null, null, null, null));
        assertTrue(unknown.getMessage().contains("[House]"));
    }

    @Test
    void aSavedGoalDateThatHasPassedIsReported() {
        profileHasGoals(goal("Car", 800_000, LocalDate.now().minusDays(1), 0, "6.000"));
        assertThrows(IllegalArgumentException.class,
                () -> tools.calculateGoalPlan("Car", null, null, null, null, null, null, null));
    }
}
