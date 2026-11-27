package com.example.aifinance.profile;

import com.example.aifinance.calculation.FinancialSnapshotCalculator;
import com.example.aifinance.calculation.FinancialSnapshotCalculator.Snapshot;
import com.example.aifinance.common.model.Enums.ChangeSource;
import com.example.aifinance.profile.ProfileDtos.AssetRequest;
import com.example.aifinance.profile.ProfileDtos.ChangeResult;
import com.example.aifinance.profile.ProfileDtos.ExpenseRequest;
import com.example.aifinance.profile.ProfileDtos.GoalRequest;
import com.example.aifinance.profile.ProfileDtos.IncomeRequest;
import com.example.aifinance.profile.ProfileDtos.InsuranceRequest;
import com.example.aifinance.profile.ProfileDtos.LiabilityRequest;
import com.example.aifinance.profile.ProfileDtos.ProfileView;
import com.example.aifinance.profile.ProfileDtos.UserProfileRequest;
import com.example.aifinance.profile.ProfileDtos.UserView;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads and writes the structured financial profile. Every write is an upsert keyed by name,
 * so "Actually, my HDFC savings is 12 lakh" updates the existing row instead of adding a duplicate,
 * and every write is recorded in profile_change_log.
 */
@Service
public class ProfileService {

    private static final int STALE_AFTER_DAYS = 90;

    private final OwnerAccount owner;
    private final AppUserRepository users;
    private final IncomeRepository incomes;
    private final ExpenseRepository expenses;
    private final AssetRepository assets;
    private final LiabilityRepository liabilities;
    private final InsurancePolicyRepository insurance;
    private final FinancialGoalRepository goals;
    private final ProfileChangeLogRepository changeLog;
    private final FinancialSnapshotCalculator snapshotCalculator;

    public ProfileService(OwnerAccount owner, AppUserRepository users, IncomeRepository incomes,
                          ExpenseRepository expenses, AssetRepository assets, LiabilityRepository liabilities,
                          InsurancePolicyRepository insurance, FinancialGoalRepository goals,
                          ProfileChangeLogRepository changeLog, FinancialSnapshotCalculator snapshotCalculator) {
        this.owner = owner;
        this.users = users;
        this.incomes = incomes;
        this.expenses = expenses;
        this.assets = assets;
        this.liabilities = liabilities;
        this.insurance = insurance;
        this.goals = goals;
        this.changeLog = changeLog;
        this.snapshotCalculator = snapshotCalculator;
    }

    // ---------- reads ----------

    @Transactional(readOnly = true)
    public ProfileView profile() {
        Long uid = owner.id();
        AppUser u = users.findById(uid).orElseThrow();
        List<Asset> a = assets.findByUserIdOrderByName(uid);
        List<Liability> l = liabilities.findByUserIdOrderByName(uid);
        List<String> warnings = new ArrayList<>();
        LocalDate staleBefore = LocalDate.now().minusDays(STALE_AFTER_DAYS);
        a.stream().filter(x -> x.getAsOfDate().isBefore(staleBefore))
                .forEach(x -> warnings.add("Asset '" + x.getName() + "' value is from " + x.getAsOfDate()
                        + " and may be out of date."));
        l.stream().filter(x -> x.getAsOfDate().isBefore(staleBefore))
                .forEach(x -> warnings.add("Loan '" + x.getName() + "' balance is from " + x.getAsOfDate()
                        + " and may be out of date."));
        if (u.age() == null) {
            warnings.add("Date of birth not set, so age-based calculations need your age explicitly.");
        }
        return new ProfileView(new UserView(u.getDisplayName(), u.age(), u.getDependents(), u.getRiskProfile()),
                incomes.findByUserIdOrderByName(uid), expenses.findByUserIdOrderByName(uid), a, l,
                insurance.findByUserIdOrderByName(uid), goals.findByUserIdOrderByName(uid), snapshot(uid), warnings);
    }

    @Transactional(readOnly = true)
    public Snapshot snapshot() {
        return snapshot(owner.id());
    }

