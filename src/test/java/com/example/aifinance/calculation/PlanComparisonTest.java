package com.example.aifinance.calculation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/**
 * Retirement and goal comparisons: each gap is exactly plan B minus plan A of the single-plan results, so the
 * comparison can never disagree with calculateRetirementPlan or calculateGoalPlan.
 */
class PlanComparisonTest {

    private final RetirementCalculator retirement = new RetirementCalculator();
    private final GoalCalculator goal = new GoalCalculator();

    private static RetirementCalculator.Input retireAt(int age, double preReturn, double monthly) {
        return new RetirementCalculator.Input(31, age, 85, 60_000, 6, preReturn, 7, 1_500_000, monthly, 0);
    }

    @Test
    void retiringAtFiftyFiveVersusFifty() {
        // Golden cases d and e: the model wrote "the corpus you need rises by ₹1.13 crore" by subtracting itself.
        var c = retirement.compare(retireAt(50, 8, 30_000), retireAt(55, 8, 30_000));
        assertEquals(65_288_776.65, c.planA().requiredCorpus().doubleValue(), 0.01);
        assertEquals(76_576_963.07, c.planB().requiredCorpus().doubleValue(), 0.01);
        assertEquals(11_288_186.42, c.requiredCorpusGap().doubleValue(), 0.01);
        assertEquals(5, c.retirementAgeGap());
        // Retiring later needs less each month: 1,13,399.77 at 50 vs 80,270.82 at 55.
        assertEquals(-33_128.95, c.totalMonthlyInvestmentNeededGap().doubleValue(), 0.01);
        assertEquals(PlanChoice.PLAN_B, c.lowerTotalMonthlyInvestment());
        assertEquals(33_128.95, c.totalMonthlyInvestmentSaving().doubleValue(), 0.01);
        assertEquals("₹33,129", c.totalMonthlyInvestmentSavingReadable());
        assertEquals(0, c.shortfallGap().compareTo(c.planB().shortfall().subtract(c.planA().shortfall())));
    }

    @Test
    void investingMoreOnTheSameDateNeedsLessOnTop() {
        var c = retirement.compare(retireAt(50, 10, 30_000), retireAt(50, 10, 40_000));
        assertEquals(0, c.requiredCorpusGap().signum()); // same date, same spending
        assertEquals(PlanChoice.ABOUT_EQUAL, c.lowerTotalMonthlyInvestment()); // the total needed is the same
        assertEquals(-10_000, c.additionalMonthlyInvestmentNeededGap().doubleValue(), 0.01);
    }

    @Test
    void retirementComparisonRefusesDifferentReturns() {
        assertThrows(InvalidCalculationInputException.class,
                () -> retirement.compare(retireAt(50, 8, 30_000), retireAt(55, 10, 30_000)));
    }

    private static GoalCalculator.Input house(int months, double preReturn) {
        return new GoalCalculator.Input(5_000_000, months, 6, preReturn, 500_000, 0, 0, null);
    }

    @Test
    void aHouseInSevenYearsVersusFive() {
        var c = goal.compare(house(60, 10), house(84, 10));
        assertEquals(6_691_127.89, c.planA().targetAmountAtGoalDate().doubleValue(), 0.01);
        assertEquals(7_518_151.29, c.planB().targetAmountAtGoalDate().doubleValue(), 0.01);
        assertEquals(new BigDecimal("827023.40"), c.targetAmountAtGoalDateGap());
        assertEquals(24, c.monthsToGoalGap());
        assertEquals(PlanChoice.PLAN_B, c.lowerTotalMonthlyInvestment());
        assertEquals(21_703.15, c.totalMonthlyInvestmentSaving().doubleValue(), 0.01); // 76,269.80 - 54,566.65
        assertEquals(-296_663.61, c.oneTimeInvestmentNeededTodayGap().doubleValue(), 0.01);
    }

    @Test
    void goalComparisonRefusesDifferentReturns() {
        assertThrows(InvalidCalculationInputException.class, () -> goal.compare(house(60, 8), house(84, 10)));
    }
}
