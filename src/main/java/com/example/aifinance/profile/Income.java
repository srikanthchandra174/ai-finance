package com.example.aifinance.profile;

import com.example.aifinance.common.model.Frequency;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;

@Entity
@Table(name = "income")
public class Income extends OwnedEntity {

    @Column(nullable = false, precision = 15, scale = 2)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Frequency frequency;

    @Column(name = "post_tax", nullable = false)
    private boolean postTax = true;

    @Override
    public String describe() {
        return amount + " " + frequency + (postTax ? " take-home" : " gross");
    }

    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
    public Frequency getFrequency() { return frequency; }
    public void setFrequency(Frequency frequency) { this.frequency = frequency; }
    public boolean isPostTax() { return postTax; }
    public void setPostTax(boolean postTax) { this.postTax = postTax; }
}
