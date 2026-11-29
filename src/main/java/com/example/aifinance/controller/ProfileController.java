package com.example.aifinance.controller;

import com.example.aifinance.calculation.FinancialSnapshotCalculator.Snapshot;
import com.example.aifinance.common.model.Enums.ChangeSource;
import com.example.aifinance.profile.ProfileChangeLog;
import com.example.aifinance.profile.ProfileDtos;
import com.example.aifinance.profile.ProfileDtos.AssetRequest;
import com.example.aifinance.profile.ProfileDtos.ChangeResult;
import com.example.aifinance.profile.ProfileDtos.ExpenseRequest;
import com.example.aifinance.profile.ProfileDtos.GoalRequest;
import com.example.aifinance.profile.ProfileDtos.IncomeRequest;
import com.example.aifinance.profile.ProfileDtos.InsuranceRequest;
import com.example.aifinance.profile.ProfileDtos.LiabilityRequest;
import com.example.aifinance.profile.ProfileDtos.ProfileView;
import com.example.aifinance.profile.ProfileDtos.UserProfileRequest;
import com.example.aifinance.profile.ProfileService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Profile API. PUT is an upsert keyed by the item's name (idempotent), which keeps
 * the REST API and the chat tools on exactly the same code path.
 */
@RestController
@RequestMapping("/api/profile")
public class ProfileController {

    private final ProfileService service;

    public ProfileController(ProfileService service) {
        this.service = service;
    }

    @GetMapping
    public ProfileView profile() {
        return service.profile();
    }

    @GetMapping("/snapshot")
    public Snapshot snapshot() {
        return service.snapshot();
    }

    @GetMapping("/changes")
    public List<ProfileChangeLog> changes() {
        return service.recentChanges();
    }

    @PutMapping("/user")
    public ChangeResult user(@Valid @RequestBody UserProfileRequest r) {
        return service.updateUser(r, ChangeSource.API);
    }

    @PutMapping("/incomes")
    public ChangeResult income(@Valid @RequestBody IncomeRequest r) {
        return service.upsertIncome(r, ChangeSource.API);
    }

    @PutMapping("/expenses")
    public ChangeResult expense(@Valid @RequestBody ExpenseRequest r) {
        return service.upsertExpense(r, ChangeSource.API);
    }

    @PutMapping("/assets")
    public ChangeResult asset(@Valid @RequestBody AssetRequest r) {
        return service.upsertAsset(r, ChangeSource.API);
    }

    @PutMapping("/liabilities")
    public ChangeResult liability(@Valid @RequestBody LiabilityRequest r) {
        return service.upsertLiability(r, ChangeSource.API);
    }

    @PutMapping("/insurance")
    public ChangeResult insurance(@Valid @RequestBody InsuranceRequest r) {
        return service.upsertInsurance(r, ChangeSource.API);
    }

    @PutMapping("/goals")
    public ChangeResult goal(@Valid @RequestBody GoalRequest r) {
        return service.upsertGoal(r, ChangeSource.API);
    }

    /** entityType: income | expense | asset | liability | insurance | goal */
    @DeleteMapping("/{entityType}/{name}")
    public ChangeResult delete(@PathVariable String entityType, @PathVariable String name) {
        return service.delete(entityType, name, ChangeSource.API);
    }
}
