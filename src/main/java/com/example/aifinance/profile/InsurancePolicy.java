package com.example.aifinance.profile;

import com.example.aifinance.common.model.Enums.InsuranceType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "insurance_policy")
public class InsurancePolicy extends OwnedEntity {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private InsuranceType type;

    @Column(name = "sum_insured", nullable = false, precision = 15, scale = 2)
    private BigDecimal sumInsured;

    @Column(name = "annual_premium", nullable = false, precision = 15, scale = 2)
    private BigDecimal annualPremium = BigDecimal.ZERO;

    @Column(name = "renewal_date")
    private LocalDate renewalDate;

    @Column(name = "employer_provided", nullable = false)
    private boolean employerProvided;

    @Column(name = "covers_family", nullable = false)
    private boolean coversFamily;

    @Override
    public String describe() {
        return type + " cover " + sumInsured + (employerProvided ? " employer" : " personal");
    }

    public InsuranceType getType() { return type; }
    public void setType(InsuranceType type) { this.type = type; }
    public BigDecimal getSumInsured() { return sumInsured; }
    public void setSumInsured(BigDecimal v) { this.sumInsured = v; }
    public BigDecimal getAnnualPremium() { return annualPremium; }
    public void setAnnualPremium(BigDecimal v) { this.annualPremium = v; }
    public LocalDate getRenewalDate() { return renewalDate; }
    public void setRenewalDate(LocalDate v) { this.renewalDate = v; }
    public boolean isEmployerProvided() { return employerProvided; }
    public void setEmployerProvided(boolean v) { this.employerProvided = v; }
    public boolean isCoversFamily() { return coversFamily; }
    public void setCoversFamily(boolean v) { this.coversFamily = v; }
}
