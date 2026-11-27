package com.example.aifinance.ai.tools;

import com.example.aifinance.ai.guard.NumericEcho;
import com.example.aifinance.calculation.EmergencyFundCalculator;
import com.example.aifinance.calculation.FinancialSnapshotCalculator.Snapshot;
import com.example.aifinance.calculation.LoanCalculator;
import com.example.aifinance.calculation.LumpsumCalculator;
import com.example.aifinance.calculation.Money;
import com.example.aifinance.calculation.PaymentTiming;
import com.example.aifinance.calculation.RateConvention;
import com.example.aifinance.calculation.RetirementCalculator;
import com.example.aifinance.calculation.SipCalculator;
import com.example.aifinance.common.model.AssetType;
import com.example.aifinance.common.model.Enums.ChangeSource;
import com.example.aifinance.common.model.Enums.LiabilityType;
import com.example.aifinance.profile.Liability;
import com.example.aifinance.profile.OwnedEntity;
import com.example.aifinance.profile.ProfileDtos;
import com.example.aifinance.profile.ProfileDtos.ChangeResult;
import com.example.aifinance.profile.ProfileDtos.ProfileView;
import com.example.aifinance.profile.ProfileService;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/**
 * The only way the model gets numbers. Every method is deterministic Java; the model chooses
 * which tool to call and with what inputs, then explains the result.
 *
 * <p>Design rules:
 * <ul>
 *   <li>Return-dependent tools take a list of return scenarios (default 8/10/12%) so the model
 *       always has a range, never a single "expected" number.</li>
 *   <li>Every result says which inputs came from the stored profile, from defaults, or from the user.</li>
 *   <li>Write tools return before/after values so a misread amount is visible immediately.</li>
 * </ul>
 */
@Component
public class FinanceTools {

    static final List<Double> DEFAULT_RETURN_SCENARIOS = List.of(8.0, 10.0, 12.0);
    static final double DEFAULT_INFLATION = 6.0;

    private static final Set<AssetType> LONG_TERM_ASSETS = EnumSet.of(
            AssetType.EPF, AssetType.PPF, AssetType.NPS, AssetType.MUTUAL_FUND, AssetType.STOCK);

    private final ProfileService profile;
    private final SipCalculator sip;
    private final LumpsumCalculator lumpsum;
    private final LoanCalculator loan;
    private final RetirementCalculator retirement;
    private final EmergencyFundCalculator emergencyFund;
    private final Validator validator;
    private final PendingChanges pending;

    public FinanceTools(ProfileService profile, SipCalculator sip, LumpsumCalculator lumpsum, LoanCalculator loan,
                        RetirementCalculator retirement, EmergencyFundCalculator emergencyFund, Validator validator,
                        PendingChanges pending) {
        this.pending = pending;
        this.profile = profile;
        this.sip = sip;
        this.lumpsum = lumpsum;
        this.loan = loan;
        this.retirement = retirement;
        this.emergencyFund = emergencyFund;
        this.validator = validator;
    }

    public record Scenario<T>(String label, double annualReturnPercent, T result) {
    }

    /**
     * Lowest and highest value of one output across the scenarios, and the gap between them, so the model
     * can state a range ("additional SIP needed from X to Y", "Z more at the optimistic rate") without doing
     * any arithmetic itself.
     */
    public record Range(String field, BigDecimal min, BigDecimal max, BigDecimal difference, String minReadable,
                        String maxReadable, String differenceReadable) {
    }

    public record ScenarioSet<T>(@NumericEcho Map<String, String> inputsUsed, List<Scenario<T>> scenarios,
                                 List<Range> summary,
                                 List<String> notes) {
    }

    // ------------------------------------------------------------------ read

    @Tool(description = """
            Returns the user's stored financial profile: personal details, incomes, expenses, assets, loans,
            insurance, goals, a calculated snapshot (net worth, savings rate, emergency months) and data warnings
            such as stale values. Call this before answering any question about the user's own finances.""")
    public ProfileView getFinancialProfile() {
        return ToolCallRecorder.record("getFinancialProfile", profile.profile());
    }

