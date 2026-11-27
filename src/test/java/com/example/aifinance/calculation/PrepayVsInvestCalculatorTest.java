package com.example.aifinance.calculation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.aifinance.calculation.PrepayVsInvestCalculator.Better;
import org.junit.jupiter.api.Test;

/** Expected values come from identities and closed forms, not from the calculator's own loop. */
class PrepayVsInvestCalculatorTest {

    private final PrepayVsInvestCalculator calc = new PrepayVsInvestCalculator();

    // Home loan: ₹40 lakh left at 8.5% for 15 years; ₹5 lakh bonus to use now.
    private PrepayVsInvestCalculator.Input homeLoan(double investReturn, RateConvention c) {
        return new PrepayVsInvestCalculator.Input(4_000_000, 8.5, 180, 500_000, 0, investReturn, c);
    }

    @Test
    void earningExactlyTheLoanRateMakesBothOptionsEqual() {
        // A rupee prepaid saves 8.5%/12 a month; a rupee invested at 8.5%/12 a month earns the same.
        var r = calc.calculate(homeLoan(8.5, RateConvention.NOMINAL_MONTHLY));
        assertEquals(0, r.investingAdvantage().doubleValue(), 1.0);
        assertEquals(Better.ABOUT_EQUAL, r.betterOption());
    }

    @Test
    void breakEvenIsTheLoanRateExpressedAsAnEffectiveAnnualReturn() {
        double expected = (Math.pow(1 + 0.085 / 12, 12) - 1) * 100; // 8.84%
        assertEquals(expected, calc.breakEvenReturnPercent(homeLoan(10, RateConvention.EFFECTIVE_ANNUAL))
                .doubleValue(), 0.01);
        // Under the divide-by-12 convention it is the loan rate itself.
        assertEquals(8.5, calc.breakEvenReturnPercent(homeLoan(10, RateConvention.NOMINAL_MONTHLY))
                .doubleValue(), 0.01);
    }

    @Test
    void lowReturnsFavourPrepayingAndHighReturnsFavourInvesting() {
        var low = calc.calculate(homeLoan(6, null));
        var high = calc.calculate(homeLoan(12, null));
        assertEquals(Better.PREPAY, low.betterOption());
        assertTrue(low.investingAdvantage().signum() < 0);
        assertEquals(Better.INVEST, high.betterOption());
        assertTrue(high.investingAdvantage().signum() > 0);
        assertEquals(0, high.advantageOfBetterOption().compareTo(high.investingAdvantage()));
        assertEquals(0, low.advantageOfBetterOption().compareTo(low.investingAdvantage().negate()));
    }

    @Test
    void investingTheLumpSumGrowsItForTheWholeLoanTerm() {
        var r = calc.calculate(homeLoan(10, null));
        assertEquals(500_000 * Math.pow(1.10, 15), r.wealthAtLoanEndIfInvest().doubleValue(), 1.0);
        // The difference reported is exactly the gap between the two wealth figures.
        assertEquals(0, r.wealthAtLoanEndIfInvest().subtract(r.wealthAtLoanEndIfPrepay())
                .compareTo(r.investingAdvantage()));
    }

    @Test
    void extraMonthlyPrepaymentMatchesTheLoanCalculator() {
        // Same loan, ₹10,000 extra every month, no lump sum: interest and tenure must match analysePrepayment.
        var r = calc.calculate(new PrepayVsInvestCalculator.Input(4_000_000, 8.5, 180, 0, 10_000, 10, null));
        var loan = new LoanCalculator().analysePrepayment(new LoanCalculator.PrepaymentInput(4_000_000, 8.5, 180,
                10_000, 0, 0, LoanCalculator.PrepaymentStrategy.REDUCE_TENURE));
        assertEquals(loan.interestSaved().doubleValue(), r.interestSavedByPrepaying().doubleValue(), 0.05);
        assertEquals(loan.withPrepayment().monthsToClose(), r.monthsToCloseIfPrepay());
        assertEquals(loan.monthsSaved(), r.monthsSavedByPrepaying());
    }

    @Test
    void interestPaidIfInvestingIsTheNormalScheduleInterest() {
        var r = calc.calculate(homeLoan(10, null));
        var normal = new LoanCalculator().calculateEmi(4_000_000, 8.5, 180);
        assertEquals(normal.totalInterest().doubleValue(), r.interestPaidIfInvest().doubleValue(), 0.05);
        assertEquals(normal.emi(), r.emi());
    }

    @Test
    void aLumpSumLargerThanTheLoanClosesItAndInvestsTheRest() {
        var r = calc.calculate(new PrepayVsInvestCalculator.Input(300_000, 9, 24, 500_000, 0, 10, null));
        assertEquals(0, r.monthsToCloseIfPrepay());
        assertEquals(0, r.interestPaidIfPrepay().signum());
        // ₹2 lakh left over plus the whole EMI every month, all invested.
        assertTrue(r.wealthAtLoanEndIfPrepay().doubleValue() > 200_000 * Math.pow(1.10, 2));
    }

    @Test
    void noBreakEvenWhenTheLoanIsInterestFree() {
        // At 0% interest any positive return beats prepaying, so no return in 0..30% balances them except 0.
        var in = new PrepayVsInvestCalculator.Input(1_000_000, 0, 60, 100_000, 0, 8, null);
        var b = calc.breakEvenReturnPercent(in);
        assertTrue(b == null || b.doubleValue() < 0.01);
        assertEquals(Better.INVEST, calc.calculate(in).betterOption());
    }

    @Test
    void aVeryExpensiveLoanHasNoBreakEvenWithinTheRange() {
        assertNull(calc.breakEvenReturnPercent(new PrepayVsInvestCalculator.Input(500_000, 36, 36, 100_000, 0, 10,
                null)));
    }

    @Test
    void rejectsComparisonsWithNothingToCompare() {
        assertThrows(InvalidCalculationInputException.class,
                () -> new PrepayVsInvestCalculator.Input(4_000_000, 8.5, 180, 0, 0, 10, null));
        assertThrows(InvalidCalculationInputException.class,
                () -> new PrepayVsInvestCalculator.Input(0, 8.5, 180, 100_000, 0, 10, null));
    }
}
