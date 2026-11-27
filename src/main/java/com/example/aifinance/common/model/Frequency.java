package com.example.aifinance.common.model;

/** How often an income or expense occurs. Used to normalise everything to a monthly figure. */
public enum Frequency {
    MONTHLY(1.0),
    QUARTERLY(1.0 / 3.0),
    HALF_YEARLY(1.0 / 6.0),
    YEARLY(1.0 / 12.0),
    /** One-off amounts are excluded from monthly cash flow on purpose (they would distort it). */
    ONE_TIME(0.0);

    private final double monthlyFactor;

    Frequency(double monthlyFactor) {
        this.monthlyFactor = monthlyFactor;
    }

    public double toMonthly(double amount) {
        return amount * monthlyFactor;
    }
}