    @Tool(description = """
            Returns only the calculated snapshot: net worth, monthly income, expenses, EMIs, surplus, savings rate,
            debt-to-income, liquid assets and emergency fund months, plus which information is missing.""")
    public Snapshot getFinancialSnapshot() {
        return ToolCallRecorder.record("getFinancialSnapshot", profile.snapshot());
    }

    // ------------------------------------------------------------------ calculators

    @Tool(description = """
            Projects a monthly SIP across several assumed annual returns. Use for questions like
            'If I invest 30,000 a month for 20 years, what could it become?'. Amounts are in rupees.""")
    public ScenarioSet<SipCalculator.Result> calculateSip(
            @ToolParam(description = "Monthly investment in rupees") double monthlyAmount,
            @ToolParam(description = "Number of years") int years,
            @ToolParam(description = "Annual return scenarios in percent. Default 8, 10, 12", required = false)
            List<Double> returnScenarios,
            @ToolParam(description = "Yearly increase of the SIP amount in percent. Default 0", required = false)
            Double annualStepUpPercent,
            @ToolParam(description = "Inflation in percent for today's-value figures. Default 6", required = false)
            Double inflationPercent) {
        Map<String, String> used = new LinkedHashMap<>();
        used.put("monthlyAmount", "user: " + monthlyAmount);
        used.put("years", "user: " + years);
        double step = orDefault(annualStepUpPercent, 0.0, "annualStepUpPercent", used);
        double inflation = orDefault(inflationPercent, DEFAULT_INFLATION, "inflationPercent", used);
        List<Double> returns = scenarios(returnScenarios, used);
        List<Scenario<SipCalculator.Result>> out = new ArrayList<>();
        for (double r : returns) {
            out.add(new Scenario<>(label(r), r, sip.calculate(new SipCalculator.Input(monthlyAmount, r, years * 12,
                    step, inflation, RateConvention.EFFECTIVE_ANNUAL, PaymentTiming.BEGINNING_OF_MONTH))));
        }
        return ToolCallRecorder.record("calculateSip", new ScenarioSet<>(used, out, summarize(out, Map.of(
                "futureValue", SipCalculator.Result::futureValue,
                "futureValueInTodaysRupees", SipCalculator.Result::futureValueInTodaysRupees)), List.of(
                "Returns are assumptions based on long-run history, not guarantees. Equity can lose money "
                        + "over shorter periods.")));
    }

    @Tool(description = "Projects a one-time investment across several assumed annual returns. Amounts in rupees.")
    public ScenarioSet<LumpsumCalculator.Result> calculateLumpsum(
            @ToolParam(description = "Amount invested today in rupees") double amount,
            @ToolParam(description = "Number of years") int years,
            @ToolParam(description = "Annual return scenarios in percent. Default 8, 10, 12", required = false)
            List<Double> returnScenarios,
            @ToolParam(description = "Inflation in percent. Default 6", required = false) Double inflationPercent) {
        Map<String, String> used = new LinkedHashMap<>();
        used.put("amount", "user: " + amount);
        used.put("years", "user: " + years);
        double inflation = orDefault(inflationPercent, DEFAULT_INFLATION, "inflationPercent", used);
        List<Scenario<LumpsumCalculator.Result>> out = new ArrayList<>();
        for (double r : scenarios(returnScenarios, used)) {
            out.add(new Scenario<>(label(r), r,
                    lumpsum.calculate(new LumpsumCalculator.Input(amount, r, years * 12, inflation, null))));
        }
        return ToolCallRecorder.record("calculateLumpsum", new ScenarioSet<>(used, out, summarize(out, Map.of(
                "futureValue", LumpsumCalculator.Result::futureValue,
                "futureValueInTodaysRupees", LumpsumCalculator.Result::futureValueInTodaysRupees,
                "estimatedGainsInTodaysRupees", LumpsumCalculator.Result::estimatedGainsInTodaysRupees)), List.of()));
    }

