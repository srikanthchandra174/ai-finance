package com.example.aifinance.ai.tools;

import com.example.aifinance.calculation.Money;
import com.example.aifinance.profile.Asset;
import com.example.aifinance.profile.Expense;
import com.example.aifinance.profile.FinancialGoal;
import com.example.aifinance.profile.Income;
import com.example.aifinance.profile.InsurancePolicy;
import com.example.aifinance.profile.Liability;
import com.example.aifinance.profile.OwnedEntity;
import java.math.BigDecimal;

/**
 * Human-readable text for proposed and current profile values, with every amount in Indian format
 * ("₹12,00,000 (12.00 lakh)"), so a misread amount is obvious before the user confirms.
 */
final class ProposalText {

    private ProposalText() {
    }

    static String inr(BigDecimal v) {
        return v == null ? "not set" : Money.inr(v.doubleValue());
    }

    static String asset(Object type, BigDecimal value) {
        return type + " " + inr(value);
    }

    static String income(BigDecimal amount, Object frequency, Boolean postTax) {
        return inr(amount) + " " + frequency + (Boolean.FALSE.equals(postTax) ? " gross" : " take-home");
    }

    static String expense(Object category, BigDecimal amount, Object frequency, Boolean essential) {
        return category + " " + inr(amount) + " " + frequency
                + (Boolean.FALSE.equals(essential) ? " discretionary" : " essential");
    }

    static String loan(Object type, BigDecimal outstanding, BigDecimal rate, BigDecimal emi, Integer months) {
        return type + " outstanding " + inr(outstanding) + " at " + rate.stripTrailingZeros().toPlainString()
                + "% a year, EMI " + inr(emi) + (months == null ? "" : ", " + months + " months remaining");
    }

    static String insurance(Object type, BigDecimal sumInsured, BigDecimal premium) {
        return type + " cover " + inr(sumInsured) + (premium == null ? "" : ", premium " + inr(premium) + " a year");
    }

    static String goal(Object type, BigDecimal target, Object targetDate, BigDecimal saved) {
        return type + " target " + inr(target) + " in today's rupees by " + targetDate
                + (saved == null ? "" : ", saved so far " + inr(saved));
    }

    /** The current stored value of an item, in the same format as a proposal. */
    static String of(OwnedEntity e) {
        return switch (e) {
            case Asset a -> asset(a.getType(), a.getCurrentValue()) + " (as of " + a.getAsOfDate() + ")";
            case Income i -> income(i.getAmount(), i.getFrequency(), i.isPostTax());
            case Expense x -> expense(x.getCategory(), x.getAmount(), x.getFrequency(), x.isEssential());
            case Liability l -> loan(l.getType(), l.getOutstandingPrincipal(), l.getAnnualInterestRate(),
                    l.getMonthlyEmi(), l.getRemainingMonths()) + " (as of " + l.getAsOfDate() + ")";
            case InsurancePolicy p -> insurance(p.getType(), p.getSumInsured(), p.getAnnualPremium());
            case FinancialGoal g -> goal(g.getType(), g.getTargetAmountToday(), g.getTargetDate(), g.getCurrentAmount());
            default -> e.describe();
        };
    }
}
