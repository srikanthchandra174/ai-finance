package com.example.aifinance.calculation;

import static com.example.aifinance.calculation.InvalidCalculationInputException.require;

import java.math.BigDecimal;
import java.util.List;

/** One-time investment growth. Also used by the retirement calculator for the existing corpus. */
public class LumpsumCalculator {

    public record Input(double amount, double annualReturnPercent, int months, double inflationPercent,
                        RateConvention rateConvention) {
        public Input {
            require(amount >= 0, "Amount cannot be negative.");
            require(annualReturnPercent > -100 && annualReturnPercent <= 50,
                    "Annual return must be between -100% and 50%.");
            require(months >= 0 && months <= SipCalculator.MAX_MONTHS, "Duration must be between 0 and 1200 months.");
            require(inflationPercent >= 0 && inflationPercent <= 30, "Inflation must be between 0% and 30%.");
            if (rateConvention == null) {
                rateConvention = RateConvention.EFFECTIVE_ANNUAL;
            }
        }
    }

    /**
     * {@code estimatedGainsInTodaysRupees} is the inflation-adjusted gain (today's-rupees value minus the amount
     * invested today); it can be negative when the return is below inflation. Provided so the model never
     * subtracts the two itself.
     */
    public record Result(BigDecimal futureValue, BigDecimal estimatedGains, BigDecimal futureValueInTodaysRupees,
                         BigDecimal estimatedGainsInTodaysRupees, String futureValueReadable,
                         List<String> assumptions) {
    }

    public Result calculate(Input in) {
        double fv = futureValue(in.amount(), in.annualReturnPercent(), in.months(), in.rateConvention());
        double real = SipCalculator.deflate(fv, in.inflationPercent(), in.months());
        return new Result(Money.of(fv), Money.of(fv - in.amount()), Money.of(real), Money.of(real - in.amount()),
                Money.inr(fv), List.of(
                String.format(java.util.Locale.ROOT, "Assumed return of %.2f%% a year (%s). Not guaranteed.",
                        in.annualReturnPercent(), SipCalculator.describe(in.rateConvention())),
                String.format(java.util.Locale.ROOT, "Today's-rupees value uses %.2f%% annual inflation.",
                        in.inflationPercent())));
    }

    static double futureValue(double amount, double annualReturnPercent, int months, RateConvention c) {
        return amount * Math.pow(1 + c.monthlyRate(annualReturnPercent), months);
    }
}
