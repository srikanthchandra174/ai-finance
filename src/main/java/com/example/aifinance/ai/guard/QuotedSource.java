package com.example.aifinance.ai.guard;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a String holding text from an official document. The number checker accepts the amounts written in it
 * (with a currency sign or unit, or large figures), but not small bare numbers or years such as section numbers.
 */
@Target(ElementType.RECORD_COMPONENT)
@Retention(RetentionPolicy.RUNTIME)
public @interface QuotedSource {
}
