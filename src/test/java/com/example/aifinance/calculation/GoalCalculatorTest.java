package com.example.aifinance.calculation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Expected values come from closed-form formulas written out here, not from the calculator's own code. */
class GoalCalculatorTest {

    private final GoalCalculator calc = new GoalCalculator();

    // Daughter's college: ₹25 lakh in today's rupees, 12 years away, 6% cost inflation, 10% return,
    // ₹3 lakh already saved, nothing invested monthly yet.
    private GoalCalculator.Input college(RateConvention c) {
        return new GoalCalculator.Input(2_500_000, 144, 6, 10, 300_000, 0, 0, c);
    }

    /** Monthly rate and the future value of ₹1 a month for n months, paid at the start of each month. */
    private static double monthlyRate(RateConvention c, double annualPercent) {
        return c == RateConvention.EFFECTIVE_ANNUAL
                ? Math.pow(1 + annualPercent / 100, 1.0 / 12) - 1
                : annualPercent / 100 / 12;
    }

    private static double annuityDue(double i, int n) {
        return (Math.pow(1 + i, n) - 1) / i * (1 + i);
    }

    @ParameterizedTest
    @EnumSource(RateConvention.class)
    void shortfallSipAndOneTimeAmountMatchTheClosedForm(RateConvention c) {
        var r = calc.calculate(college(c));
        double i = monthlyRate(c, 10);
        double target = 2_500_000 * Math.pow(1.06, 12);
        double growth = Math.pow(1 + i, 144);
        double projected = 300_000 * growth;
        double shortfall = target - projected;

        assertEquals(144, r.monthsToGoal());
        assertEquals(5_030_491.18, r.targetAmountAtGoalDate().doubleValue(), 0.01); // 25 lakh x 1.06^12
        assertEquals(target, r.targetAmountAtGoalDate().doubleValue(), 0.01);
        assertEquals(projected, r.projectedAmount().doubleValue(), 0.01);
        assertEquals(shortfall, r.shortfall().doubleValue(), 0.01);
        assertEquals(0, r.surplus().signum());
        assertEquals(shortfall / annuityDue(i, 144), r.additionalMonthlyInvestmentNeeded().doubleValue(), 0.01);
        assertEquals(r.additionalMonthlyInvestmentNeeded(), r.totalMonthlyInvestmentNeeded());
        assertEquals(shortfall / growth, r.oneTimeInvestmentNeededToday().doubleValue(), 0.01);
        assertFalse(r.onTrack());
    }

    @Test
    void theTwoConventionsDifferForTheSameRate() {
        // Dividing 10% by 12 compounds to about 10.47% a year, so less is needed each month.
        var effective = calc.calculate(college(RateConvention.EFFECTIVE_ANNUAL));
        var nominal = calc.calculate(college(RateConvention.NOMINAL_MONTHLY));
        assertTrue(nominal.additionalMonthlyInvestmentNeeded()
                .compareTo(effective.additionalMonthlyInvestmentNeeded()) < 0);
    }

    @Test
    void theTotalMonthlyAmountActuallyReachesTheTarget() {
        // ₹5,000 a month is already going to the goal, stepped up 10% a year.
        var in = new GoalCalculator.Input(2_500_000, 144, 6, 10, 300_000, 5_000, 10, null);
        var r = calc.calculate(in);
        assertEquals(0, r.totalMonthlyInvestmentNeeded()
                .compareTo(r.additionalMonthlyInvestmentNeeded().add(Money.of(5_000))));

        double fromSaved = 300_000 * Math.pow(1.10, 12);
        double fromTotalSip = new SipCalculator().simulate(new SipCalculator.Input(0, 10, 144, 10, 6, null, null),
                r.totalMonthlyInvestmentNeeded().doubleValue())[1];
        assertEquals(r.targetAmountAtGoalDate().doubleValue(), fromSaved + fromTotalSip, 1.0);
    }

    @Test
    void enoughSavedMeansOnTrackWithNothingMoreNeeded() {
        var r = calc.calculate(new GoalCalculator.Input(2_500_000, 144, 6, 10, 2_000_000, 0, 0, null));
        assertTrue(r.onTrack());
        assertEquals(0, r.shortfall().signum());
        assertEquals(0, r.additionalMonthlyInvestmentNeeded().signum());
        assertEquals(0, r.oneTimeInvestmentNeededToday().signum());
        // 20 lakh x 1.1^12 minus 25 lakh x 1.06^12
        assertEquals(2_000_000 * Math.pow(1.1, 12) - 2_500_000 * Math.pow(1.06, 12),
                r.surplus().doubleValue(), 0.01);
    }

    @Test
    void zeroInflationKeepsTheTargetInTodaysRupees() {
        var r = calc.calculate(new GoalCalculator.Input(1_000_000, 60, 0, 8, 0, 0, 0, null));
        assertEquals(1_000_000, r.targetAmountAtGoalDate().doubleValue(), 0.001);
    }

    @Test
    void assumptionsStateTheCostInflationAndReturn() {
        var r = calc.calculate(college(null));
        assertTrue(r.assumptions().stream().anyMatch(a -> a.contains("6.00%")));
        assertTrue(r.assumptions().stream().anyMatch(a -> a.contains("10.00%") && a.contains("Not guaranteed")));
    }

    @Test
    void rejectsInputsThatCannotBePlanned() {
        assertThrows(InvalidCalculationInputException.class,
                () -> new GoalCalculator.Input(0, 144, 6, 10, 0, 0, 0, null));
        assertThrows(InvalidCalculationInputException.class,
                () -> new GoalCalculator.Input(1_000_000, 0, 6, 10, 0, 0, 0, null));
        assertThrows(InvalidCalculationInputException.class,
                () -> new GoalCalculator.Input(1_000_000, 12, 6, 10, -1, 0, 0, null));
    }
}
