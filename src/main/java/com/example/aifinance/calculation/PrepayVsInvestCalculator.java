package com.example.aifinance.calculation;

import static com.example.aifinance.calculation.InvalidCalculationInputException.require;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;

/**
 * Prepay a loan, or invest the same money instead?
 *
 * <p>Both options spend exactly the same cash every month (the EMI plus any extra amount) and are compared on
 * the date the loan would have ended without prepayment, when both are debt-free:
 * <ul>
 *   <li><b>Prepay</b>: the lump sum goes into the loan today and the extra amount is added to every EMI, so the
 *       loan closes early. From then on the whole monthly budget is invested.</li>
 *   <li><b>Invest</b>: the loan runs as scheduled. The lump sum is invested today and the extra amount every
 *       month.</li>
 * </ul>
 * The answer is the difference in invested wealth on that date. The loan uses monthly rests at rate / 12
 * (how Indian banks quote loans); the investment return follows {@link RateConvention}.
 */
public class PrepayVsInvestCalculator {

    private static final double CLOSED = 0.005;

    private final LoanCalculator loan = new LoanCalculator();

    public record Input(
            double outstandingPrincipal,
            double loanInterestPercent,
            int remainingMonths,
            double lumpSumAmount,
            double extraMonthlyAmount,
            double investmentReturnPercent,
            RateConvention rateConvention) {

        public Input {
            require(outstandingPrincipal > 0, "Outstanding principal must be positive.");
            require(loanInterestPercent >= 0 && loanInterestPercent <= 60, "Interest rate must be between 0% and 60%.");
            require(remainingMonths >= 1 && remainingMonths <= 600, "Remaining tenure must be between 1 and 600 months.");
            require(lumpSumAmount >= 0 && extraMonthlyAmount >= 0, "Amounts cannot be negative.");
            require(lumpSumAmount > 0 || extraMonthlyAmount > 0, "Give a lump sum, an extra monthly amount, or both.");
            require(investmentReturnPercent > -50 && investmentReturnPercent <= 30,
                    "Investment return must be between -50% and 30%.");
            if (rateConvention == null) {
                rateConvention = RateConvention.EFFECTIVE_ANNUAL;
            }
        }
    }

    public enum Better { PREPAY, INVEST, ABOUT_EQUAL }

    public record Result(
            BigDecimal emi,
            int monthsToCloseIfPrepay,
            int monthsSavedByPrepaying,
            BigDecimal interestPaidIfPrepay,
            BigDecimal interestPaidIfInvest,
            BigDecimal interestSavedByPrepaying,
            // Invested wealth on the original loan end date; the loan is fully repaid in both cases by then.
            BigDecimal wealthAtLoanEndIfPrepay,
            BigDecimal wealthAtLoanEndIfInvest,
            // Positive: investing ends ahead by this much. Negative: prepaying does.
            BigDecimal investingAdvantage,
            // The same gap as a positive amount, with the option that wins it in betterOption.
            BigDecimal advantageOfBetterOption,
            Better betterOption,
            String wealthAtLoanEndIfPrepayReadable,
            String wealthAtLoanEndIfInvestReadable,
            String advantageOfBetterOptionReadable,
            String interestSavedByPrepayingReadable) {
    }

    private record Outcome(double wealth, double interest, int monthsToClose) {
    }

    public Result calculate(Input in) {
        double emi = loan.emi(in.outstandingPrincipal(), in.loanInterestPercent(), in.remainingMonths());
        Outcome prepay = run(in, emi, true, in.investmentReturnPercent());
        Outcome invest = run(in, emi, false, in.investmentReturnPercent());
        double advantage = invest.wealth() - prepay.wealth();
        Better better = Math.abs(advantage) < 1 ? Better.ABOUT_EQUAL : advantage > 0 ? Better.INVEST : Better.PREPAY;
        double saved = invest.interest() - prepay.interest();
        return new Result(Money.of(emi), prepay.monthsToClose(), in.remainingMonths() - prepay.monthsToClose(),
                Money.of(prepay.interest()), Money.of(invest.interest()), Money.of(saved),
                Money.of(prepay.wealth()), Money.of(invest.wealth()), Money.of(advantage),
                Money.of(Math.abs(advantage)), better, Money.inr(prepay.wealth()), Money.inr(invest.wealth()),
                Money.inr(Math.abs(advantage)), Money.inr(saved));
    }

