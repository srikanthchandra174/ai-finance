package com.example.aifinance.calculation;

/**
 * When a monthly SIP instalment is invested.
 * BEGINNING_OF_MONTH (annuity due) is what most Indian SIP calculators assume.
 */
public enum PaymentTiming {
    BEGINNING_OF_MONTH,
    END_OF_MONTH
}
