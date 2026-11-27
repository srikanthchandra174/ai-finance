package com.example.aifinance.ai.guard;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a text field of a tool result that echoes real values back as text, such as the inputs a
 * calculator used ("user: 60000.0") or a saved item before and after a change
 * ("BANK_ACCOUNT 1200000.00 as of ..."). NumberConsistencyChecker reads numbers out of these fields.
 * Free text such as notes and assumptions is deliberately NOT a source of numbers.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.RECORD_COMPONENT)
public @interface NumericEcho {
}
