package com.example.aifinance.ai.memory;

import java.util.regex.Pattern;

/**
 * Removes money amounts and rates from text that goes into a conversation summary. A summary must never be a
 * source of figures: the model reads current values through tools, and the number checker only knows the
 * amounts of the last 10 turns, so an amount carried forward in a summary could not be verified.
 *
 * <p>Ages, counts and calendar years (for example "retire at 55", "2 children", "by 2035") are kept: they are
 * not amounts and they give the summary its meaning.
 */
public final class AmountRedactor {

    public static final String AMOUNT = "[amount]";
    public static final String RATE = "[rate]";

    private static final String NUMBER = "\\d[\\d,]*(?:\\.\\d+)?";
    private static final String UNIT = "(?:crores?|cr|lakhs?|lacs?|L|k|K|thousand|million)\\b";

    // ₹ 12,00,000 / Rs. 12 lakh / INR 1.5 crore
    private static final Pattern CURRENCY = Pattern.compile(
            "(?:₹|\\bRs\\.?|\\bINR)\\s?" + NUMBER + "(?:\\s*" + UNIT + ")?", Pattern.CASE_INSENSITIVE);
    // 12 lakh / 30k / 1.5 crore
    private static final Pattern WITH_UNIT = Pattern.compile("\\b" + NUMBER + "\\s*" + UNIT,
            Pattern.CASE_INSENSITIVE);
    // 8.5% / 12 percent / 7 per cent
    private static final Pattern PERCENT = Pattern.compile("\\b\\d+(?:\\.\\d+)?\\s*(?:%|per\\s?cent\\b|percent\\b)",
            Pattern.CASE_INSENSITIVE);
    // 30,000 / 1,50,000 / 45000 / 2500.50, but not a year such as 2035.
    private static final Pattern BARE = Pattern.compile(
            "\\b(?:\\d{1,3}(?:,\\d{2,3})+(?:\\.\\d+)?|(?!(?:19|20)\\d{2}\\b)\\d{4,}(?:\\.\\d+)?)\\b");

    private AmountRedactor() {
    }

    public static String redact(String text) {
        if (text == null) {
            return "";
        }
        String out = CURRENCY.matcher(text).replaceAll(AMOUNT);
        out = WITH_UNIT.matcher(out).replaceAll(AMOUNT);
        out = PERCENT.matcher(out).replaceAll(RATE);
        return BARE.matcher(out).replaceAll(AMOUNT);
    }
}
