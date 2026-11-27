package com.example.aifinance.calculation;

/** Thrown when inputs make a calculation meaningless. The message is safe to show to the user. */
public class InvalidCalculationInputException extends IllegalArgumentException {

    public InvalidCalculationInputException(String message) {
        super(message);
    }

    static void require(boolean condition, String message) {
        if (!condition) {
            throw new InvalidCalculationInputException(message);
        }
    }
}
