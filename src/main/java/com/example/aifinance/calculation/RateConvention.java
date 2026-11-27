package com.example.aifinance.calculation;

/**
 * How an annual percentage is converted to a monthly rate.
 *
 * <p>This matters more than people expect. "12% a year" means different things:
 * <ul>
 *   <li>EFFECTIVE_ANNUAL: 12% is a CAGR. Monthly rate = (1.12)^(1/12) - 1 = 0.9489%.
 *       Use this for investment return assumptions, because historical fund returns are quoted as CAGR.</li>
 *   <li>NOMINAL_MONTHLY: monthly rate = 12% / 12 = 1%. That compounds to 12.68% a year.
 *       Banks use this for loan EMIs, and most online SIP calculators use it too,
 *       which is why they show slightly higher corpus numbers.</li>
 * </ul>
 */
public enum RateConvention {
    EFFECTIVE_ANNUAL,
    NOMINAL_MONTHLY;

    public double monthlyRate(double annualPercent) {
        double r = annualPercent / 100.0;
        return switch (this) {
            case EFFECTIVE_ANNUAL -> Math.pow(1.0 + r, 1.0 / 12.0) - 1.0;
            case NOMINAL_MONTHLY -> r / 12.0;
        };
    }
}