    @Tool(description = "Calculates loan EMI, total interest and total payment. Use for a new or hypothetical loan.")
    public LoanCalculator.EmiResult calculateEmi(
            @ToolParam(description = "Loan amount in rupees") double principal,
            @ToolParam(description = "Annual interest rate in percent, e.g. 8.5") double annualInterestPercent,
            @ToolParam(description = "Tenure in months") int tenureMonths) {
        return ToolCallRecorder.record("calculateEmi", loan.calculateEmi(principal, annualInterestPercent, tenureMonths));
    }

    @Tool(description = """
            Compares paying a stored loan normally versus prepaying it (lump sum and/or extra monthly payment).
            Reads the outstanding balance, rate and remaining months from the user's profile by loan name.""")
    public LoanCalculator.PrepaymentResult analyseLoanPrepayment(
            @ToolParam(description = "Name of the loan exactly as stored in the profile") String loanName,
            @ToolParam(description = "One-time prepayment in rupees. 0 if none", required = false) Double lumpSumAmount,
            @ToolParam(description = "Month from now when the lump sum is paid. Default 1", required = false)
            Integer lumpSumMonth,
            @ToolParam(description = "Extra amount paid every month in rupees. 0 if none", required = false)
            Double extraMonthlyPayment,
            @ToolParam(description = "REDUCE_TENURE (default) or REDUCE_EMI", required = false)
            LoanCalculator.PrepaymentStrategy strategy) {
        Liability l = profile.profile().liabilities().stream()
                .filter(x -> x.getName().equalsIgnoreCase(loanName.trim()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No loan named '" + loanName
                        + "' in the profile. Ask the user which loan they mean, or to add it first."));
        if (l.getRemainingMonths() == null || l.getRemainingMonths() == 0) {
            throw new IllegalArgumentException("Remaining tenure for '" + loanName + "' is not stored. Ask the user.");
        }
        double lump = lumpSumAmount == null ? 0 : lumpSumAmount;
        return ToolCallRecorder.record("analyseLoanPrepayment", loan.analysePrepayment(new LoanCalculator.PrepaymentInput(
                l.getOutstandingPrincipal().doubleValue(), l.getAnnualInterestRate().doubleValue(),
                l.getRemainingMonths(), extraMonthlyPayment == null ? 0 : extraMonthlyPayment, lump,
                lump > 0 ? (lumpSumMonth == null ? 1 : lumpSumMonth) : 0, strategy)));
    }

