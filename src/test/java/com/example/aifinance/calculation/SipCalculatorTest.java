package com.example.aifinance.calculation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Expected values come from an independent closed-form implementation (annuity formula),
 * not from this class's month-by-month loop. Two of them also match published calculators:
 * ₹10,000/month, 12%, 10 years, r/12, start-of-month = ₹23,23,391.
 */
class SipCalculatorTest {

    private final SipCalculator calc = new SipCalculator();

    @Test
    void matchesPopularOnlineCalculatorWhenUsingNominalMonthlyRate() {
        var in = new SipCalculator.Input(10_000, 12, 120, 0, 0,
                RateConvention.NOMINAL_MONTHLY, PaymentTiming.BEGINNING_OF_MONTH);
        var r = calc.calculate(in);
        assertEquals(2_323_390.76, r.futureValue().doubleValue(), 0.01);
        assertEquals(1_200_000.00, r.totalInvested().doubleValue(), 0.001);
    }

    @Test
    void effectiveAnnualConventionGivesLowerCorpusThanNominal() {
        var r = calc.calculate(SipCalculator.Input.flat(10_000, 12, 120));
        assertEquals(2_240_358.90, r.futureValue().doubleValue(), 0.01);
    }

    @Test
    void twentyYearSipAtTwelvePercentCagr() {
        var r = calc.calculate(SipCalculator.Input.flat(30_000, 12, 240));
        assertEquals(27_595_720.67, r.futureValue().doubleValue(), 0.01);
    }

    @Test
    void endOfMonthTiming() {
        var in = new SipCalculator.Input(30_000, 10, 240, 0, 0,
                RateConvention.EFFECTIVE_ANNUAL, PaymentTiming.END_OF_MONTH);
        assertEquals(21_547_776.84, calc.calculate(in).futureValue().doubleValue(), 0.01);
    }

    @Test
    void annualStepUp() {
        var in = new SipCalculator.Input(10_000, 12, 120, 10, 0,
                RateConvention.EFFECTIVE_ANNUAL, PaymentTiming.BEGINNING_OF_MONTH);
        assertEquals(3_268_898.48, calc.calculate(in).futureValue().doubleValue(), 0.01);
    }

    @Test
    void zeroReturnJustAddsUpContributions() {
        var r = calc.calculate(SipCalculator.Input.flat(5_000, 0, 24));
        assertEquals(120_000.00, r.futureValue().doubleValue(), 0.001);
        assertEquals(0.00, r.estimatedGains().doubleValue(), 0.001);
    }

    @Test
    void inflationAdjustedValueIsLowerThanNominal() {
        var in = new SipCalculator.Input(30_000, 12, 240, 0, 6, null, null);
        var r = calc.calculate(in);
        // 27,595,720.67 / 1.06^20
        assertEquals(8_604_476.15, r.futureValueInTodaysRupees().doubleValue(), 0.05);
    }

    @Test
    void requiredMonthlyAmountRoundTrips() {
        var template = SipCalculator.Input.flat(1, 12, 240);
        double required = calc.requiredMonthlyAmount(27_595_720.67, template).doubleValue();
        assertEquals(30_000.00, required, 0.01);
    }

    @Test
    void rejectsNonsenseInput() {
        assertThrows(InvalidCalculationInputException.class, () -> SipCalculator.Input.flat(-1, 12, 12));
        assertThrows(InvalidCalculationInputException.class, () -> SipCalculator.Input.flat(1000, 12, 0));
        assertThrows(InvalidCalculationInputException.class, () -> SipCalculator.Input.flat(1000, 80, 12));
    }

    /** Closed-form future value of a flat start-of-month SIP at an annual CAGR, independent of the loop. */
    private static double closedForm(double monthly, double annualPercent, int months) {
        double i = Math.pow(1 + annualPercent / 100, 1.0 / 12) - 1;
        return monthly * (Math.pow(1 + i, months) - 1) / i * (1 + i);
    }

    @Test
    void comparisonGapsArePlanBMinusPlanA() {
        // "₹30,000 a month for 20 years, or ₹40,000 a month for 15 years?" at 12%, 6% inflation.
        var a = new SipCalculator.Input(30_000, 12, 240, 0, 6, null, null);
        var b = new SipCalculator.Input(40_000, 12, 180, 0, 6, null, null);
        var c = calc.compare(a, b);

        assertEquals(27_595_720.67, c.planA().futureValue().doubleValue(), 0.01);
        assertEquals(closedForm(40_000, 12, 180), c.planB().futureValue().doubleValue(), 0.01);
        assertEquals(closedForm(40_000, 12, 180) - 27_595_720.67, c.futureValueGap().doubleValue(), 0.02);
        assertEquals(0, c.totalInvestedGap().compareTo(new java.math.BigDecimal("0.00"))); // 72 lakh both
        assertEquals(10_000, c.monthlyAmountGap().doubleValue(), 0.001); // quoted instead of 40,000 - 30,000
        assertEquals("₹10,000", c.monthlyAmountGapReadable());
        // The 20-year plan ends with more in today's rupees, so the today's-rupees gap is negative.
        assertTrue(c.futureValueInTodaysRupeesGap().signum() < 0);
        assertEquals(PlanChoice.PLAN_A, c.higherInTodaysRupees());
        assertEquals(0, c.advantageInTodaysRupees().compareTo(c.futureValueInTodaysRupeesGap().abs()));
        assertEquals(0, c.estimatedGainsGap().compareTo(
                c.planB().estimatedGains().subtract(c.planA().estimatedGains())));
    }

    @Test
    void stepUpPlanIsHigherAndIdenticalPlansAreEqual() {
        var flat = new SipCalculator.Input(10_000, 12, 120, 0, 6, null, null);
        var stepped = new SipCalculator.Input(10_000, 12, 120, 10, 6, null, null);
        var c = calc.compare(flat, stepped);
        assertEquals(3_268_898.48 - 2_240_358.90, c.futureValueGap().doubleValue(), 0.02);
        assertEquals(PlanChoice.PLAN_B, c.higherInTodaysRupees());

        var same = calc.compare(flat, flat);
        assertEquals(PlanChoice.ABOUT_EQUAL, same.higherInTodaysRupees());
        assertEquals(0, same.futureValueGap().signum());
    }

    @Test
    void comparisonRefusesDifferentAssumptions() {
        assertThrows(InvalidCalculationInputException.class, () -> calc.compare(
                new SipCalculator.Input(10_000, 12, 120, 0, 6, null, null),
                new SipCalculator.Input(10_000, 10, 120, 0, 6, null, null)));
    }

    @Test
    void alwaysStatesThatReturnsAreNotGuaranteed() {
        var r = calc.calculate(SipCalculator.Input.flat(1000, 12, 12));
        assertTrue(r.assumptions().stream().anyMatch(a -> a.contains("not a guaranteed return")));
    }
}