    private Snapshot snapshot(Long uid) {
        return snapshotCalculator.calculate(
                incomes.findByUserIdOrderByName(uid).stream()
                        .map(x -> new FinancialSnapshotCalculator.IncomeItem(x.getAmount().doubleValue(), x.getFrequency()))
                        .toList(),
                expenses.findByUserIdOrderByName(uid).stream()
                        .map(x -> new FinancialSnapshotCalculator.ExpenseItem(x.getAmount().doubleValue(),
                                x.getFrequency(), x.isEssential()))
                        .toList(),
                assets.findByUserIdOrderByName(uid).stream()
                        .map(x -> new FinancialSnapshotCalculator.AssetItem(x.getType(), x.getCurrentValue().doubleValue()))
                        .toList(),
                liabilities.findByUserIdOrderByName(uid).stream()
                        .map(x -> new FinancialSnapshotCalculator.LiabilityItem(
                                x.getOutstandingPrincipal().doubleValue(), x.getMonthlyEmi().doubleValue()))
                        .toList());
    }

    @Transactional(readOnly = true)
    public List<ProfileChangeLog> recentChanges() {
        return changeLog.findTop50ByUserIdOrderByChangedAtDesc(owner.id());
    }

    // ---------- writes ----------

    @Transactional
    public ChangeResult updateUser(UserProfileRequest r, ChangeSource source) {
        AppUser u = users.findById(owner.id()).orElseThrow();
        String before = describe(u);
        if (r.displayName() != null) u.setDisplayName(r.displayName());
        if (r.dateOfBirth() != null) u.setDateOfBirth(r.dateOfBirth());
        if (r.dependents() != null) u.setDependents(r.dependents());
        if (r.riskProfile() != null) u.setRiskProfile(r.riskProfile());
        String after = describe(u);
        changeLog.save(new ProfileChangeLog(u.getId(), "USER", u.getUsername(), "UPDATE", before, after, source));
        return new ChangeResult("USER", u.getUsername(), "UPDATE", before, after);
    }

    private static String describe(AppUser u) {
        return "dob " + u.getDateOfBirth() + " dependents " + u.getDependents() + " risk " + u.getRiskProfile();
    }

    @Transactional
    public ChangeResult upsertIncome(IncomeRequest r, ChangeSource source) {
        Long uid = owner.id();
        return upsert("INCOME", r.name(), incomes.findByUserIdAndNameIgnoreCase(uid, r.name()), Income::new, x -> {
            x.setAmount(r.amount());
            x.setFrequency(r.frequency());
            if (r.postTax() != null) x.setPostTax(r.postTax());
            if (r.notes() != null) x.setNotes(r.notes());
        }, incomes, source);
    }

    @Transactional
    public ChangeResult upsertExpense(ExpenseRequest r, ChangeSource source) {
        Long uid = owner.id();
        return upsert("EXPENSE", r.name(), expenses.findByUserIdAndNameIgnoreCase(uid, r.name()), Expense::new, x -> {
            x.setCategory(r.category());
            x.setAmount(r.amount());
            x.setFrequency(r.frequency());
            if (r.essential() != null) x.setEssential(r.essential());
            if (r.notes() != null) x.setNotes(r.notes());
        }, expenses, source);
    }

    @Transactional
    public ChangeResult upsertAsset(AssetRequest r, ChangeSource source) {
        Long uid = owner.id();
        return upsert("ASSET", r.name(), assets.findByUserIdAndNameIgnoreCase(uid, r.name()), Asset::new, x -> {
            x.setType(r.type());
            x.setCurrentValue(r.currentValue());
            x.setAsOfDate(r.asOfDate() != null ? r.asOfDate() : LocalDate.now());
            if (r.notes() != null) x.setNotes(r.notes());
        }, assets, source);
    }

    @Transactional
    public ChangeResult upsertLiability(LiabilityRequest r, ChangeSource source) {
        Long uid = owner.id();
        return upsert("LIABILITY", r.name(), liabilities.findByUserIdAndNameIgnoreCase(uid, r.name()), Liability::new,
                x -> {
                    x.setType(r.type());
                    x.setOutstandingPrincipal(r.outstandingPrincipal());
                    x.setAnnualInterestRate(r.annualInterestRate());
                    x.setMonthlyEmi(r.monthlyEmi());
                    x.setRemainingMonths(r.remainingMonths());
                    x.setAsOfDate(r.asOfDate() != null ? r.asOfDate() : LocalDate.now());
                    if (r.notes() != null) x.setNotes(r.notes());
                }, liabilities, source);
    }

