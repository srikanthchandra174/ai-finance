package com.example.aifinance.calculation;

import static com.example.aifinance.calculation.InvalidCalculationInputException.require;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Retirement corpus planning.
 *
 * <p>Method:
 * <ol>
 *   <li>Inflate today's monthly expense to the retirement date.</li>
 *   <li>Required corpus = present value, at retirement, of yearly withdrawals that grow with
 *       inflation, withdrawn at the start of each retirement year, while the remaining corpus
 *       earns the post-retirement return. Withdrawing a year in advance is slightly conservative.</li>
 *   <li>Projected corpus = existing corpus grown at the pre-retirement return + current SIP.</li>
 *   <li>If there is a shortfall, compute the extra monthly SIP needed (same step-up rule).</li>
 * </ol>
 */
public class RetirementCalculator {

    private final SipCalculator sip = new SipCalculator();

    public record Input(
            int currentAge,
            int retirementAge,
            int lifeExpectancy,
            double currentMonthlyExpense,
            double inflationPercent,
            double preRetirementReturnPercent,
            double postRetirementReturnPercent,
            double currentCorpus,
            double currentMonthlyInvestment,
            double annualStepUpPercent) {

        public Input {
            require(currentAge >= 18 && currentAge < 100, "Current age must be between 18 and 99.");
            require(retirementAge > currentAge, "Retirement age must be after current age.");
            require(lifeExpectancy > retirementAge && lifeExpectancy <= 110,
                    "Life expectancy must be after retirement age and at most 110.");
            require(currentMonthlyExpense > 0, "Monthly expense must be positive.");
            require(inflationPercent >= 0 && inflationPercent <= 30, "Inflation must be between 0% and 30%.");
            require(preRetirementReturnPercent > -50 && preRetirementReturnPercent <= 30,
                    "Pre-retirement return must be between -50% and 30%.");
            require(postRetirementReturnPercent > -50 && postRetirementReturnPercent <= 30,
                    "Post-retirement return must be between -50% and 30%.");
            require(currentCorpus >= 0, "Current corpus cannot be negative.");
            require(currentMonthlyInvestment >= 0, "Monthly investment cannot be negative.");
            require(annualStepUpPercent >= 0 && annualStepUpPercent <= 50, "Step-up must be between 0% and 50%.");
        }
    }

    public record Result(
            int yearsToRetirement,
            int yearsInRetirement,
            BigDecimal monthlyExpenseAtRetirement,
            BigDecimal requiredCorpus,
            BigDecimal projectedCorpus,
            BigDecimal shortfall,
            BigDecimal additionalMonthlyInvestmentNeeded,
            // Current monthly investment + additional needed: the full SIP to run from now on.
            BigDecimal totalMonthlyInvestmentNeeded,
            boolean onTrack,
            String requiredCorpusReadable,
            String projectedCorpusReadable,
            String additionalMonthlyInvestmentNeededReadable,
            String totalMonthlyInvestmentNeededReadable,
            List<String> assumptions) {
    }

    /**
     * Two retirement plans at the same assumed returns and inflation. Every gap is plan B minus plan A
     * (negative when plan A is higher), so the model quotes it instead of subtracting the two plans itself.
     */
    public record Comparison(
            Result planA,
            Result planB,
            int retirementAgeGap,
            BigDecimal requiredCorpusGap,
            BigDecimal projectedCorpusGap,
            BigDecimal shortfallGap,
            BigDecimal additionalMonthlyInvestmentNeededGap,
            BigDecimal totalMonthlyInvestmentNeededGap,
            // The plan that needs the smaller total monthly investment, and how much less it needs (positive).
            PlanChoice lowerTotalMonthlyInvestment,
            BigDecimal totalMonthlyInvestmentSaving,
            String totalMonthlyInvestmentSavingReadable,
            String requiredCorpusGapReadable,
            String shortfallGapReadable) {
    }

