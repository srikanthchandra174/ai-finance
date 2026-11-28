package com.example.aifinance.calculation;

import static com.example.aifinance.calculation.InvalidCalculationInputException.require;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Systematic Investment Plan (SIP) projections, including an optional annual step-up.
 *
 * <p>Implemented as a month-by-month simulation rather than the closed-form annuity
 * formula, because the simulation also handles step-ups. For a flat SIP it gives the
 * same answer as the closed form (verified in tests).
 */
public class SipCalculator {

    public static final int MAX_MONTHS = 100 * 12;

    public record Input(
            double monthlyAmount,
            double annualReturnPercent,
            int months,
            double annualStepUpPercent,
            double inflationPercent,
            RateConvention rateConvention,
            PaymentTiming timing) {

        public Input {
            require(monthlyAmount >= 0, "Monthly amount cannot be negative.");
            require(annualReturnPercent > -100 && annualReturnPercent <= 50,
                    "Annual return must be between -100% and 50%.");
            require(months >= 1 && months <= MAX_MONTHS, "Duration must be between 1 and 1200 months.");
            require(annualStepUpPercent >= 0 && annualStepUpPercent <= 100, "Step-up must be between 0% and 100%.");
            require(inflationPercent >= 0 && inflationPercent <= 30, "Inflation must be between 0% and 30%.");
            if (rateConvention == null) {
                rateConvention = RateConvention.EFFECTIVE_ANNUAL;
            }
            if (timing == null) {
                timing = PaymentTiming.BEGINNING_OF_MONTH;
            }
        }

        public static Input flat(double monthlyAmount, double annualReturnPercent, int months) {
            return new Input(monthlyAmount, annualReturnPercent, months, 0, 0, null, null);
        }
    }

    public record Result(
            BigDecimal totalInvested,
            BigDecimal futureValue,
            BigDecimal estimatedGains,
            BigDecimal futureValueInTodaysRupees,
            String futureValueReadable,
            List<String> assumptions) {
    }

    public Result calculate(Input in) {
        double[] totals = simulate(in, in.monthlyAmount());
        double invested = totals[0];
        double fv = totals[1];
        double real = deflate(fv, in.inflationPercent(), in.months());

        List<String> assumptions = new ArrayList<>();
        assumptions.add(String.format(java.util.Locale.ROOT,
                "Assumed return of %.2f%% a year (%s). This is an assumption, not a guaranteed return.",
                in.annualReturnPercent(), describe(in.rateConvention())));
        assumptions.add("Instalments invested at the " +
                (in.timing() == PaymentTiming.BEGINNING_OF_MONTH ? "start" : "end") + " of each month.");
        if (in.annualStepUpPercent() > 0) {
            assumptions.add(String.format(java.util.Locale.ROOT,
                    "Monthly amount increases by %.2f%% every 12 months.", in.annualStepUpPercent()));
        }
        assumptions.add(String.format(java.util.Locale.ROOT,
                "Today's-rupees value uses %.2f%% annual inflation.", in.inflationPercent()));
        assumptions.add("Ignores taxes, exit loads and fund expense ratios beyond what the return assumption includes.");

        return new Result(Money.of(invested), Money.of(fv), Money.of(fv - invested), Money.of(real),
                Money.inr(fv), List.copyOf(assumptions));
    }

    /**
     * Two SIP plans at the same assumed return. Every gap is plan B minus plan A (negative when plan A is
     * higher), so the model quotes it instead of subtracting the two results itself.
     */
    public record Comparison(
            Result planA,
            Result planB,
            // Starting monthly amount of plan B minus plan A.
            BigDecimal monthlyAmountGap,
            BigDecimal totalInvestedGap,
            BigDecimal futureValueGap,
            BigDecimal futureValueInTodaysRupeesGap,
            BigDecimal estimatedGainsGap,
            // Which plan ends with more in today's rupees, and by how much (always positive).
            PlanChoice higherInTodaysRupees,
            BigDecimal advantageInTodaysRupees,
            String advantageInTodaysRupeesReadable,
            String futureValueGapReadable,
            String totalInvestedGapReadable,
            String monthlyAmountGapReadable) {
    }

    /**
     * Compares two plans. Both should use the same return and inflation, so the gap comes from the plans
     * themselves (amount, duration, step-up), not from the assumptions.
     */
    public Comparison compare(Input a, Input b) {
        require(a.annualReturnPercent() == b.annualReturnPercent() && a.inflationPercent() == b.inflationPercent()
                        && a.rateConvention() == b.rateConvention() && a.timing() == b.timing(),
                "Both plans must use the same return, inflation and conventions.");
        Result ra = calculate(a);
        Result rb = calculate(b);
        BigDecimal invested = rb.totalInvested().subtract(ra.totalInvested());
        BigDecimal fv = rb.futureValue().subtract(ra.futureValue());
        BigDecimal real = rb.futureValueInTodaysRupees().subtract(ra.futureValueInTodaysRupees());
        BigDecimal gains = rb.estimatedGains().subtract(ra.estimatedGains());
        PlanChoice higher = PlanChoice.larger(real);
        BigDecimal monthly = Money.of(b.monthlyAmount()).subtract(Money.of(a.monthlyAmount()));
        return new Comparison(ra, rb, monthly, invested, fv, real, gains, higher, real.abs(),
                Money.inr(real.abs().doubleValue()), Money.inr(fv.doubleValue()), Money.inr(invested.doubleValue()),
                Money.inr(monthly.doubleValue()));
    }

    /**
     * Starting monthly amount needed to reach {@code targetAmount}.
     * Because the future value is linear in the starting amount, the answer is exact:
     * required = target / FV(starting amount of 1).
     */
    public BigDecimal requiredMonthlyAmount(double targetAmount, Input template) {
        require(targetAmount > 0, "Target amount must be positive.");
        double fvOfOneRupee = simulate(template, 1.0)[1];
        return Money.of(targetAmount / fvOfOneRupee);
    }

    /** Returns {totalInvested, futureValue}. */
    double[] simulate(Input in, double startingMonthlyAmount) {
        double i = in.rateConvention().monthlyRate(in.annualReturnPercent());
        double stepUp = in.annualStepUpPercent() / 100.0;
        double balance = 0;
        double invested = 0;
        double instalment = startingMonthlyAmount;
        for (int m = 0; m < in.months(); m++) {
            if (m > 0 && m % 12 == 0) {
                instalment *= (1 + stepUp);
            }
            invested += instalment;
            if (in.timing() == PaymentTiming.BEGINNING_OF_MONTH) {
                balance = (balance + instalment) * (1 + i);
            } else {
                balance = balance * (1 + i) + instalment;
            }
        }
        return new double[] {invested, balance};
    }

    static double deflate(double amount, double inflationPercent, int months) {
        return amount / Math.pow(1 + inflationPercent / 100.0, months / 12.0);
    }

    static String describe(RateConvention c) {
        return c == RateConvention.EFFECTIVE_ANNUAL
                ? "treated as annual CAGR"
                : "divided by 12 for a monthly rate, like most online SIP calculators";
    }
}
