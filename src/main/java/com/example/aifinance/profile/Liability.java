package com.example.aifinance.profile;

import com.example.aifinance.common.model.Enums.LiabilityType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "liability")
public class Liability extends OwnedEntity {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private LiabilityType type;

    @Column(name = "outstanding_principal", nullable = false, precision = 15, scale = 2)
    private BigDecimal outstandingPrincipal;

    @Column(name = "annual_interest_rate", nullable = false, precision = 6, scale = 3)
    private BigDecimal annualInterestRate;

    @Column(name = "monthly_emi", nullable = false, precision = 15, scale = 2)
    private BigDecimal monthlyEmi;

    @Column(name = "remaining_months")
    private Integer remainingMonths;

    @Column(name = "as_of_date", nullable = false)
    private LocalDate asOfDate = LocalDate.now();

    @Override
    public String describe() {
        return type + " outstanding " + outstandingPrincipal + " at " + annualInterestRate + "% EMI " + monthlyEmi
                + " remaining months " + remainingMonths;
    }

    public LiabilityType getType() { return type; }
    public void setType(LiabilityType type) { this.type = type; }
    public BigDecimal getOutstandingPrincipal() { return outstandingPrincipal; }
    public void setOutstandingPrincipal(BigDecimal v) { this.outstandingPrincipal = v; }
    public BigDecimal getAnnualInterestRate() { return annualInterestRate; }
    public void setAnnualInterestRate(BigDecimal v) { this.annualInterestRate = v; }
    public BigDecimal getMonthlyEmi() { return monthlyEmi; }
    public void setMonthlyEmi(BigDecimal v) { this.monthlyEmi = v; }
    public Integer getRemainingMonths() { return remainingMonths; }
    public void setRemainingMonths(Integer v) { this.remainingMonths = v; }
    public LocalDate getAsOfDate() { return asOfDate; }
    public void setAsOfDate(LocalDate asOfDate) { this.asOfDate = asOfDate; }
}
