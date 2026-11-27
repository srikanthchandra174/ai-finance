package com.example.aifinance.calculation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.aifinance.calculation.LoanCalculator.PrepaymentStrategy;
import org.junit.jupiter.api.Test;

/** ₹10 lakh at 8.5% for 20 years = ₹8,678 EMI, the figure bank EMI calculators publish. */
class LoanCalculatorTest {

    private final LoanCalculator calc = new LoanCalculator();

    @Test
    void emiMatchesBankCalculators() {
        assertEquals(8_678.23, calc.emi(1_000_000, 8.5, 240), 0.01);
        assertEquals(44_986.30, calc.emi(5_000_000, 9, 240), 0.01);
    }

    @Test
    void totalInterestEqualsEmiTimesTenureMinusPrincipal() {
        var r = calc.calculateEmi(1_000_000, 8.5, 240);
        assertEquals(1_082_775.76, r.totalInterest().doubleValue(), 0.05);
    }

    @Test
    void amortizationEndsAtZeroAndPrincipalSumsToLoan() {
        var rows = calc.amortization(1_000_000, 8.5, 240);
        assertEquals(240, rows.size());
        assertEquals(0.0, rows.getLast().balance().doubleValue(), 0.01);
        double principal = rows.stream().mapToDouble(r -> r.principal().doubleValue()).sum();
        assertEquals(1_000_000, principal, 1.0); // rounding each row to paise
    }

    @Test
    void zeroInterestLoan() {
        assertEquals(10_000, calc.emi(120_000, 0, 12), 1e-9);
    }

    @Test
    void lumpSumPrepaymentReducingTenure() {
        var r = calc.analysePrepayment(new LoanCalculator.PrepaymentInput(
                3_000_000, 8.5, 240, 0, 500_000, 12, PrepaymentStrategy.REDUCE_TENURE));
        assertEquals(240, r.withoutPrepayment().monthsToClose());
        assertEquals(3_248_327.28, r.withoutPrepayment().totalInterest().doubleValue(), 0.05);
        assertEquals(167, r.withPrepayment().monthsToClose());
        assertEquals(1_834_580.92, r.withPrepayment().totalInterest().doubleValue(), 0.05);
        assertEquals(73, r.monthsSaved());
    }

    @Test
    void lumpSumPrepaymentReducingEmi() {
        var r = calc.analysePrepayment(new LoanCalculator.PrepaymentInput(
                3_000_000, 8.5, 240, 0, 500_000, 12, PrepaymentStrategy.REDUCE_EMI));
        assertEquals(240, r.withPrepayment().monthsToClose());
        assertEquals(21_607.47, r.withPrepayment().finalEmi().doubleValue(), 0.01);
        assertEquals(2_738_919.26, r.withPrepayment().totalInterest().doubleValue(), 0.05);
    }

    @Test
    void reducingTenureSavesMoreInterestThanReducingEmi() {
        var tenure = calc.analysePrepayment(new LoanCalculator.PrepaymentInput(
                3_000_000, 8.5, 240, 0, 500_000, 12, PrepaymentStrategy.REDUCE_TENURE));
        var emi = calc.analysePrepayment(new LoanCalculator.PrepaymentInput(
                3_000_000, 8.5, 240, 0, 500_000, 12, PrepaymentStrategy.REDUCE_EMI));
        assertTrue(tenure.interestSaved().compareTo(emi.interestSaved()) > 0);
    }

    @Test
    void extraMonthlyPayment() {
        var r = calc.analysePrepayment(new LoanCalculator.PrepaymentInput(
                3_000_000, 8.5, 240, 5_000, 0, 0, null));
        assertEquals(164, r.withPrepayment().monthsToClose());
        assertEquals(2_075_271.41, r.withPrepayment().totalInterest().doubleValue(), 0.05);
    }

    @Test
    void rejectsLumpSumOutsideTenure() {
        assertThrows(InvalidCalculationInputException.class, () -> new LoanCalculator.PrepaymentInput(
                3_000_000, 8.5, 240, 0, 100_000, 300, null));
    }
}
