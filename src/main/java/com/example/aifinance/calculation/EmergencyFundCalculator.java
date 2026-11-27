package com.example.aifinance.calculation;

import static com.example.aifinance.calculation.InvalidCalculationInputException.require;

import java.math.BigDecimal;
import java.util.List;

/** How many months of essential spending your liquid money covers, against a target. */
public class EmergencyFundCalculator {

    public record Result(BigDecimal monthsCovered, BigDecimal targetAmount, BigDecimal shortfall,
                         int targetMonths, String shortfallReadable, List<String> assumptions) {
    }

    public Result calculate(double liquidAssets, double essentialMonthlySpend, int targetMonths) {
        require(liquidAssets >= 0, "Liquid assets cannot be negative.");
        require(essentialMonthlySpend > 0, "Essential monthly spend must be positive.");
        require(targetMonths >= 1 && targetMonths <= 36, "Target must be between 1 and 36 months.");
        double target = essentialMonthlySpend * targetMonths;
        double shortfall = Math.max(0, target - liquidAssets);
        return new Result(Money.percent(liquidAssets / essentialMonthlySpend), Money.of(target), Money.of(shortfall),
                targetMonths, Money.inr(shortfall), List.of(
                        "Essential spend includes loan EMIs.",
                        "6 months is a common rule of thumb; single-income families and people in volatile jobs "
                                + "often keep more. This is a judgement call, not a rule."));
    }
}
