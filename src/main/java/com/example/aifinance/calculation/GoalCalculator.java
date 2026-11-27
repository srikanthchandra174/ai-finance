package com.example.aifinance.calculation;

import static com.example.aifinance.calculation.InvalidCalculationInputException.require;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Planning for one goal with a target date: a child's education, a house down payment, a car.
 *
 * <p>Method:
 * <ol>
 *   <li>Inflate the target from today's rupees to the goal date at the goal's cost inflation.</li>
 *   <li>Projected amount = money already saved for the goal, grown at the assumed return, plus the
 *       current monthly investment toward it (same step-up rule as the SIP calculator).</li>
 *   <li>If there is a shortfall: the extra monthly investment that closes it, and, as an alternative,
 *       the one-time amount invested today that would close it.</li>
 * </ol>
 */
public class GoalCalculator {

    private final SipCalculator sip = new SipCalculator();

    public record Input(
            double targetAmountToday,
            int months,
            double inflationPercent,
            double annualReturnPercent,
            double currentAmount,
            double currentMonthlyInvestment,
            double annualStepUpPercent,
            RateConvention rateConvention) {

        public Input {
            require(targetAmountToday > 0, "Target amount must be positive.");
            require(months >= 1 && months <= SipCalculator.MAX_MONTHS,
                    "The goal date must be between 1 month and 100 years away.");
            require(inflationPercent >= 0 && inflationPercent <= 30, "Inflation must be between 0% and 30%.");
            require(annualReturnPercent > -50 && annualReturnPercent <= 30, "Return must be between -50% and 30%.");
            require(currentAmount >= 0, "Amount already saved cannot be negative.");
            require(currentMonthlyInvestment >= 0, "Monthly investment cannot be negative.");
            require(annualStepUpPercent >= 0 && annualStepUpPercent <= 50, "Step-up must be between 0% and 50%.");
            if (rateConvention == null) {
                rateConvention = RateConvention.EFFECTIVE_ANNUAL;
            }
        }
    }

    public record Result(
            int monthsToGoal,
            // The target in rupees of the goal date: what the goal will actually cost then.
            BigDecimal targetAmountAtGoalDate,
            BigDecimal projectedAmount,
            BigDecimal shortfall,
            // Ahead of the target; 0 when there is a shortfall.
            BigDecimal surplus,
            // ON TOP of the current monthly investment toward this goal.
            BigDecimal additionalMonthlyInvestmentNeeded,
            // Current monthly investment + additional: the full monthly amount to run from now on.
            BigDecimal totalMonthlyInvestmentNeeded,
            // Alternative to the additional SIP: one amount invested today that closes the shortfall.
            BigDecimal oneTimeInvestmentNeededToday,
            boolean onTrack,
            String targetAmountAtGoalDateReadable,
            String projectedAmountReadable,
            String additionalMonthlyInvestmentNeededReadable,
            String totalMonthlyInvestmentNeededReadable,
            String oneTimeInvestmentNeededTodayReadable,
            List<String> assumptions) {
    }

    public Result calculate(Input in) {
        double years = in.months() / 12.0;
        double target = in.targetAmountToday() * Math.pow(1 + in.inflationPercent() / 100.0, years);

        double growthOfOneRupee = LumpsumCalculator.futureValue(1, in.annualReturnPercent(), in.months(),
                in.rateConvention());
        double fromSaved = in.currentAmount() * growthOfOneRupee;
        SipCalculator.Input template = new SipCalculator.Input(in.currentMonthlyInvestment(),
                in.annualReturnPercent(), in.months(), in.annualStepUpPercent(), in.inflationPercent(),
                in.rateConvention(), PaymentTiming.BEGINNING_OF_MONTH);
        double fromSip = sip.simulate(template, in.currentMonthlyInvestment())[1];
        double projected = fromSaved + fromSip;

        double shortfall = Math.max(0, target - projected);
        double surplus = Math.max(0, projected - target);
        BigDecimal extraSip = shortfall > 0 ? sip.requiredMonthlyAmount(shortfall, template) : Money.of(0);
        BigDecimal totalSip = Money.of(in.currentMonthlyInvestment()).add(extraSip);
        BigDecimal oneTime = Money.of(shortfall / growthOfOneRupee);

        List<String> assumptions = new ArrayList<>();
        assumptions.add(String.format(Locale.ROOT,
                "The goal's cost rises %.2f%% a year until the goal date. Costs such as education or property can "
                        + "rise faster or slower than general inflation.", in.inflationPercent()));
        assumptions.add(String.format(Locale.ROOT, "Assumed return of %.2f%% a year (%s). Not guaranteed.",
                in.annualReturnPercent(), SipCalculator.describe(in.rateConvention())));
        assumptions.add("Monthly investments are made at the start of each month.");
        if (in.annualStepUpPercent() > 0) {
            assumptions.add(String.format(Locale.ROOT, "Monthly investment grows %.2f%% every year.",
                    in.annualStepUpPercent()));
        }
        assumptions.add("Money already saved stays invested for this goal at the same return.");
        assumptions.add("Ignores taxes, exit loads and the risk of a market fall just before the goal date.");

        return new Result(in.months(), Money.of(target), Money.of(projected), Money.of(shortfall),
                Money.of(surplus), extraSip, totalSip, oneTime, shortfall == 0, Money.inr(target),
                Money.inr(projected), Money.inr(extraSip.doubleValue()), Money.inr(totalSip.doubleValue()),
                Money.inr(oneTime.doubleValue()), List.copyOf(assumptions));
    }
}
