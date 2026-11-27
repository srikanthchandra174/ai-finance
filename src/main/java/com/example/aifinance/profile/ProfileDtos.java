package com.example.aifinance.profile;

import com.example.aifinance.ai.guard.NumericEcho;
import com.example.aifinance.calculation.FinancialSnapshotCalculator.Snapshot;
import com.example.aifinance.common.model.AssetType;
import com.example.aifinance.common.model.Enums.ExpenseCategory;
import com.example.aifinance.common.model.Enums.GoalType;
import com.example.aifinance.common.model.Enums.InsuranceType;
import com.example.aifinance.common.model.Enums.LiabilityType;
import com.example.aifinance.common.model.Enums.RiskProfile;
import com.example.aifinance.common.model.Frequency;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Request and response shapes for the profile API. Used by both REST and the AI tools. */
public final class ProfileDtos {

    private ProfileDtos() {
    }

    public record UserProfileRequest(@Size(max = 100) String displayName, @Past LocalDate dateOfBirth,
                                     @Min(0) @Max(20) Short dependents, RiskProfile riskProfile) {
    }

    public record IncomeRequest(@NotBlank @Size(max = 100) String name,
                                @NotNull @PositiveOrZero BigDecimal amount,
                                @NotNull Frequency frequency,
                                Boolean postTax,
                                @Size(max = 500) String notes) {
    }

    public record ExpenseRequest(@NotBlank @Size(max = 100) String name,
                                 @NotNull ExpenseCategory category,
                                 @NotNull @PositiveOrZero BigDecimal amount,
                                 @NotNull Frequency frequency,
                                 Boolean essential,
                                 @Size(max = 500) String notes) {
    }

    public record AssetRequest(@NotBlank @Size(max = 100) String name,
                               @NotNull AssetType type,
                               @NotNull @PositiveOrZero BigDecimal currentValue,
                               LocalDate asOfDate,
                               @Size(max = 500) String notes) {
    }

    public record LiabilityRequest(@NotBlank @Size(max = 100) String name,
                                   @NotNull LiabilityType type,
                                   @NotNull @PositiveOrZero BigDecimal outstandingPrincipal,
                                   @NotNull @PositiveOrZero @DecimalMax("60") BigDecimal annualInterestRate,
                                   @NotNull @PositiveOrZero BigDecimal monthlyEmi,
                                   @Min(0) @Max(600) Integer remainingMonths,
                                   LocalDate asOfDate,
                                   @Size(max = 500) String notes) {
    }

    public record InsuranceRequest(@NotBlank @Size(max = 100) String name,
                                   @NotNull InsuranceType type,
                                   @NotNull @PositiveOrZero BigDecimal sumInsured,
                                   @PositiveOrZero BigDecimal annualPremium,
                                   LocalDate renewalDate,
                                   Boolean employerProvided,
                                   Boolean coversFamily,
                                   @Size(max = 500) String notes) {
    }

    public record GoalRequest(@NotBlank @Size(max = 100) String name,
                              @NotNull GoalType type,
                              @NotNull @Positive BigDecimal targetAmountToday,
                              @NotNull LocalDate targetDate,
                              @PositiveOrZero BigDecimal currentAmount,
                              @Min(1) @Max(5) Short priority,
                              @PositiveOrZero @DecimalMax("30") BigDecimal inflationRate,
                              @DecimalMax("30") BigDecimal expectedReturn,
                              @Size(max = 500) String notes) {
    }

    /** What changed, returned to the user (and the LLM) so a misread amount is visible immediately. */
    public record ChangeResult(String entityType, String name, String action, @NumericEcho String before,
                               @NumericEcho String after) {
    }

    public record UserView(String displayName, Integer age, short dependents, RiskProfile riskProfile) {
    }

    public record ProfileView(UserView user, List<Income> incomes, List<Expense> expenses, List<Asset> assets,
                              List<Liability> liabilities, List<InsurancePolicy> insurance,
                              List<FinancialGoal> goals, Snapshot snapshot, List<String> dataWarnings) {
    }
}
