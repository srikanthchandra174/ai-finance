package com.example.aifinance.calculation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.aifinance.calculation.FinancialSnapshotCalculator.AssetItem;
import com.example.aifinance.calculation.FinancialSnapshotCalculator.ExpenseItem;
import com.example.aifinance.calculation.FinancialSnapshotCalculator.IncomeItem;
import com.example.aifinance.calculation.FinancialSnapshotCalculator.LiabilityItem;
import com.example.aifinance.common.model.AssetType;
import com.example.aifinance.common.model.Frequency;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RetirementAndSnapshotTest {

    // Age 31 -> retire 50 -> money lasts to 85. ₹50k/month spend today, 6% inflation,
    // 12% before / 8% after retirement, ₹10 lakh corpus, ₹30k/month SIP.
    private final RetirementCalculator.Input sample =
            new RetirementCalculator.Input(31, 50, 85, 50_000, 6, 12, 8, 1_000_000, 30_000, 0);

    @Test
    void retirementRequiredCorpusMatchesGeometricSeriesClosedForm() {
        var r = new RetirementCalculator().calculate(sample);
        assertEquals(19, r.yearsToRetirement());
        assertEquals(35, r.yearsInRetirement());
        assertEquals(47_069_321.41, r.requiredCorpus().doubleValue(), 0.5);
        assertEquals(32_909_838.24, r.projectedCorpus().doubleValue(), 0.5);
        assertEquals(14_159_483.17, r.shortfall().doubleValue(), 1.0);
        assertEquals(17_482.95, r.additionalMonthlyInvestmentNeeded().doubleValue(), 0.05);
        assertEquals(47_482.95, r.totalMonthlyInvestmentNeeded().doubleValue(), 0.05);
        assertFalse(r.onTrack());
    }

    // The real chat test case: 31 -> 50 -> 85, ₹60k/month, ₹15 lakh corpus, ₹30k SIP, 6% inflation, 7% post.
    // Expected values from an independent closed-form computation (geometric series + annuity due).
    @ParameterizedTest
    @CsvSource({
            "8,  22033166.59, 83399.77, 113399.77, '₹83,400', '₹1,13,400 (1.13 lakh)'",
            "10, 28574214.24, 56774.07,  86774.07, '₹56,774', '₹86,774'",
            "12, 37216219.09, 34661.65,  64661.65, '₹34,662', '₹64,662'"})
    void retirementTotalIsCurrentPlusAdditional(double preReturn, double projected, double additional, double total,
                                               String additionalReadable, String totalReadable) {
        var r = new RetirementCalculator().calculate(
                new RetirementCalculator.Input(31, 50, 85, 60_000, 6, preReturn, 7, 1_500_000, 30_000, 0));
        assertEquals(65_288_776.65, r.requiredCorpus().doubleValue(), 0.5);
        assertEquals(projected, r.projectedCorpus().doubleValue(), 0.5);
        assertEquals(additional, r.additionalMonthlyInvestmentNeeded().doubleValue(), 0.05);
        assertEquals(total, r.totalMonthlyInvestmentNeeded().doubleValue(), 0.05);
        assertEquals(additionalReadable, r.additionalMonthlyInvestmentNeededReadable());
        assertEquals(totalReadable, r.totalMonthlyInvestmentNeededReadable());
    }

    @Test
    void retirementOnTrackNeedsOnlyTheCurrentSip() {
        var r = new RetirementCalculator().calculate(
                new RetirementCalculator.Input(31, 50, 85, 10_000, 6, 12, 7, 5_000_000, 30_000, 0));
        assertTrue(r.onTrack());
        assertEquals(0, r.additionalMonthlyInvestmentNeeded().doubleValue(), 0.001);
        assertEquals(30_000, r.totalMonthlyInvestmentNeeded().doubleValue(), 0.001);
    }

    @Test
    void retirementWhenReturnEqualsInflationIsSimpleMultiplication() {
        var in = new RetirementCalculator.Input(40, 41, 51, 10_000, 5, 5, 5, 0, 0, 0);
        var r = new RetirementCalculator().calculate(in);
        // 10,000 * 1.05 * 12 * 10 years
        assertEquals(1_260_000.00, r.requiredCorpus().doubleValue(), 0.01);
    }

    @Test
    void retirementRejectsImpossibleAges() {
        assertThrows(InvalidCalculationInputException.class,
                () -> new RetirementCalculator.Input(50, 45, 85, 50_000, 6, 12, 8, 0, 0, 0));
    }

    @Test
    void snapshotDoesNotDoubleCountEmis() {
        var s = new FinancialSnapshotCalculator().calculate(
                List.of(new IncomeItem(120_000, Frequency.MONTHLY), new IncomeItem(120_000, Frequency.YEARLY)),
                List.of(new ExpenseItem(40_000, Frequency.MONTHLY, true),
                        new ExpenseItem(10_000, Frequency.MONTHLY, false),
                        new ExpenseItem(50_000, Frequency.ONE_TIME, false)),
                List.of(new AssetItem(AssetType.BANK_ACCOUNT, 300_000),
                        new AssetItem(AssetType.FIXED_DEPOSIT, 200_000),
                        new AssetItem(AssetType.MUTUAL_FUND, 1_000_000)),
                List.of(new LiabilityItem(2_000_000, 20_000)));

        assertEquals(130_000, s.monthlyIncome().doubleValue(), 0.001);   // 1.2L + 1.2L/12
        assertEquals(50_000, s.monthlyExpenses().doubleValue(), 0.001);  // one-time excluded
        assertEquals(60_000, s.monthlySurplus().doubleValue(), 0.001);   // 130k - 50k - 20k EMI
        assertEquals(46.15, s.savingsRatePercent().doubleValue(), 0.001);
        assertEquals(15.38, s.debtToIncomePercent().doubleValue(), 0.001);
        assertEquals(500_000, s.liquidAssets().doubleValue(), 0.001);    // mutual funds not liquid
        assertEquals(8.33, s.emergencyFundMonths().doubleValue(), 0.001); // 5L / (40k + 20k)
        assertEquals(-500_000, s.netWorth().doubleValue(), 0.001);
        assertTrue(s.missingInformation().isEmpty());
    }

    @Test
    void snapshotReportsMissingDataInsteadOfInventingRatios() {
        var s = new FinancialSnapshotCalculator().calculate(List.of(), List.of(), List.of(), List.of());
        assertNull(s.savingsRatePercent());
        assertNull(s.emergencyFundMonths());
        assertEquals(3, s.missingInformation().size());
    }

    @Test
    void emergencyFund() {
        var r = new EmergencyFundCalculator().calculate(500_000, 60_000, 6);
        assertEquals(8.33, r.monthsCovered().doubleValue(), 0.001);
        assertEquals(0, r.shortfall().doubleValue(), 0.001);
        var r2 = new EmergencyFundCalculator().calculate(200_000, 60_000, 6);
        assertEquals(160_000, r2.shortfall().doubleValue(), 0.001);
    }

    @Test
    void indianNumberFormatting() {
        assertEquals("₹999", Money.inr(999));
        assertEquals("₹12,00,000 (12.00 lakh)", Money.inr(1_200_000));
        assertEquals("₹4,70,69,321 (4.71 crore)", Money.inr(47_069_321.41));
        assertEquals("-₹5,00,000 (-5.00 lakh)", Money.inr(-500_000));
    }

    @Test
    void lumpsum() {
        var r = new LumpsumCalculator().calculate(new LumpsumCalculator.Input(100_000, 12, 120, 0, null));
        assertEquals(310_584.82, r.futureValue().doubleValue(), 0.01);
    }
}