    @Transactional
    public ChangeResult upsertInsurance(InsuranceRequest r, ChangeSource source) {
        Long uid = owner.id();
        return upsert("INSURANCE", r.name(), insurance.findByUserIdAndNameIgnoreCase(uid, r.name()),
                InsurancePolicy::new, x -> {
                    x.setType(r.type());
                    x.setSumInsured(r.sumInsured());
                    if (r.annualPremium() != null) x.setAnnualPremium(r.annualPremium());
                    if (r.renewalDate() != null) x.setRenewalDate(r.renewalDate());
                    if (r.employerProvided() != null) x.setEmployerProvided(r.employerProvided());
                    if (r.coversFamily() != null) x.setCoversFamily(r.coversFamily());
                    if (r.notes() != null) x.setNotes(r.notes());
                }, insurance, source);
    }

    @Transactional
    public ChangeResult upsertGoal(GoalRequest r, ChangeSource source) {
        Long uid = owner.id();
        return upsert("GOAL", r.name(), goals.findByUserIdAndNameIgnoreCase(uid, r.name()), FinancialGoal::new, x -> {
            x.setType(r.type());
            x.setTargetAmountToday(r.targetAmountToday());
            x.setTargetDate(r.targetDate());
            if (r.currentAmount() != null) x.setCurrentAmount(r.currentAmount());
            if (r.priority() != null) x.setPriority(r.priority());
            if (r.inflationRate() != null) x.setInflationRate(r.inflationRate());
            if (r.expectedReturn() != null) x.setExpectedReturn(r.expectedReturn());
            if (r.notes() != null) x.setNotes(r.notes());
        }, goals, source);
    }

    @Transactional
    public ChangeResult delete(String entityType, String name, ChangeSource source) {
        Long uid = owner.id();
        Optional<? extends OwnedEntity> found = switch (entityType.toUpperCase()) {
            case "INCOME" -> incomes.findByUserIdAndNameIgnoreCase(uid, name);
            case "EXPENSE" -> expenses.findByUserIdAndNameIgnoreCase(uid, name);
            case "ASSET" -> assets.findByUserIdAndNameIgnoreCase(uid, name);
            case "LIABILITY" -> liabilities.findByUserIdAndNameIgnoreCase(uid, name);
            case "INSURANCE" -> insurance.findByUserIdAndNameIgnoreCase(uid, name);
            case "GOAL" -> goals.findByUserIdAndNameIgnoreCase(uid, name);
            default -> throw new IllegalArgumentException("Unknown entity type: " + entityType);
        };
        OwnedEntity e = found.orElseThrow(() -> new NoSuchElementException("No " + entityType + " named '" + name + "'"));
        String before = e.describe();
        switch (e) {
            case Income x -> incomes.delete(x);
            case Expense x -> expenses.delete(x);
            case Asset x -> assets.delete(x);
            case Liability x -> liabilities.delete(x);
            case InsurancePolicy x -> insurance.delete(x);
            case FinancialGoal x -> goals.delete(x);
            default -> throw new IllegalStateException();
        }
        changeLog.save(new ProfileChangeLog(uid, entityType.toUpperCase(), e.getName(), "DELETE", before, null, source));
        return new ChangeResult(entityType.toUpperCase(), e.getName(), "DELETE", before, null);
    }

    private <E extends OwnedEntity> ChangeResult upsert(String type, String name, Optional<E> existing,
                                                        Supplier<E> creator, Consumer<E> apply,
                                                        JpaRepository<E, Long> repo, ChangeSource source) {
        Long uid = owner.id();
        boolean isNew = existing.isEmpty();
        E entity = existing.orElseGet(() -> {
            E fresh = creator.get();
            fresh.setUserId(uid);
            fresh.setName(name.trim());
            return fresh;
        });
        String before = isNew ? null : entity.describe();
        apply.accept(entity);
        repo.save(entity);
        String after = entity.describe();
        String action = isNew ? "CREATE" : "UPDATE";
        changeLog.save(new ProfileChangeLog(uid, type, entity.getName(), action, before, after, source));
        return new ChangeResult(type, entity.getName(), action, before, after);
    }
}
