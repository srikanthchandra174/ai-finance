package com.example.aifinance.common.model;

/**
 * Small enums grouped in one file to keep Phase 1 compact.
 * Split them into their own files when they grow behaviour.
 */
public final class Enums {

    private Enums() {
    }

    public enum LiabilityType { HOME_LOAN, PERSONAL_LOAN, CAR_LOAN, EDUCATION_LOAN, CREDIT_CARD, OTHER }

    public enum ExpenseCategory {
        HOUSING, FOOD, UTILITIES, TRANSPORTATION, EDUCATION, INSURANCE,
        HEALTHCARE, ENTERTAINMENT, SHOPPING, TRAVEL, MISCELLANEOUS
    }

    public enum InsuranceType { HEALTH, TERM_LIFE, PERSONAL_ACCIDENT, VEHICLE, HOME, OTHER }

    public enum GoalType {
        EMERGENCY_FUND, HOUSE_PURCHASE, CHILD_EDUCATION, CHILD_MARRIAGE,
        RETIREMENT, VEHICLE, VACATION, WEALTH_CREATION, OTHER
    }

    public enum RiskProfile { CONSERVATIVE, MODERATE, AGGRESSIVE }

    public enum ChangeSource { API, CHAT }
}