    public Comparison compare(Input a, Input b) {
        require(a.preRetirementReturnPercent() == b.preRetirementReturnPercent()
                        && a.postRetirementReturnPercent() == b.postRetirementReturnPercent()
                        && a.inflationPercent() == b.inflationPercent(),
                "Both plans must use the same returns and inflation.");
        Result ra = calculate(a);
        Result rb = calculate(b);
        BigDecimal required = rb.requiredCorpus().subtract(ra.requiredCorpus());
        BigDecimal shortfall = rb.shortfall().subtract(ra.shortfall());
        BigDecimal total = rb.totalMonthlyInvestmentNeeded().subtract(ra.totalMonthlyInvestmentNeeded());
        return new Comparison(ra, rb, b.retirementAge() - a.retirementAge(), required,
                rb.projectedCorpus().subtract(ra.projectedCorpus()), shortfall,
                rb.additionalMonthlyInvestmentNeeded().subtract(ra.additionalMonthlyInvestmentNeeded()), total,
                PlanChoice.smaller(total), total.abs(), Money.inr(total.abs().doubleValue()),
                Money.inr(required.doubleValue()), Money.inr(shortfall.doubleValue()));
    }

    public Result calculate(Input in) {
        int years = in.retirementAge() - in.currentAge();
        int retiredYears = in.lifeExpectancy() - in.retirementAge();
        int months = years * 12;
        double f = in.inflationPercent() / 100.0;
        double rPost = in.postRetirementReturnPercent() / 100.0;

        double monthlyExpenseAtRetirement = in.currentMonthlyExpense() * Math.pow(1 + f, years);
        double firstYearWithdrawal = monthlyExpenseAtRetirement * 12;

        double required = 0;
        double growthRatio = (1 + f) / (1 + rPost);
        for (int k = 0; k < retiredYears; k++) {
            required += firstYearWithdrawal * Math.pow(growthRatio, k);
        }

        double fromCorpus = LumpsumCalculator.futureValue(in.currentCorpus(), in.preRetirementReturnPercent(),
                months, RateConvention.EFFECTIVE_ANNUAL);
        SipCalculator.Input sipTemplate = new SipCalculator.Input(in.currentMonthlyInvestment(),
                in.preRetirementReturnPercent(), months, in.annualStepUpPercent(), in.inflationPercent(),
                RateConvention.EFFECTIVE_ANNUAL, PaymentTiming.BEGINNING_OF_MONTH);
        double fromSip = sip.simulate(sipTemplate, in.currentMonthlyInvestment())[1];
        double projected = fromCorpus + fromSip;

        double shortfall = Math.max(0, required - projected);
        BigDecimal extraSip = shortfall > 0 ? sip.requiredMonthlyAmount(shortfall, sipTemplate) : Money.of(0);
        BigDecimal totalSip = Money.of(in.currentMonthlyInvestment()).add(extraSip);

        List<String> assumptions = new ArrayList<>();
        assumptions.add(String.format(Locale.ROOT, "Inflation %.2f%% a year, before and after retirement.",
                in.inflationPercent()));
        assumptions.add(String.format(Locale.ROOT,
                "Return before retirement %.2f%% a year (CAGR), after retirement %.2f%% a year. Neither is guaranteed.",
                in.preRetirementReturnPercent(), in.postRetirementReturnPercent()));
        assumptions.add(String.format(Locale.ROOT, "Money must last until age %d (%d years of retirement).",
                in.lifeExpectancy(), retiredYears));
        assumptions.add("Your spending in retirement equals today's spending, adjusted for inflation.");
        assumptions.add("Withdrawals are taken at the start of each retirement year (slightly conservative).");
        assumptions.add("Ignores tax on withdrawals, pension income and large one-off expenses.");
        if (in.annualStepUpPercent() > 0) {
            assumptions.add(String.format(Locale.ROOT, "Monthly investment grows %.2f%% every year.",
                    in.annualStepUpPercent()));
        }

        return new Result(years, retiredYears, Money.of(monthlyExpenseAtRetirement), Money.of(required),
                Money.of(projected), Money.of(shortfall), extraSip, totalSip, shortfall == 0,
                Money.inr(required), Money.inr(projected), Money.inr(extraSip.doubleValue()),
                Money.inr(totalSip.doubleValue()), List.copyOf(assumptions));
    }
}
