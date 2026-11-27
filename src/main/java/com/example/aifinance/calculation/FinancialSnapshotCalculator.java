package com.example.aifinance.calculation;

import com.example.aifinance.common.model.AssetType;
import com.example.aifinance.common.model.Frequency;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Net worth, cash flow, savings rate, debt-to-income and emergency fund from the stored profile.
 *
 * <p>Rules (kept explicit so the numbers are explainable):
 * <ul>
 *   <li>Expenses must NOT include loan EMIs. EMIs come from liabilities, so they are never counted twice.</li>
 *   <li>One-time incomes and expenses are excluded from monthly cash flow.</li>
 *   <li>Emergency fund = liquid assets / essential monthly spend (essential expenses + EMIs).</li>
 *   <li>Net worth includes all assets, including a home you live in.</li>
 * </ul>
 */
public class FinancialSnapshotCalculator {

    public record IncomeItem(double amount, Frequency frequency) {
    }

    public record ExpenseItem(double amount, Frequency frequency, boolean essential) {
    }

    public record AssetItem(AssetType type, double value) {
    }

    public record LiabilityItem(double outstanding, double monthlyEmi) {
    }

    public record Snapshot(
            BigDecimal totalAssets,
            BigDecimal totalLiabilities,
            BigDecimal netWorth,
            BigDecimal monthlyIncome,
            BigDecimal monthlyExpenses,
            BigDecimal monthlyEmi,
            BigDecimal monthlySurplus,
            BigDecimal savingsRatePercent,
            BigDecimal debtToIncomePercent,
            BigDecimal liquidAssets,
            BigDecimal essentialMonthlySpend,
            BigDecimal emergencyFundMonths,
            String netWorthReadable,
            List<String> missingInformation,
            List<String> rules) {
    }

    public Snapshot calculate(List<IncomeItem> incomes, List<ExpenseItem> expenses,
                              List<AssetItem> assets, List<LiabilityItem> liabilities) {
        double income = incomes.stream().mapToDouble(x -> x.frequency().toMonthly(x.amount())).sum();
        double spend = expenses.stream().mapToDouble(x -> x.frequency().toMonthly(x.amount())).sum();
        double essential = expenses.stream().filter(ExpenseItem::essential)
                .mapToDouble(x -> x.frequency().toMonthly(x.amount())).sum();
        double totalAssets = assets.stream().mapToDouble(AssetItem::value).sum();
        double liquid = assets.stream().filter(a -> a.type().isLiquid()).mapToDouble(AssetItem::value).sum();
        double debt = liabilities.stream().mapToDouble(LiabilityItem::outstanding).sum();
        double emi = liabilities.stream().mapToDouble(LiabilityItem::monthlyEmi).sum();

        double surplus = income - spend - emi;
        double essentialWithEmi = essential + emi;

        List<String> missing = new ArrayList<>();
        if (incomes.isEmpty()) {
            missing.add("No income recorded, so savings rate and debt-to-income cannot be calculated.");
        }
        if (expenses.isEmpty()) {
            missing.add("No expenses recorded, so surplus and emergency fund months are not meaningful.");
        } else if (essential == 0) {
            missing.add("No expense is marked essential, so emergency fund months cannot be calculated.");
        }
        if (assets.isEmpty()) {
            missing.add("No assets recorded.");
        }

        return new Snapshot(
                Money.of(totalAssets),
                Money.of(debt),
                Money.of(totalAssets - debt),
                Money.of(income),
                Money.of(spend),
                Money.of(emi),
                Money.of(surplus),
                income > 0 ? Money.percent(surplus / income * 100) : null,
                income > 0 ? Money.percent(emi / income * 100) : null,
                Money.of(liquid),
                Money.of(essentialWithEmi),
                essentialWithEmi > 0 ? Money.percent(liquid / essentialWithEmi) : null,
                Money.inr(totalAssets - debt),
                List.copyOf(missing),
                List.of(
                        "Expenses exclude loan EMIs; EMIs come from the liabilities list.",
                        "Savings rate = (income - expenses - EMIs) / income, using take-home income as entered.",
                        "Liquid assets = bank accounts, fixed deposits and liquid funds only.",
                        "Emergency fund months = liquid assets / (essential expenses + EMIs).",
                        "One-time incomes and expenses are excluded from monthly figures.",
                        "Net worth includes every asset, including the home you live in."));
    }
}
