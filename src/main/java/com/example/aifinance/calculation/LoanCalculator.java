package com.example.aifinance.calculation;

import static com.example.aifinance.calculation.InvalidCalculationInputException.require;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Loan EMI, amortization schedule and prepayment analysis.
 *
 * <p>Indian banks quote loan rates as nominal annual rates with monthly rests,
 * so the monthly rate here is always annualRate / 12 (RateConvention.NOMINAL_MONTHLY).
 */
public class LoanCalculator {

    private static final double CLOSED = 0.005; // balance below half a paisa counts as repaid

    public enum PrepaymentStrategy {
        /** Keep paying the same EMI, finish earlier. Usually saves more interest. */
        REDUCE_TENURE,
        /** Keep the end date, recalculate a lower EMI after the lump sum. */
        REDUCE_EMI
    }

    public record EmiResult(BigDecimal emi, BigDecimal totalInterest, BigDecimal totalPayment, String emiReadable) {
    }

    public record AmortizationRow(int month, BigDecimal payment, BigDecimal principal, BigDecimal interest,
                                  BigDecimal balance) {
    }

    public record PrepaymentInput(
            double outstandingPrincipal,
            double annualInterestPercent,
            int remainingMonths,
            double extraMonthlyPayment,
            double lumpSumAmount,
            int lumpSumMonth,
            PrepaymentStrategy strategy) {

        public PrepaymentInput {
            require(outstandingPrincipal > 0, "Outstanding principal must be positive.");
            require(annualInterestPercent >= 0 && annualInterestPercent <= 60, "Interest rate must be between 0% and 60%.");
            require(remainingMonths >= 1 && remainingMonths <= 600, "Remaining tenure must be between 1 and 600 months.");
            require(extraMonthlyPayment >= 0, "Extra monthly payment cannot be negative.");
            require(lumpSumAmount >= 0, "Lump sum cannot be negative.");
            require(lumpSumAmount == 0 || (lumpSumMonth >= 1 && lumpSumMonth <= remainingMonths),
                    "Lump sum month must fall within the remaining tenure.");
            if (strategy == null) {
                strategy = PrepaymentStrategy.REDUCE_TENURE;
            }
        }
    }

    public record LoanOutcome(BigDecimal startingEmi, BigDecimal finalEmi, int monthsToClose,
                              BigDecimal totalInterest) {
    }

    public record PrepaymentResult(LoanOutcome withoutPrepayment, LoanOutcome withPrepayment,
                                   BigDecimal interestSaved, int monthsSaved, String interestSavedReadable,
                                   List<String> assumptions) {
    }

    public double emi(double principal, double annualInterestPercent, int months) {
        require(principal > 0, "Principal must be positive.");
        require(months >= 1 && months <= 600, "Tenure must be between 1 and 600 months.");
        require(annualInterestPercent >= 0 && annualInterestPercent <= 60, "Interest rate must be between 0% and 60%.");
        double i = RateConvention.NOMINAL_MONTHLY.monthlyRate(annualInterestPercent);
        if (i == 0) {
            return principal / months;
        }
        double factor = Math.pow(1 + i, months);
        return principal * i * factor / (factor - 1);
    }

    public EmiResult calculateEmi(double principal, double annualInterestPercent, int months) {
        double emi = emi(principal, annualInterestPercent, months);
        double totalInterest = sum(schedule(principal, annualInterestPercent, months), true);
        return new EmiResult(Money.of(emi), Money.of(totalInterest), Money.of(principal + totalInterest),
                Money.inr(emi));
    }

    public List<AmortizationRow> amortization(double principal, double annualInterestPercent, int months) {
        List<AmortizationRow> rows = new ArrayList<>();
        for (double[] r : schedule(principal, annualInterestPercent, months)) {
            rows.add(new AmortizationRow((int) r[0], Money.of(r[1]), Money.of(r[2]), Money.of(r[3]), Money.of(r[4])));
        }
        return rows;
    }

    /** Rows of {month, payment, principalPart, interestPart, closingBalance}. */
    private List<double[]> schedule(double principal, double annualInterestPercent, int months) {
        double i = RateConvention.NOMINAL_MONTHLY.monthlyRate(annualInterestPercent);
        double emi = emi(principal, annualInterestPercent, months);
        double balance = principal;
        List<double[]> rows = new ArrayList<>(months);
        for (int m = 1; m <= months && balance > CLOSED; m++) {
            double interest = balance * i;
            double payment = (m == months) ? balance + interest : Math.min(emi, balance + interest);
            double principalPart = payment - interest;
            balance -= principalPart;
            rows.add(new double[] {m, payment, principalPart, interest, Math.max(balance, 0)});
        }
        return rows;
    }

    private static double sum(List<double[]> rows, boolean interest) {
        double total = 0;
        for (double[] r : rows) {
            total += interest ? r[3] : r[1];
        }
        return total;
    }

    public PrepaymentResult analysePrepayment(PrepaymentInput in) {
        LoanOutcome base = simulate(in.outstandingPrincipal(), in.annualInterestPercent(), in.remainingMonths(),
                0, 0, 0, PrepaymentStrategy.REDUCE_TENURE);
        LoanOutcome with = simulate(in.outstandingPrincipal(), in.annualInterestPercent(), in.remainingMonths(),
                in.extraMonthlyPayment(), in.lumpSumAmount(), in.lumpSumMonth(), in.strategy());
        double saved = base.totalInterest().doubleValue() - with.totalInterest().doubleValue();
        return new PrepaymentResult(base, with, Money.of(saved), base.monthsToClose() - with.monthsToClose(),
                Money.inr(saved), List.of(
                        "Interest rate stays fixed for the rest of the loan (floating rates will change this).",
                        "No prepayment penalty or charges (RBI bars these on floating-rate loans to individuals, "
                                + "but check your loan agreement for fixed-rate loans).",
                        "Does not compare against investing the same money instead; comparePrepayVsInvest does that."));
    }

    private LoanOutcome simulate(double principal, double annualPercent, int months, double extraMonthly,
                                 double lumpSum, int lumpSumMonth, PrepaymentStrategy strategy) {
        double i = RateConvention.NOMINAL_MONTHLY.monthlyRate(annualPercent);
        double emi = emi(principal, annualPercent, months);
        double startingEmi = emi;
        double balance = principal;
        double totalInterest = 0;
        int m = 0;
        while (balance > CLOSED && m < months) {
            m++;
            double interest = balance * i;
            totalInterest += interest;
            double payment = Math.min(emi + extraMonthly, balance + interest);
            balance = balance + interest - payment;
            if (m == lumpSumMonth && lumpSum > 0 && balance > CLOSED) {
                balance -= Math.min(lumpSum, balance);
                if (strategy == PrepaymentStrategy.REDUCE_EMI && balance > CLOSED && m < months) {
                    emi = emi(balance, annualPercent, months - m);
                }
            }
        }
        return new LoanOutcome(Money.of(startingEmi), Money.of(emi), m, Money.of(totalInterest));
    }
}
