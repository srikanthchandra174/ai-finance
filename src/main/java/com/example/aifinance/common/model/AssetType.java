package com.example.aifinance.common.model;

public enum AssetType {
    BANK_ACCOUNT(true),
    FIXED_DEPOSIT(true),   // treated as liquid: breakable, usually with a small penalty
    LIQUID_FUND(true),
    EPF(false),
    PPF(false),
    NPS(false),
    MUTUAL_FUND(false),    // equity/debt funds are NOT counted as emergency money
    STOCK(false),
    GOLD(false),
    REAL_ESTATE(false),
    OTHER(false);

    private final boolean liquid;

    AssetType(boolean liquid) {
        this.liquid = liquid;
    }

    /** True if this asset counts towards the emergency fund. */
    public boolean isLiquid() {
        return liquid;
    }
}