    /**
     * The investment return (same convention as the input) at which both options end equal: investing wins above
     * it, prepaying below it. Null if no return between 0% and 30% balances them.
     */
    public BigDecimal breakEvenReturnPercent(Input in) {
        double emi = loan.emi(in.outstandingPrincipal(), in.loanInterestPercent(), in.remainingMonths());
        double lo = 0;
        double hi = 30;
        if (gap(in, emi, lo) > 0 || gap(in, emi, hi) < 0) {
            return null;
        }
        for (int k = 0; k < 60; k++) {
            double mid = (lo + hi) / 2;
            if (gap(in, emi, mid) < 0) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        return BigDecimal.valueOf((lo + hi) / 2).setScale(2, java.math.RoundingMode.HALF_UP);
    }

    public List<String> assumptions(Input in) {
        return List.of(
                String.format(Locale.ROOT, "Loan rate %.2f%% a year with monthly rests, fixed for the rest of the "
                        + "loan. A floating rate that changes will change the answer.", in.loanInterestPercent()),
                "Both options spend the same amount every month (EMI plus any extra) and are compared on the date the "
                        + "loan would have ended without prepayment, when both are debt-free.",
                "Prepaying shortens the tenure and keeps the EMI; after the loan closes, the whole monthly amount "
                        + "is invested at the same assumed return.",
                String.format(Locale.ROOT, "Investment return of %.2f%% a year is an assumption (%s), not a "
                        + "guarantee; the loan interest saved by prepaying is certain.",
                        in.investmentReturnPercent(), SipCalculator.describe(in.rateConvention())),
                "Ignores taxes: tax deductions on loan interest and principal, and tax on investment gains, can "
                        + "change the result. Check how they apply to you.",
                "Ignores prepayment charges; check your loan agreement.");
    }

    private double gap(Input in, double emi, double investReturn) {
        return run(in, emi, false, investReturn).wealth() - run(in, emi, true, investReturn).wealth();
    }

    private static Outcome run(Input in, double emi, boolean prepay, double investReturn) {
        double loanRate = RateConvention.NOMINAL_MONTHLY.monthlyRate(in.loanInterestPercent());
        double investRate = in.rateConvention().monthlyRate(investReturn);
        double budget = emi + in.extraMonthlyAmount();

        double balance = in.outstandingPrincipal();
        double wealth = 0;
        if (prepay) {
            balance -= Math.min(in.lumpSumAmount(), balance);
            wealth = in.lumpSumAmount() - (in.outstandingPrincipal() - balance); // any lump sum beyond the balance
        } else {
            wealth = in.lumpSumAmount();
        }
        double interestPaid = 0;
        int closedAt = balance > CLOSED ? in.remainingMonths() : 0;
        for (int m = 1; m <= in.remainingMonths(); m++) {
            double payment = 0;
            if (balance > CLOSED) {
                double interest = balance * loanRate;
                interestPaid += interest;
                double due = prepay ? budget : emi;
                payment = (m == in.remainingMonths()) ? balance + interest : Math.min(due, balance + interest);
                balance = balance + interest - payment;
                if (balance <= CLOSED && prepay) {
                    closedAt = m;
                }
            }
            // Whatever of this month's budget did not go to the loan is invested at the end of the month.
            wealth = wealth * (1 + investRate) + (budget - payment);
        }
        return new Outcome(wealth, interestPaid, closedAt);
    }
}