    @Tool(description = """
            Retirement plan across several pre-retirement return scenarios: required corpus, projected corpus,
            shortfall and extra monthly investment needed. Missing inputs are taken from the profile where
            possible; check inputsUsed and tell the user which values were defaults.""")
    public ScenarioSet<RetirementCalculator.Result> calculateRetirementPlan(
            @ToolParam(description = "Age at which the user wants to retire") int retirementAge,
            @ToolParam(description = "Current monthly investment toward retirement in rupees")
            double currentMonthlyInvestment,
            @ToolParam(description = "Current age. Leave empty to use date of birth from the profile", required = false)
            Integer currentAge,
            @ToolParam(description = "Monthly household spending in today's rupees, excluding loan EMIs. "
                    + "Empty = total expenses from the profile", required = false) Double monthlyExpenseToday,
            @ToolParam(description = "Corpus already saved for retirement. Empty = EPF+PPF+NPS+mutual funds+stocks "
                    + "from the profile", required = false) Double currentCorpus,
            @ToolParam(description = "Age the money must last until. Default 85", required = false) Integer lifeExpectancy,
            @ToolParam(description = "Inflation percent. Default 6", required = false) Double inflationPercent,
            @ToolParam(description = "Return after retirement in percent. Default 7", required = false)
            Double postRetirementReturnPercent,
            @ToolParam(description = "Pre-retirement return scenarios in percent. Default 8, 10, 12", required = false)
            List<Double> returnScenarios,
            @ToolParam(description = "Yearly increase of the monthly investment in percent. Default 0", required = false)
            Double annualStepUpPercent) {
        Map<String, String> used = new LinkedHashMap<>();
        ProfileView p = profile.profile();

        int age;
        if (currentAge != null) {
            age = currentAge;
            used.put("currentAge", "user: " + age);
        } else if (p.user().age() != null) {
            age = p.user().age();
            used.put("currentAge", "profile (date of birth): " + age);
        } else {
            throw new IllegalArgumentException("Current age is unknown. Ask the user for their age or date of birth.");
        }

        double expense;
        if (monthlyExpenseToday != null) {
            expense = monthlyExpenseToday;
            used.put("monthlyExpenseToday", "user: " + expense);
        } else {
            expense = p.snapshot().monthlyExpenses().doubleValue();
            if (expense <= 0) {
                throw new IllegalArgumentException("No expenses in the profile. Ask the user for monthly expenses.");
            }
            used.put("monthlyExpenseToday", "profile expenses (excludes EMIs, assumes loans end before retirement): "
                    + expense);
        }

        double corpus;
        if (currentCorpus != null) {
            corpus = currentCorpus;
            used.put("currentCorpus", "user: " + corpus);
        } else {
            corpus = p.assets().stream().filter(a -> LONG_TERM_ASSETS.contains(a.getType()))
                    .map(a -> a.getCurrentValue()).reduce(BigDecimal.ZERO, BigDecimal::add).doubleValue();
            used.put("currentCorpus", "profile (EPF, PPF, NPS, mutual funds, stocks; assumes all of it is for "
                    + "retirement): " + corpus);
        }
        used.put("currentMonthlyInvestment", "user: " + currentMonthlyInvestment);
        used.put("retirementAge", "user: " + retirementAge);
        int life = (int) orDefault(lifeExpectancy == null ? null : lifeExpectancy.doubleValue(), 85.0,
                "lifeExpectancy", used);
        double inflation = orDefault(inflationPercent, DEFAULT_INFLATION, "inflationPercent", used);
        double post = orDefault(postRetirementReturnPercent, 7.0, "postRetirementReturnPercent", used);
        double step = orDefault(annualStepUpPercent, 0.0, "annualStepUpPercent", used);

        List<Scenario<RetirementCalculator.Result>> out = new ArrayList<>();
        for (double r : scenarios(returnScenarios, used)) {
            out.add(new Scenario<>(label(r), r, retirement.calculate(new RetirementCalculator.Input(
                    age, retirementAge, life, expense, inflation, r, post, corpus, currentMonthlyInvestment, step))));
        }
        return ToolCallRecorder.record("calculateRetirementPlan", new ScenarioSet<>(used, out, summarize(out, Map.of(
                "requiredCorpus", RetirementCalculator.Result::requiredCorpus,
                "projectedCorpus", RetirementCalculator.Result::projectedCorpus,
                "shortfall", RetirementCalculator.Result::shortfall,
                "additionalMonthlyInvestmentNeeded", RetirementCalculator.Result::additionalMonthlyInvestmentNeeded,
                "totalMonthlyInvestmentNeeded", RetirementCalculator.Result::totalMonthlyInvestmentNeeded)), List.of(
                "additionalMonthlyInvestmentNeeded is ON TOP of the current monthly investment; "
                        + "totalMonthlyInvestmentNeeded already includes it.",
                "The result is very sensitive to the return and inflation assumptions; compare the scenarios.",
                "Does not include employer pension, rental income or inheritance.")));
    }

    @Tool(description = "Checks the emergency fund using liquid assets and essential spending from the profile.")
    public EmergencyFundCalculator.Result checkEmergencyFund(
            @ToolParam(description = "Target number of months. Default 6", required = false) Integer targetMonths) {
        Snapshot s = profile.snapshot();
        if (s.essentialMonthlySpend().signum() == 0) {
            throw new IllegalArgumentException("No essential expenses or EMIs in the profile. Ask the user to add them.");
        }
        return ToolCallRecorder.record("checkEmergencyFund", emergencyFund.calculate(s.liquidAssets().doubleValue(),
                s.essentialMonthlySpend().doubleValue(), targetMonths == null ? 6 : targetMonths));
    }

