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

    @Test
    void alwaysStatesThatReturnsAreNotGuaranteed() {
        var r = calc.calculate(SipCalculator.Input.flat(1000, 12, 12));
        assertTrue(r.assumptions().stream().anyMatch(a -> a.contains("not a guaranteed return")));
    }
}
