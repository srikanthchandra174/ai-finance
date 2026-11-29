package com.example.aifinance.controller;

import com.example.aifinance.calculation.EmergencyFundCalculator;
import com.example.aifinance.calculation.LoanCalculator;
import com.example.aifinance.calculation.LumpsumCalculator;
import com.example.aifinance.calculation.RetirementCalculator;
import com.example.aifinance.calculation.SipCalculator;
import java.util.List;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Direct access to the calculators, with no LLM involved. Useful for checking the chat's numbers. */
@RestController
@RequestMapping("/api/calculations")
public class CalculationController {

    private final SipCalculator sip;
    private final LumpsumCalculator lumpsum;
    private final LoanCalculator loan;
    private final RetirementCalculator retirement;
    private final EmergencyFundCalculator emergencyFund;

    public CalculationController(SipCalculator sip, LumpsumCalculator lumpsum, LoanCalculator loan,
                                 RetirementCalculator retirement, EmergencyFundCalculator emergencyFund) {
        this.sip = sip;
        this.lumpsum = lumpsum;
        this.loan = loan;
        this.retirement = retirement;
        this.emergencyFund = emergencyFund;
    }

    @PostMapping("/sip")
    public SipCalculator.Result sip(@RequestBody SipCalculator.Input in) {
        return sip.calculate(in);
    }

    @PostMapping("/lumpsum")
    public LumpsumCalculator.Result lumpsum(@RequestBody LumpsumCalculator.Input in) {
        return lumpsum.calculate(in);
    }

    public record EmiRequest(double principal, double annualInterestPercent, int months) {
    }

    @PostMapping("/loan/emi")
    public LoanCalculator.EmiResult emi(@RequestBody EmiRequest r) {
        return loan.calculateEmi(r.principal(), r.annualInterestPercent(), r.months());
    }

    @PostMapping("/loan/amortization")
    public List<LoanCalculator.AmortizationRow> amortization(@RequestBody EmiRequest r) {
        return loan.amortization(r.principal(), r.annualInterestPercent(), r.months());
    }

    @PostMapping("/loan/prepayment")
    public LoanCalculator.PrepaymentResult prepayment(@RequestBody LoanCalculator.PrepaymentInput in) {
        return loan.analysePrepayment(in);
    }

    @PostMapping("/retirement")
    public RetirementCalculator.Result retirement(@RequestBody RetirementCalculator.Input in) {
        return retirement.calculate(in);
    }

    public record EmergencyFundRequest(double liquidAssets, double essentialMonthlySpend, int targetMonths) {
    }

    @PostMapping("/emergency-fund")
    public EmergencyFundCalculator.Result emergencyFund(@RequestBody EmergencyFundRequest r) {
        return emergencyFund.calculate(r.liquidAssets(), r.essentialMonthlySpend(), r.targetMonths());
    }
}