    // ------------------------------------------------------------------ writes
    // Two steps, enforced in Java (PendingChanges): propose* only holds the change and returns a preview;
    // confirmPendingChanges applies it, and only in the next turn and only if the user's message is a clear yes.
    // Chat writes never take an as-of date: the model kept inventing one, so values are always dated today.

    /** Asset as the model may send it. No as-of date on purpose. */
    public record AssetInput(
            @ToolParam(description = "Name, e.g. 'HDFC savings'. Reuse the exact stored name to correct an item")
            String name,
            AssetType type,
            @ToolParam(description = "Value in rupees (12 lakh = 1200000, 1.5 crore = 15000000)") BigDecimal currentValue,
            @ToolParam(description = "Optional note", required = false) String notes) {
    }

    /** Loan as the model may send it. No as-of date on purpose. */
    public record LoanInput(
            @ToolParam(description = "Name, e.g. 'SBI home loan'. Reuse the exact stored name to correct an item")
            String name,
            LiabilityType type,
            @ToolParam(description = "Outstanding principal in rupees") BigDecimal outstandingPrincipal,
            @ToolParam(description = "Annual interest rate in percent, e.g. 8.5") BigDecimal annualInterestRate,
            @ToolParam(description = "Monthly EMI in rupees") BigDecimal monthlyEmi,
            @ToolParam(description = "Months remaining, if known", required = false) Integer remainingMonths,
            @ToolParam(description = "Optional note", required = false) String notes) {
    }

    private static final String WRITE_NOTE = """
             NOTHING IS SAVED by this tool: it returns a preview. Show the preview to the user with amounts in
             Indian format and ask them to confirm. Call confirmPendingChanges only in your reply to their next
             message, and only if that message is a clear yes. When the user says yes, do not propose again:
             call confirmPendingChanges.""";

    @Tool(description = """
            Proposes creating or updating an asset by name: bank account, FD, EPF, mutual fund, property.
            Same name as an existing asset = UPDATE, which is how corrections work.""" + WRITE_NOTE)
    public PendingChanges.Proposal proposeAsset(AssetInput input, ToolContext ctx) {
        var r = valid(new ProfileDtos.AssetRequest(input.name(), input.type(), input.currentValue(), null,
                input.notes()));
        return propose(ctx, "proposeAsset", "ASSET", r.name(), ProposalText.asset(r.type(), r.currentValue()),
                () -> profile.upsertAsset(r, ChangeSource.CHAT));
    }

    @Tool(description = "Proposes creating or updating an income by name, in rupees with its frequency." + WRITE_NOTE)
    public PendingChanges.Proposal proposeIncome(ProfileDtos.IncomeRequest request, ToolContext ctx) {
        var r = valid(request);
        return propose(ctx, "proposeIncome", "INCOME", r.name(),
                ProposalText.income(r.amount(), r.frequency(), r.postTax()),
                () -> profile.upsertIncome(r, ChangeSource.CHAT));
    }

    @Tool(description = """
            Proposes creating or updating an expense by name. Never for loan EMIs: use proposeLoan.
            essential=true for spending that continues even after a job loss.""" + WRITE_NOTE)
    public PendingChanges.Proposal proposeExpense(ProfileDtos.ExpenseRequest request, ToolContext ctx) {
        var r = valid(request);
        return propose(ctx, "proposeExpense", "EXPENSE", r.name(),
                ProposalText.expense(r.category(), r.amount(), r.frequency(), r.essential()),
                () -> profile.upsertExpense(r, ChangeSource.CHAT));
    }

