package com.example.aifinance.ai.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A summary must never carry an amount or a rate forward. */
class AmountRedactorTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "₹12,00,000", "₹ 12 lakh", "Rs. 1.5 crore", "Rs 45000", "INR 2,500", "12 lakh", "1.5 crore", "30k",
            "30 K", "50 thousand", "30,000", "1,50,000", "45000", "2500.50", "₹2.76 crore", "40 lakhs", "2 cr"})
    void amountsAreRemoved(String amount) {
        assertEquals("has [amount] saved", AmountRedactor.redact("has " + amount + " saved"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"8.5%", "12 %", "7 percent", "6 per cent", "10.25%"})
    void ratesAreRemoved(String rate) {
        assertEquals("loan at [rate] a year", AmountRedactor.redact("loan at " + rate + " a year"));
    }

    @Test
    void agesCountsAndYearsAreKept() {
        String text = "Compared retiring at 50 with 55; 2 children; college in 2035; 15 years left on the loan.";
        assertEquals(text, AmountRedactor.redact(text));
    }

    @Test
    void aRealisticReplyKeepsNoDigitsOfMoney() {
        String reply = "At 8% you'd need ₹1,13,400 (1.13 lakh) a month; at 12%, ₹64,662. Your ₹15 lakh corpus "
                + "and 30000 SIP are not enough to retire at 50.";
        String out = AmountRedactor.redact(reply);
        assertEquals("At [rate] you'd need [amount] ([amount]) a month; at [rate], [amount]. Your [amount] corpus "
                + "and [amount] SIP are not enough to retire at 50.", out);
        assertFalse(Pattern.compile("\\d{3,}").matcher(out).find());
    }
}
