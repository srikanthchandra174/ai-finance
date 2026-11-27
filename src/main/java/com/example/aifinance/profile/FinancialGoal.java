package com.example.aifinance.profile;

import com.example.aifinance.common.model.Enums.GoalType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * A goal stores inputs only. "Required monthly investment" is deliberately not a column:
 * it depends on today's date and the current amount, so it is recalculated on every request.
 */
@Entity
@Table(name = "financial_goal")
public class FinancialGoal extends OwnedEntity {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private GoalType type;

    @Column(name = "target_amount_today", nullable = false, precision = 15, scale = 2)
    private BigDecimal targetAmountToday;

    @Column(name = "target_date", nullable = false)
    private LocalDate targetDate;

    @Column(name = "current_amount", nullable = false, precision = 15, scale = 2)
    private BigDecimal currentAmount = BigDecimal.ZERO;

    @Column(nullable = false)
    private short priority = 3;

    @Column(name = "inflation_rate", nullable = false, precision = 6, scale = 3)
    private BigDecimal inflationRate = new BigDecimal("6.000");

    @Column(name = "expected_return", nullable = false, precision = 6, scale = 3)
    private BigDecimal expectedReturn = new BigDecimal("10.000");

    @Override
    public String describe() {
        return type + " target " + targetAmountToday + " (today's rupees) by " + targetDate
                + " saved " + currentAmount + " priority " + priority;
    }

    public GoalType getType() { return type; }
    public void setType(GoalType type) { this.type = type; }
    public BigDecimal getTargetAmountToday() { return targetAmountToday; }
    public void setTargetAmountToday(BigDecimal v) { this.targetAmountToday = v; }
    public LocalDate getTargetDate() { return targetDate; }
    public void setTargetDate(LocalDate v) { this.targetDate = v; }
    public BigDecimal getCurrentAmount() { return currentAmount; }
    public void setCurrentAmount(BigDecimal v) { this.currentAmount = v; }
    public short getPriority() { return priority; }
    public void setPriority(short v) { this.priority = v; }
    public BigDecimal getInflationRate() { return inflationRate; }
    public void setInflationRate(BigDecimal v) { this.inflationRate = v; }
    public BigDecimal getExpectedReturn() { return expectedReturn; }
    public void setExpectedReturn(BigDecimal v) { this.expectedReturn = v; }
}