    @Tool(description = "Proposes creating or updating a loan or credit card balance by name." + WRITE_NOTE)
    public PendingChanges.Proposal proposeLoan(LoanInput input, ToolContext ctx) {
        var r = valid(new ProfileDtos.LiabilityRequest(input.name(), input.type(), input.outstandingPrincipal(),
                input.annualInterestRate(), input.monthlyEmi(), input.remainingMonths(), null, input.notes()));
        return propose(ctx, "proposeLoan", "LIABILITY", r.name(), ProposalText.loan(r.type(),
                r.outstandingPrincipal(), r.annualInterestRate(), r.monthlyEmi(), r.remainingMonths()),
                () -> profile.upsertLiability(r, ChangeSource.CHAT));
    }

    @Tool(description = "Proposes creating or updating an insurance policy by name." + WRITE_NOTE)
    public PendingChanges.Proposal proposeInsurance(ProfileDtos.InsuranceRequest request, ToolContext ctx) {
        var r = valid(request);
        return propose(ctx, "proposeInsurance", "INSURANCE", r.name(),
                ProposalText.insurance(r.type(), r.sumInsured(), r.annualPremium()),
                () -> profile.upsertInsurance(r, ChangeSource.CHAT));
    }

    @Tool(description = """
            Proposes creating or updating a financial goal by name. Target amount is in TODAY's rupees and the
            target date must come from the user.""" + WRITE_NOTE)
    public PendingChanges.Proposal proposeGoal(ProfileDtos.GoalRequest request, ToolContext ctx) {
        var r = valid(request);
        return propose(ctx, "proposeGoal", "GOAL", r.name(),
                ProposalText.goal(r.type(), r.targetAmountToday(), r.targetDate(), r.currentAmount()),
                () -> profile.upsertGoal(r, ChangeSource.CHAT));
    }

    @Tool(description = """
            Proposes updating personal details: display name, date of birth, number of dependents, risk profile.
            Only fields that are set change.""" + WRITE_NOTE)
    public PendingChanges.Proposal proposePersonalDetails(ProfileDtos.UserProfileRequest request, ToolContext ctx) {
        var r = valid(request);
        ProfileDtos.UserView u = profile.profile().user();
        String current = "name " + u.displayName() + ", age " + u.age() + ", dependents " + u.dependents()
                + ", risk " + u.riskProfile();
        String proposed = (r.displayName() == null ? "" : "name " + r.displayName() + " ")
                + (r.dateOfBirth() == null ? "" : "date of birth " + r.dateOfBirth() + " ")
                + (r.dependents() == null ? "" : "dependents " + r.dependents() + " ")
                + (r.riskProfile() == null ? "" : "risk " + r.riskProfile());
        return record("proposePersonalDetails", pending.propose(conversationId(ctx),
                new PendingChanges.Proposal("USER", "personal details", "UPDATE", current, proposed.trim(), NOT_SAVED),
                () -> profile.updateUser(r, ChangeSource.CHAT)));
    }

    @Tool(description = "Proposes deleting a profile item. entityType is one of INCOME, EXPENSE, ASSET, LIABILITY, "
            + "INSURANCE, GOAL." + WRITE_NOTE)
    public PendingChanges.Proposal proposeDelete(String entityType, String name, ToolContext ctx) {
        String type = entityType.trim().toUpperCase(java.util.Locale.ROOT);
        OwnedEntity existing = existing(type, name).orElseThrow(() -> new IllegalArgumentException(
                "No " + type + " named '" + name + "' in the profile. Check the exact name in the profile."));
        return record("proposeDelete", pending.propose(conversationId(ctx),
                new PendingChanges.Proposal(type, existing.getName(), "DELETE", ProposalText.of(existing),
                        "(deleted)", NOT_SAVED),
                () -> profile.delete(type, existing.getName(), ChangeSource.CHAT)));
    }

    @Tool(description = """
            Saves the changes proposed in YOUR PREVIOUS reply. Call it only when the user's current message is a
            clear yes to that preview. Java refuses if the user said anything else, if nothing was proposed in the
            previous reply, or if you proposed in this same reply. Returns the before/after of each saved item.""")
    public PendingChanges.Confirmation confirmPendingChanges(ToolContext ctx) {
        return record("confirmPendingChanges", pending.confirm(conversationId(ctx)));
    }

