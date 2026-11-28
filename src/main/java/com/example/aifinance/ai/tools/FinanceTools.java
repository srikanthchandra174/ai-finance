package com.example.aifinance.ai.tools;

import com.example.aifinance.ai.guard.NumericEcho;
import com.example.aifinance.calculation.EmergencyFundCalculator;
import com.example.aifinance.calculation.FinancialSnapshotCalculator.Snapshot;
import com.example.aifinance.calculation.GoalCalculator;
import com.example.aifinance.calculation.LoanCalculator;
import com.example.aifinance.calculation.LumpsumCalculator;
import com.example.aifinance.calculation.Money;
import com.example.aifinance.calculation.PaymentTiming;
import com.example.aifinance.calculation.PrepayVsInvestCalculator;
import com.example.aifinance.calculation.RateConvention;
import com.example.aifinance.calculation.RetirementCalculator;
import com.example.aifinance.calculation.SipCalculator;
import com.example.aifinance.common.model.AssetType;
import com.example.aifinance.common.model.Enums.ChangeSource;
import com.example.aifinance.common.model.Enums.LiabilityType;
import com.example.aifinance.profile.FinancialGoal;
import com.example.aifinance.profile.Liability;
import com.example.aifinance.profile.OwnedEntity;
import com.example.aifinance.profile.ProfileDtos;
import com.example.aifinance.profile.ProfileDtos.ChangeResult;
import com.example.aifinance.profile.ProfileDtos.ProfileView;
import com.example.aifinance.profile.ProfileService;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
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
    private final GoalCalculator goal;
    private final PrepayVsInvestCalculator prepayVsInvest;
    private final EmergencyFundCalculator emergencyFund;
    private final Validator validator;
    private final PendingChanges pending;

    public FinanceTools(ProfileService profile, SipCalculator sip, LumpsumCalculator lumpsum, LoanCalculator loan,
                        RetirementCalculator retirement, GoalCalculator goal, PrepayVsInvestCalculator prepayVsInvest,
                        EmergencyFundCalculator emergencyFund, Validator validator, PendingChanges pending) {
        this.pending = pending;
        this.profile = profile;
        this.sip = sip;
        this.lumpsum = lumpsum;
        this.loan = loan;
        this.retirement = retirement;
        this.goal = goal;
        this.prepayVsInvest = prepayVsInvest;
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

    @Tool(description = """
            Compares two monthly SIP plans side by side across several assumed annual returns, e.g. '30,000 a month
            for 20 years or 40,000 a month for 15 years?' or 'with a 10% yearly step-up or without?'. Returns both
            projections and the gaps between them (plan B minus plan A), so never subtract the results yourself.
            For two versions of a goal with a target, use calculateGoalPlan instead.""")
    public ScenarioSet<SipCalculator.Comparison> compareSipPlans(
            @ToolParam(description = "Plan A: monthly investment in rupees") double planAMonthlyAmount,
            @ToolParam(description = "Plan A: number of years") int planAYears,
            @ToolParam(description = "Plan B: monthly investment in rupees") double planBMonthlyAmount,
            @ToolParam(description = "Plan B: number of years") int planBYears,
            @ToolParam(description = "Plan A: yearly increase of the SIP in percent. Default 0", required = false)
            Double planAAnnualStepUpPercent,
            @ToolParam(description = "Plan B: yearly increase of the SIP in percent. Default 0", required = false)
            Double planBAnnualStepUpPercent,
            @ToolParam(description = "Annual return scenarios in percent, used for both plans. Default 8, 10, 12",
                    required = false) List<Double> returnScenarios,
            @ToolParam(description = "Inflation in percent for today's-value figures. Default 6", required = false)
            Double inflationPercent) {
        Map<String, String> used = new LinkedHashMap<>();
        used.put("planAMonthlyAmount", "user: " + planAMonthlyAmount);
        used.put("planAYears", "user: " + planAYears);
        double stepA = orDefault(planAAnnualStepUpPercent, 0.0, "planAAnnualStepUpPercent", used);
        used.put("planBMonthlyAmount", "user: " + planBMonthlyAmount);
        used.put("planBYears", "user: " + planBYears);
        double stepB = orDefault(planBAnnualStepUpPercent, 0.0, "planBAnnualStepUpPercent", used);
        double inflation = orDefault(inflationPercent, DEFAULT_INFLATION, "inflationPercent", used);

        List<Scenario<SipCalculator.Comparison>> out = new ArrayList<>();
        for (double r : scenarios(returnScenarios, used)) {
            out.add(new Scenario<>(label(r), r, sip.compare(
                    new SipCalculator.Input(planAMonthlyAmount, r, planAYears * 12, stepA, inflation,
                            RateConvention.EFFECTIVE_ANNUAL, PaymentTiming.BEGINNING_OF_MONTH),
                    new SipCalculator.Input(planBMonthlyAmount, r, planBYears * 12, stepB, inflation,
                            RateConvention.EFFECTIVE_ANNUAL, PaymentTiming.BEGINNING_OF_MONTH))));
        }
        List<String> notes = new ArrayList<>(List.of(
                "Every *Gap field is plan B minus plan A: positive when plan B is higher, negative when plan A is. "
                        + "monthlyAmountGap is the difference in the starting monthly amount. "
                        + "higherInTodaysRupees names the plan that ends with more in today's rupees and "
                        + "advantageInTodaysRupees says by how much. Quote these; never subtract the plans yourself.",
                "Both plans use the same return in each scenario, so the gap comes from the amount, duration and "
                        + "step-up, not from the return assumption.",
                "Returns are assumptions based on long-run history, not guarantees."));
        if (planAYears != planBYears) {
            notes.add("The plans run for different numbers of years, so their futureValue figures are on different "
                    + "dates. Compare them on futureValueInTodaysRupees, and say that the shorter plan frees up the "
                    + "monthly amount earlier.");
        }
        return ToolCallRecorder.record("compareSipPlans", new ScenarioSet<>(used, out, summarize(out, Map.of(
                "futureValueGap", SipCalculator.Comparison::futureValueGap,
                "futureValueInTodaysRupeesGap", SipCalculator.Comparison::futureValueInTodaysRupeesGap,
                "totalInvestedGap", SipCalculator.Comparison::totalInvestedGap,
                "planAFutureValue", c -> c.planA().futureValue(),
                "planBFutureValue", c -> c.planB().futureValue())), List.copyOf(notes)));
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

    /** Prepay-or-invest comparison: per-scenario results plus the return at which the two options are equal. */
    public record PrepayVsInvestComparison(@NumericEcho Map<String, String> inputsUsed,
                                           List<Scenario<PrepayVsInvestCalculator.Result>> scenarios,
                                           List<Range> summary,
                                           // Investing wins only if it earns more than this a year; null if none.
                                           BigDecimal breakEvenReturnPercent,
                                           List<String> assumptions,
                                           List<String> notes) {
    }

    @Tool(description = """
            Compares prepaying a loan with investing the same money instead, across several investment return
            scenarios: interest saved, months saved, wealth on the original loan end date under each option, which
            option ends ahead and by how much, and the break-even return above which investing wins.
            Use loanName for a loan saved in the profile, or pass outstandingPrincipal, loanInterestPercent and
            remainingMonths. Give lumpSumAmount, extraMonthlyAmount, or both.""")
    public PrepayVsInvestComparison comparePrepayVsInvest(
            @ToolParam(description = "Name of a loan saved in the profile. Empty if the loan is not saved",
                    required = false) String loanName,
            @ToolParam(description = "One-time amount available now, in rupees. 0 if none", required = false)
            Double lumpSumAmount,
            @ToolParam(description = "Extra amount available every month, in rupees. 0 if none", required = false)
            Double extraMonthlyAmount,
            @ToolParam(description = "Outstanding principal in rupees. Empty = the saved loan's", required = false)
            Double outstandingPrincipal,
            @ToolParam(description = "Loan interest rate in percent a year. Empty = the saved loan's", required = false)
            Double loanInterestPercent,
            @ToolParam(description = "Months left on the loan. Empty = the saved loan's", required = false)
            Integer remainingMonths,
            @ToolParam(description = "Investment return scenarios in percent. Default 8, 10, 12", required = false)
            List<Double> returnScenarios) {
        Map<String, String> used = new LinkedHashMap<>();
        Liability saved = null;
        if (loanName != null && !loanName.isBlank()) {
            List<Liability> loans = profile.profile().liabilities();
            saved = loans.stream().filter(l -> l.getName().equalsIgnoreCase(loanName.trim())).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("No loan named '" + loanName + "' in the profile. "
                            + "Saved loans: " + loans.stream().map(Liability::getName).toList()
                            + ". Ask the user which loan they mean, or for its balance, rate and months left."));
            used.put("loan", "profile: " + saved.getName());
        }
        double principal = pick(outstandingPrincipal, saved == null ? null : saved.getOutstandingPrincipal(),
                "outstandingPrincipal", "the outstanding loan balance", used);
        double rate = pick(loanInterestPercent, saved == null ? null : saved.getAnnualInterestRate(),
                "loanInterestPercent", "the loan's interest rate", used);
        Integer storedMonths = saved == null ? null : saved.getRemainingMonths();
        double months = pick(remainingMonths == null ? null : remainingMonths.doubleValue(),
                storedMonths == null || storedMonths == 0 ? null : BigDecimal.valueOf(storedMonths),
                "remainingMonths", "how many months are left on the loan", used);
        double lump = orDefault(lumpSumAmount, 0.0, "lumpSumAmount", used);
        double extra = orDefault(extraMonthlyAmount, 0.0, "extraMonthlyAmount", used);

        List<Scenario<PrepayVsInvestCalculator.Result>> out = new ArrayList<>();
        PrepayVsInvestCalculator.Input first = null;
        for (double r : scenarios(returnScenarios, used)) {
            var in = new PrepayVsInvestCalculator.Input(principal, rate, (int) months, lump, extra, r,
                    RateConvention.EFFECTIVE_ANNUAL);
            first = first == null ? in : first;
            out.add(new Scenario<>(label(r), r, prepayVsInvest.calculate(in)));
        }
        List<String> notes = new ArrayList<>(List.of(
                "investingAdvantage is positive when investing ends ahead and negative when prepaying does; "
                        + "advantageOfBetterOption is the same gap as a positive amount, with betterOption "
                        + "naming the winner. Quote these; never subtract the wealth figures yourself.",
                "Prepaying gives a certain saving; investing gives an uncertain return. If the break-even "
                        + "return is close to the scenarios, say the choice is a close call.",
                "Interest saved and months saved do not depend on the investment return."));
        BigDecimal computedEmi = out.get(0).result().emi();
        if (saved != null && saved.getMonthlyEmi() != null && saved.getMonthlyEmi().signum() > 0
                && computedEmi.subtract(saved.getMonthlyEmi()).abs()
                        .compareTo(saved.getMonthlyEmi().multiply(new BigDecimal("0.01"))) > 0) {
            notes.add("The EMI implied by the balance, rate and months left (emi in the results) differs by more than "
                    + "1% from the EMI saved for this loan. Tell the user the comparison uses the implied EMI and "
                    + "that one of the saved loan details may be out of date.");
        }
        return ToolCallRecorder.record("comparePrepayVsInvest", new PrepayVsInvestComparison(used, out,
                summarize(out, Map.of(
                        "investingAdvantage", PrepayVsInvestCalculator.Result::investingAdvantage,
                        "wealthAtLoanEndIfPrepay", PrepayVsInvestCalculator.Result::wealthAtLoanEndIfPrepay,
                        "wealthAtLoanEndIfInvest", PrepayVsInvestCalculator.Result::wealthAtLoanEndIfInvest,
                        "interestSavedByPrepaying", PrepayVsInvestCalculator.Result::interestSavedByPrepaying)),
                prepayVsInvest.breakEvenReturnPercent(first), prepayVsInvest.assumptions(first),
                List.copyOf(notes)));
    }

    /** A value from the user, else from the saved item, else ask: the model must not guess loan details. */
    private static double pick(Double fromUser, BigDecimal fromProfile, String name, String what,
                               Map<String, String> used) {
        if (fromUser != null) {
            used.put(name, "user: " + fromUser);
            return fromUser;
        }
        if (fromProfile != null) {
            used.put(name, "profile loan: " + fromProfile.stripTrailingZeros().toPlainString());
            return fromProfile.doubleValue();
        }
        throw new IllegalArgumentException("Unknown: " + what + ". Ask the user for it, or for the name of a saved "
                + "loan. Do not guess it.");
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
        RetirementBase base = retirementBase(currentAge, monthlyExpenseToday, currentCorpus, used);
        used.put("currentMonthlyInvestment", "user: " + currentMonthlyInvestment);
        used.put("retirementAge", "user: " + retirementAge);
        RetirementAssumptions as = retirementAssumptions(lifeExpectancy, inflationPercent,
                postRetirementReturnPercent, used);
        double step = orDefault(annualStepUpPercent, 0.0, "annualStepUpPercent", used);

        List<Scenario<RetirementCalculator.Result>> out = new ArrayList<>();
        for (double r : scenarios(returnScenarios, used)) {
            out.add(new Scenario<>(label(r), r, retirement.calculate(
                    retirementInput(base, as, retirementAge, r, currentMonthlyInvestment, step))));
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

    @Tool(description = """
            Compares two retirement plans side by side across several pre-retirement return scenarios, e.g.
            'retire at 50 or at 55?' or 'what if I invest 40,000 a month instead of 30,000?'. Each plan has its own
            retirement age, monthly investment and step-up; age, spending, corpus and the other assumptions are
            shared and taken from the profile where possible. Returns both plans and the gaps between them (plan B
            minus plan A), so never subtract the plans yourself. Use it for any follow-up that compares a new
            retirement age or investment with an earlier one.""")
    public ScenarioSet<RetirementCalculator.Comparison> compareRetirementPlans(
            @ToolParam(description = "Plan A: retirement age") int planARetirementAge,
            @ToolParam(description = "Plan A: monthly investment toward retirement in rupees")
            double planAMonthlyInvestment,
            @ToolParam(description = "Plan B: retirement age") int planBRetirementAge,
            @ToolParam(description = "Plan B: monthly investment toward retirement in rupees")
            double planBMonthlyInvestment,
            @ToolParam(description = "Plan A: yearly increase of the monthly investment in percent. Default 0",
                    required = false) Double planAAnnualStepUpPercent,
            @ToolParam(description = "Plan B: yearly increase of the monthly investment in percent. Default 0",
                    required = false) Double planBAnnualStepUpPercent,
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
            List<Double> returnScenarios) {
        Map<String, String> used = new LinkedHashMap<>();
        RetirementBase base = retirementBase(currentAge, monthlyExpenseToday, currentCorpus, used);
        used.put("planARetirementAge", "user: " + planARetirementAge);
        used.put("planAMonthlyInvestment", "user: " + planAMonthlyInvestment);
        double stepA = orDefault(planAAnnualStepUpPercent, 0.0, "planAAnnualStepUpPercent", used);
        used.put("planBRetirementAge", "user: " + planBRetirementAge);
        used.put("planBMonthlyInvestment", "user: " + planBMonthlyInvestment);
        double stepB = orDefault(planBAnnualStepUpPercent, 0.0, "planBAnnualStepUpPercent", used);
        RetirementAssumptions as = retirementAssumptions(lifeExpectancy, inflationPercent,
                postRetirementReturnPercent, used);

        List<Scenario<RetirementCalculator.Comparison>> out = new ArrayList<>();
        for (double r : scenarios(returnScenarios, used)) {
            out.add(new Scenario<>(label(r), r, retirement.compare(
                    retirementInput(base, as, planARetirementAge, r, planAMonthlyInvestment, stepA),
                    retirementInput(base, as, planBRetirementAge, r, planBMonthlyInvestment, stepB))));
        }
        List<String> notes = new ArrayList<>(List.of(
                "Every *Gap field is plan B minus plan A: positive when plan B is higher, negative when plan A is. "
                        + "lowerTotalMonthlyInvestment names the plan that needs less each month and "
                        + "totalMonthlyInvestmentSaving says how much less. Quote these; never subtract the plans "
                        + "yourself.",
                "additionalMonthlyInvestmentNeeded is ON TOP of each plan's own monthly investment; "
                        + "totalMonthlyInvestmentNeeded already includes it.",
                "The result is very sensitive to the return and inflation assumptions; compare the scenarios."));
        if (planARetirementAge != planBRetirementAge) {
            notes.add("The plans retire at different ages, so requiredCorpus and projectedCorpus are in rupees of "
                    + "different years and a later retirement needs fewer years of withdrawals. Compare the plans on "
                    + "shortfall and totalMonthlyInvestmentNeeded, and say that the corpus figures are on "
                    + "different dates.");
        }
        return ToolCallRecorder.record("compareRetirementPlans", new ScenarioSet<>(used, out, summarize(out, Map.of(
                "requiredCorpusGap", RetirementCalculator.Comparison::requiredCorpusGap,
                "shortfallGap", RetirementCalculator.Comparison::shortfallGap,
                "totalMonthlyInvestmentNeededGap", RetirementCalculator.Comparison::totalMonthlyInvestmentNeededGap,
                "planATotalMonthlyInvestmentNeeded", c -> c.planA().totalMonthlyInvestmentNeeded(),
                "planBTotalMonthlyInvestmentNeeded", c -> c.planB().totalMonthlyInvestmentNeeded())),
                List.copyOf(notes)));
    }

    private record RetirementBase(int age, double expense, double corpus) {
    }

    private record RetirementAssumptions(int lifeExpectancy, double inflation, double postReturn) {
    }

    /** Age, spending and corpus: from the user, else the profile, else ask. */
    private RetirementBase retirementBase(Integer currentAge, Double monthlyExpenseToday, Double currentCorpus,
                                          Map<String, String> used) {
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
        return new RetirementBase(age, expense, corpus);
    }

    private static RetirementAssumptions retirementAssumptions(Integer lifeExpectancy, Double inflationPercent,
                                                               Double postRetirementReturnPercent,
                                                               Map<String, String> used) {
        int life = (int) orDefault(lifeExpectancy == null ? null : lifeExpectancy.doubleValue(), 85.0,
                "lifeExpectancy", used);
        double inflation = orDefault(inflationPercent, DEFAULT_INFLATION, "inflationPercent", used);
        double post = orDefault(postRetirementReturnPercent, 7.0, "postRetirementReturnPercent", used);
        return new RetirementAssumptions(life, inflation, post);
    }

    private static RetirementCalculator.Input retirementInput(RetirementBase b, RetirementAssumptions as,
                                                              int retirementAge, double preReturn,
                                                              double monthlyInvestment, double stepUp) {
        return new RetirementCalculator.Input(b.age(), retirementAge, as.lifeExpectancy(), b.expense(),
                as.inflation(), preReturn, as.postReturn(), b.corpus(), monthlyInvestment, stepUp);
    }

    @Tool(description = """
            Plans one goal with a target date (child's education, house down payment, car, wedding) across several
            return scenarios: the target in rupees of the goal date, the projected amount, the shortfall, the extra
            and total monthly investment needed, and the one-time amount today that would close the gap.
            Either pass goalName to use a goal saved in the profile, or pass targetAmountToday and yearsToGoal.
            Never guess a target amount or date: ask the user. Not for retirement: use calculateRetirementPlan.""")
    public ScenarioSet<GoalCalculator.Result> calculateGoalPlan(
            @ToolParam(description = "Name of a goal saved in the profile. Empty for a goal that is not saved",
                    required = false) String goalName,
            @ToolParam(description = "Cost of the goal in TODAY's rupees. Empty = the saved goal's target",
                    required = false) Double targetAmountToday,
            @ToolParam(description = "Years until the money is needed. Empty = the saved goal's target date",
                    required = false) Integer yearsToGoal,
            @ToolParam(description = "Money already set aside for this goal in rupees. Empty = the saved goal's "
                    + "amount, or 0", required = false) Double currentAmount,
            @ToolParam(description = "Amount already invested every month toward this goal in rupees. Default 0",
                    required = false) Double currentMonthlyInvestment,
            @ToolParam(description = "Yearly rise in the goal's cost in percent. Empty = the saved goal's rate, "
                    + "or 6", required = false) Double inflationPercent,
            @ToolParam(description = "Annual return scenarios in percent. Default 8, 10, 12", required = false)
            List<Double> returnScenarios,
            @ToolParam(description = "Yearly increase of the monthly investment in percent. Default 0", required = false)
            Double annualStepUpPercent) {
        Map<String, String> used = new LinkedHashMap<>();
        FinancialGoal saved = savedGoal(goalName, used);
        double target = goalTarget(targetAmountToday, saved, "", used);
        int months = goalMonths(yearsToGoal, saved, "", used);
        double already = goalCurrentAmount(currentAmount, saved, "", used);
        double inflation = goalInflation(inflationPercent, saved, used);
        double monthly = orDefault(currentMonthlyInvestment, 0.0, "currentMonthlyInvestment", used);
        double step = orDefault(annualStepUpPercent, 0.0, "annualStepUpPercent", used);

        List<Scenario<GoalCalculator.Result>> out = new ArrayList<>();
        for (double r : scenarios(returnScenarios, used)) {
            out.add(new Scenario<>(label(r), r, goal.calculate(new GoalCalculator.Input(
                    target, months, inflation, r, already, monthly, step, RateConvention.EFFECTIVE_ANNUAL))));
        }
        return ToolCallRecorder.record("calculateGoalPlan", new ScenarioSet<>(used, out, summarize(out, Map.of(
                "targetAmountAtGoalDate", GoalCalculator.Result::targetAmountAtGoalDate,
                "projectedAmount", GoalCalculator.Result::projectedAmount,
                "shortfall", GoalCalculator.Result::shortfall,
                "additionalMonthlyInvestmentNeeded", GoalCalculator.Result::additionalMonthlyInvestmentNeeded,
                "totalMonthlyInvestmentNeeded", GoalCalculator.Result::totalMonthlyInvestmentNeeded,
                "oneTimeInvestmentNeededToday", GoalCalculator.Result::oneTimeInvestmentNeededToday)), List.of(
                "targetAmountAtGoalDate is what the goal will cost on the goal date, after cost inflation; "
                        + "targetAmountToday is the same goal in today's rupees.",
                "additionalMonthlyInvestmentNeeded is ON TOP of the current monthly investment toward this goal; "
                        + "totalMonthlyInvestmentNeeded already includes it. oneTimeInvestmentNeededToday is an "
                        + "alternative to the additional monthly amount, not something to do as well.",
                "For goals less than about 5 years away, a market fall just before the goal date can leave a gap; "
                        + "the scenarios do not show that risk.")));
    }

    @Tool(description = """
            Compares two versions of one goal side by side across several return scenarios, e.g. 'buy the house in
            5 years or in 7?', 'a 50 lakh or a 70 lakh house?', 'what if I use 5 lakh of my savings for it?'. Each
            plan has its own cost in today's rupees, years to the goal and amount already set aside; anything left
            empty comes from the saved goal (goalName) or is the same for both plans. Returns both plans and the
            gaps between them (plan B minus plan A), so never subtract the plans yourself. Never guess a cost or
            a date: ask the user.""")
    public ScenarioSet<GoalCalculator.Comparison> compareGoalPlans(
            @ToolParam(description = "Name of a goal saved in the profile. Empty for a goal that is not saved",
                    required = false) String goalName,
            @ToolParam(description = "Plan A: cost in TODAY's rupees. Empty = the saved goal's target",
                    required = false) Double planATargetAmountToday,
            @ToolParam(description = "Plan A: years until the money is needed. Empty = the saved goal's date",
                    required = false) Integer planAYearsToGoal,
            @ToolParam(description = "Plan B: cost in TODAY's rupees. Empty = the same as plan A",
                    required = false) Double planBTargetAmountToday,
            @ToolParam(description = "Plan B: years until the money is needed. Empty = the same as plan A",
                    required = false) Integer planBYearsToGoal,
            @ToolParam(description = "Plan A: money already set aside in rupees. Empty = the saved goal's amount, "
                    + "or 0", required = false) Double planACurrentAmount,
            @ToolParam(description = "Plan B: money already set aside in rupees. Empty = the same as plan A",
                    required = false) Double planBCurrentAmount,
            @ToolParam(description = "Amount already invested every month toward this goal in rupees, for both "
                    + "plans. Default 0", required = false) Double currentMonthlyInvestment,
            @ToolParam(description = "Yearly rise in the goal's cost in percent. Empty = the saved goal's rate, "
                    + "or 6", required = false) Double inflationPercent,
            @ToolParam(description = "Annual return scenarios in percent. Default 8, 10, 12", required = false)
            List<Double> returnScenarios,
            @ToolParam(description = "Yearly increase of the monthly investment in percent. Default 0", required = false)
            Double annualStepUpPercent) {
        Map<String, String> used = new LinkedHashMap<>();
        FinancialGoal saved = savedGoal(goalName, used);
        double targetA = goalTarget(planATargetAmountToday, saved, "planA", used);
        int monthsA = goalMonths(planAYearsToGoal, saved, "planA", used);
        double alreadyA = goalCurrentAmount(planACurrentAmount, saved, "planA", used);
        double targetB = sameAsPlanA(planBTargetAmountToday, targetA, "planBTargetAmountToday", used);
        int monthsB = planBYearsToGoal == null ? monthsA : planBYearsToGoal * 12;
        if (planBYearsToGoal == null) {
            used.put("planBYearsToGoal", "same as plan A");
        } else {
            used.put("planBYearsToGoal", "user: " + planBYearsToGoal);
        }
        double alreadyB = sameAsPlanA(planBCurrentAmount, alreadyA, "planBCurrentAmount", used);
        double inflation = goalInflation(inflationPercent, saved, used);
        double monthly = orDefault(currentMonthlyInvestment, 0.0, "currentMonthlyInvestment", used);
        double step = orDefault(annualStepUpPercent, 0.0, "annualStepUpPercent", used);

        List<Scenario<GoalCalculator.Comparison>> out = new ArrayList<>();
        for (double r : scenarios(returnScenarios, used)) {
            out.add(new Scenario<>(label(r), r, goal.compare(
                    new GoalCalculator.Input(targetA, monthsA, inflation, r, alreadyA, monthly, step,
                            RateConvention.EFFECTIVE_ANNUAL),
                    new GoalCalculator.Input(targetB, monthsB, inflation, r, alreadyB, monthly, step,
                            RateConvention.EFFECTIVE_ANNUAL))));
        }
        List<String> notes = new ArrayList<>(List.of(
                "Every *Gap field is plan B minus plan A: positive when plan B is higher, negative when plan A is. "
                        + "lowerTotalMonthlyInvestment names the plan that needs less each month and "
                        + "totalMonthlyInvestmentSaving says how much less. Quote these; never subtract the plans "
                        + "yourself.",
                "additionalMonthlyInvestmentNeeded is ON TOP of the current monthly investment toward the goal; "
                        + "oneTimeInvestmentNeededToday is an alternative to it, not something to do as well."));
        if (monthsA != monthsB) {
            notes.add("The plans have different goal dates, so targetAmountAtGoalDate is in rupees of different "
                    + "years. A later date costs more in rupees but leaves more time to invest; compare the plans on "
                    + "totalMonthlyInvestmentNeeded.");
        }
        return ToolCallRecorder.record("compareGoalPlans", new ScenarioSet<>(used, out, summarize(out, Map.of(
                "targetAmountAtGoalDateGap", GoalCalculator.Comparison::targetAmountAtGoalDateGap,
                "totalMonthlyInvestmentNeededGap", GoalCalculator.Comparison::totalMonthlyInvestmentNeededGap,
                "oneTimeInvestmentNeededTodayGap", GoalCalculator.Comparison::oneTimeInvestmentNeededTodayGap,
                "planATotalMonthlyInvestmentNeeded", c -> c.planA().totalMonthlyInvestmentNeeded(),
                "planBTotalMonthlyInvestmentNeeded", c -> c.planB().totalMonthlyInvestmentNeeded())),
                List.copyOf(notes)));
    }

    private FinancialGoal savedGoal(String goalName, Map<String, String> used) {
        if (goalName == null || goalName.isBlank()) {
            return null;
        }
        List<FinancialGoal> goals = profile.profile().goals();
        FinancialGoal saved = goals.stream().filter(g -> g.getName().equalsIgnoreCase(goalName.trim())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No goal named '" + goalName + "' in the profile. "
                        + "Saved goals: " + goals.stream().map(FinancialGoal::getName).toList()
                        + ". Ask the user which goal they mean, or for its target amount and years."));
        used.put("goal", "profile: " + saved.getName());
        return saved;
    }

    /** "planA" + "TargetAmountToday" -> "planATargetAmountToday"; an empty prefix keeps "targetAmountToday". */
    private static String key(String prefix, String name) {
        return prefix.isEmpty() ? name : prefix + Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private static double goalTarget(Double fromUser, FinancialGoal saved, String prefix, Map<String, String> used) {
        String k = key(prefix, "targetAmountToday");
        if (fromUser != null) {
            used.put(k, "user: " + fromUser);
            return fromUser;
        }
        if (saved != null) {
            double target = saved.getTargetAmountToday().doubleValue();
            used.put(k, "profile goal: " + target);
            return target;
        }
        throw new IllegalArgumentException("The goal's cost is unknown. Ask the user what it would cost in "
                + "today's rupees. Do not suggest an amount.");
    }

    private static int goalMonths(Integer yearsToGoal, FinancialGoal saved, String prefix, Map<String, String> used) {
        if (yearsToGoal != null) {
            used.put(key(prefix, "yearsToGoal"), "user: " + yearsToGoal);
            return yearsToGoal * 12;
        }
        if (saved != null) {
            int months = (int) ChronoUnit.MONTHS.between(LocalDate.now(), saved.getTargetDate());
            if (months < 1) {
                throw new IllegalArgumentException("The saved target date " + saved.getTargetDate() + " for '"
                        + saved.getName() + "' is less than a month away or has passed. Ask the user for a new date.");
            }
            used.put(key(prefix, "monthsToGoal"), "profile goal date " + saved.getTargetDate() + ": " + months
                    + " months");
            return months;
        }
        throw new IllegalArgumentException("The goal date is unknown. Ask the user in how many years the money "
                + "is needed.");
    }

    private static double goalCurrentAmount(Double fromUser, FinancialGoal saved, String prefix,
                                            Map<String, String> used) {
        String k = key(prefix, "currentAmount");
        if (fromUser != null) {
            used.put(k, "user: " + fromUser);
            return fromUser;
        }
        if (saved != null) {
            double already = saved.getCurrentAmount().doubleValue();
            used.put(k, "profile goal: " + already);
            return already;
        }
        used.put(k, "default: 0 (nothing set aside yet)");
        return 0;
    }

    private static double goalInflation(Double fromUser, FinancialGoal saved, Map<String, String> used) {
        if (fromUser != null) {
            used.put("inflationPercent", "user: " + fromUser);
            return fromUser;
        }
        if (saved != null) {
            double inflation = saved.getInflationRate().doubleValue();
            used.put("inflationPercent", "profile goal: " + inflation);
            return inflation;
        }
        used.put("inflationPercent", "default: " + DEFAULT_INFLATION);
        return DEFAULT_INFLATION;
    }

    private static double sameAsPlanA(Double fromUser, double planA, String name, Map<String, String> used) {
        if (fromUser == null) {
            used.put(name, "same as plan A");
            return planA;
        }
        used.put(name, "user: " + fromUser);
        return fromUser;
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
