package com.example.aifinance.calculation;

import java.math.BigDecimal;

/** Which of two compared plans a figure favours. Within ₹1 counts as equal. */
public enum PlanChoice {
    PLAN_A, PLAN_B, ABOUT_EQUAL;

    /** For a gap computed as plan B minus plan A: the plan with the larger value. */
    public static PlanChoice larger(BigDecimal gapBMinusA) {
        return gapBMinusA.abs().compareTo(BigDecimal.ONE) < 0 ? ABOUT_EQUAL
                : gapBMinusA.signum() > 0 ? PLAN_B : PLAN_A;
    }

    /** For a gap computed as plan B minus plan A: the plan with the smaller value. */
    public static PlanChoice smaller(BigDecimal gapBMinusA) {
        return larger(gapBMinusA.negate());
    }
}