    @Tool(description = "Drops all proposed changes that have not been confirmed, e.g. when the user says no.")
    public String discardPendingChanges(ToolContext ctx) {
        return record("discardPendingChanges", pending.discard(conversationId(ctx)) + " pending change(s) discarded.");
    }

    // ------------------------------------------------------------------ helpers

    private static final String NOT_SAVED = "NOT SAVED YET. Waiting for the user to confirm in their next message.";

    private PendingChanges.Proposal propose(ToolContext ctx, String tool, String entityType, String name,
                                            String proposed, java.util.function.Supplier<ChangeResult> apply) {
        Optional<OwnedEntity> existing = existing(entityType, name);
        var proposal = new PendingChanges.Proposal(entityType, existing.map(OwnedEntity::getName).orElse(name.trim()),
                existing.isPresent() ? "UPDATE" : "CREATE", existing.map(ProposalText::of).orElse(null), proposed,
                NOT_SAVED);
        return record(tool, pending.propose(conversationId(ctx), proposal, apply));
    }

    private Optional<OwnedEntity> existing(String entityType, String name) {
        ProfileView p = profile.profile();
        List<? extends OwnedEntity> items = switch (entityType) {
            case "INCOME" -> p.incomes();
            case "EXPENSE" -> p.expenses();
            case "ASSET" -> p.assets();
            case "LIABILITY" -> p.liabilities();
            case "INSURANCE" -> p.insurance();
            case "GOAL" -> p.goals();
            default -> throw new IllegalArgumentException("Unknown entity type: " + entityType);
        };
        return items.stream().filter(x -> x.getName().equalsIgnoreCase(name.trim())).map(OwnedEntity.class::cast)
                .findFirst();
    }

    private static String conversationId(ToolContext ctx) {
        Object id = ctx == null ? null : ctx.getContext().get(PendingChanges.CONVERSATION_ID);
        if (id == null) {
            throw new IllegalStateException("No conversation in the tool context.");
        }
        return id.toString();
    }

    private static <T> T record(String tool, T result) {
        return ToolCallRecorder.record(tool, result);
    }

    private <T> T valid(T request) {
        Set<ConstraintViolation<T>> violations = validator.validate(request);
        if (!violations.isEmpty()) {
            throw new IllegalArgumentException("Invalid input: " + violations.stream()
                    .map(v -> v.getPropertyPath() + " " + v.getMessage()).collect(Collectors.joining("; ")));
        }
        return request;
    }

    /** One Range per field, in a stable order (sorted by field name). */
    static <T> List<Range> summarize(List<Scenario<T>> scenarios, Map<String, Function<T, BigDecimal>> fields) {
        List<Range> out = new ArrayList<>();
        for (var e : new TreeMap<>(fields).entrySet()) {
            List<BigDecimal> values = scenarios.stream().map(s -> e.getValue().apply(s.result())).toList();
            BigDecimal min = Collections.min(values);
            BigDecimal max = Collections.max(values);
            BigDecimal difference = max.subtract(min);
            out.add(new Range(e.getKey(), min, max, difference, Money.inr(min.doubleValue()),
                    Money.inr(max.doubleValue()), Money.inr(difference.doubleValue())));
        }
        return List.copyOf(out);
    }

    private static List<Double> scenarios(List<Double> requested, Map<String, String> used) {
        if (requested == null || requested.isEmpty()) {
            used.put("returnScenarios", "default: " + DEFAULT_RETURN_SCENARIOS);
            return DEFAULT_RETURN_SCENARIOS;
        }
        used.put("returnScenarios", "user: " + requested);
        return requested.stream().limit(5).toList();
    }

    private static double orDefault(Double value, double fallback, String name, Map<String, String> used) {
        if (value == null) {
            used.put(name, "default: " + fallback);
            return fallback;
        }
        used.put(name, "user: " + value);
        return value;
    }

    private static String label(double r) {
        return r <= 8 ? "Cautious (" + r + "%)" : r <= 10 ? "Moderate (" + r + "%)" : "Optimistic (" + r + "%)";
    }
}
