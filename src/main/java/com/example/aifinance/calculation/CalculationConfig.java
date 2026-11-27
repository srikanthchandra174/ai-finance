package com.example.aifinance.calculation;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The calculators are plain Java with no Spring annotations, so they can be unit tested
 * without a Spring context and reused anywhere. Spring only wires them up here.
 */
@Configuration
public class CalculationConfig {

    @Bean
    SipCalculator sipCalculator() {
        return new SipCalculator();
    }

    @Bean
    LumpsumCalculator lumpsumCalculator() {
        return new LumpsumCalculator();
    }

    @Bean
    LoanCalculator loanCalculator() {
        return new LoanCalculator();
    }

    @Bean
    RetirementCalculator retirementCalculator() {
        return new RetirementCalculator();
    }

    @Bean
    PrepayVsInvestCalculator prepayVsInvestCalculator() {
        return new PrepayVsInvestCalculator();
    }

    @Bean
    GoalCalculator goalCalculator() {
        return new GoalCalculator();
    }

    @Bean
    EmergencyFundCalculator emergencyFundCalculator() {
        return new EmergencyFundCalculator();
    }

    @Bean
    FinancialSnapshotCalculator financialSnapshotCalculator() {
        return new FinancialSnapshotCalculator();
    }
}
