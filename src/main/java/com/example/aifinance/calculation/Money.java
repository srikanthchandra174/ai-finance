package com.example.aifinance.calculation;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Rounding and Indian-style formatting.
 *
 * <p>Calculations run in double precision internally (about 15 significant digits,
 * far more than needed for amounts in crores). Results are rounded to paise only
 * at the output boundary, so rounding errors never compound across months.
 */
public final class Money {

    private Money() {
    }

    public static BigDecimal of(double amount) {
        return BigDecimal.valueOf(amount).setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal percent(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Formats an amount the way people in India read it, e.g. 1234567.8 -> "₹12,34,568 (12.35 lakh)".
     * The lakh/crore hint is there so the user can spot a misread amount immediately.
     */
    public static String inr(double amount) {
        long rupees = Math.round(amount);
        String sign = rupees < 0 ? "-" : "";
        String digits = Long.toString(Math.abs(rupees));
        String grouped;
        if (digits.length() <= 3) {
            grouped = digits;
        } else {
            String last3 = digits.substring(digits.length() - 3);
            String rest = digits.substring(0, digits.length() - 3);
            StringBuilder sb = new StringBuilder();
            int firstGroup = rest.length() % 2 == 0 ? 2 : 1;
            sb.append(rest, 0, firstGroup);
            for (int i = firstGroup; i < rest.length(); i += 2) {
                sb.append(',').append(rest, i, i + 2);
            }
            grouped = sb + "," + last3;
        }
        String base = sign + "₹" + grouped;
        double abs = Math.abs(amount);
        if (abs >= 1_00_00_000) {
            return base + String.format(java.util.Locale.ROOT, " (%.2f crore)", amount / 1_00_00_000);
        }
        if (abs >= 1_00_000) {
            return base + String.format(java.util.Locale.ROOT, " (%.2f lakh)", amount / 1_00_000);
        }
        return base;
    }
}
