package com.example.aifinance.ai.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.aifinance.ai.tools.FinanceTools.Range;
import com.example.aifinance.calculation.EmergencyFundCalculator;
import com.example.aifinance.calculation.GoalCalculator;
import com.example.aifinance.calculation.LoanCalculator;
import com.example.aifinance.calculation.LumpsumCalculator;
import com.example.aifinance.calculation.PrepayVsInvestCalculator;
import com.example.aifinance.calculation.PrepayVsInvestCalculator.Better;
import com.example.aifinance.calculation.RetirementCalculator;
import com.example.aifinance.calculation.SipCalculator;
import com.example.aifinance.common.model.Enums.LiabilityType;
import com.example.aifinance.profile.Liability;
import com.example.aifinance.profile.ProfileDtos.ProfileView;
import com.example.aifinance.profile.ProfileDtos.UserView;
import com.example.aifinance.profile.ProfileService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** comparePrepayVsInvest: input sources, no guessing of loan details, and ranges the model can quote. */
class PrepayVsInvestToolTest {

    private ProfileService profile;
    private FinanceTools tools;

    @BeforeEach
    void setUp() {
        profile = mock(ProfileService.class);
        tools = new FinanceTools(profile, new SipCalculator(), new LumpsumCalculator(), new LoanCalculator(),
                new RetirementCalculator(), new GoalCalculator(), new PrepayVsInvestCalculator(),
                new EmergencyFundCalculator(), null, new PendingChanges());
    }

    private void profileHasLoans(Liability... loans) {
        when(profile.profile()).thenReturn(new ProfileView(new UserView(null, null, (short) 0, null), List.of(),
                List.of(), List.of(), List.of(loans), List.of(), List.of(), null, List.of()));
    }

    private static Liability homeLoan(Integer remainingMonths) {
        Liability l = new Liability();
        l.setName("SBI home loan");
        l.setType(LiabilityType.HOME_LOAN);
        l.setOutstandingPrincipal(new BigDecimal("4000000.00"));
        l.setAnnualInterestRate(new BigDecimal("8.500"));
        l.setMonthlyEmi(new BigDecimal("39390.00"));
        l.setRemainingMonths(remainingMonths);
        return l;
    }

    private static Map<String, Range> byField(List<Range> summary) {
        return summary.stream().collect(Collectors.toMap(Range::field, Function.identity()));
    }

    @Test
    void loanDetailsFromTheChatGiveTheWinnerPerScenarioAndTheBreakEven() {
        // "₹40 lakh left at 8.5%, 15 years. ₹5 lakh bonus: prepay or invest?"
        var c = tools.comparePrepayVsInvest(null, 500_000.0, null, 4_000_000.0, 8.5, 180, null);
        assertEquals(3, c.scenarios().size());
        assertEquals(8.84, c.breakEvenReturnPercent().doubleValue(), 0.005);
        assertEquals(Better.PREPAY, c.scenarios().get(0).result().betterOption()); // 8%
        assertEquals(Better.INVEST, c.scenarios().get(1).result().betterOption()); // 10%
        assertEquals("default: 0.0", c.inputsUsed().get("extraMonthlyAmount"));
        assertTrue(c.assumptions().stream().anyMatch(a -> a.contains("Ignores taxes")));

        Map<String, Range> s = byField(c.summary());
        assertEquals(-172_348.52, s.get("investingAdvantage").min().doubleValue(), 0.01);
        assertEquals(867_281.23, s.get("investingAdvantage").max().doubleValue(), 0.01);
        // Interest saved is the same in every scenario: it does not depend on the investment return.
        assertEquals(0, s.get("interestSavedByPrepaying").difference().signum());
        assertEquals(1_050_708.49, s.get("interestSavedByPrepaying").max().doubleValue(), 0.01);
    }

    @Test
    void aSavedLoanSuppliesBalanceRateAndMonths() {
        profileHasLoans(homeLoan(180));
        var c = tools.comparePrepayVsInvest("sbi HOME loan", 500_000.0, null, null, null, null, List.of(10.0));
        assertEquals("profile loan: 4000000", c.inputsUsed().get("outstandingPrincipal"));
        assertEquals("profile loan: 8.5", c.inputsUsed().get("loanInterestPercent"));
        assertEquals("profile loan: 180", c.inputsUsed().get("remainingMonths"));
        assertEquals(275_269.81, c.scenarios().get(0).result().investingAdvantage().doubleValue(), 0.01);
        assertTrue(c.notes().stream().noneMatch(n -> n.contains("differs by more than 1%"))); // 39,390 matches
    }

    @Test
    void aSavedEmiThatDoesNotMatchTheLoanDetailsIsPointedOut() {
        Liability l = homeLoan(180);
        l.setMonthlyEmi(new BigDecimal("45000.00"));
        profileHasLoans(l);
        var c = tools.comparePrepayVsInvest("SBI home loan", 500_000.0, null, null, null, null, null);
        assertTrue(c.notes().stream().anyMatch(n -> n.contains("differs by more than 1%")));
    }

    @Test
    void missingLoanDetailsAreAskedForNotGuessed() {
        var e = assertThrows(IllegalArgumentException.class,
                () -> tools.comparePrepayVsInvest(null, 500_000.0, null, 4_000_000.0, 8.5, null, null));
        assertTrue(e.getMessage().contains("months are left") && e.getMessage().contains("Do not guess"));

        profileHasLoans(homeLoan(null)); // remaining months never stored
        assertThrows(IllegalArgumentException.class,
                () -> tools.comparePrepayVsInvest("SBI home loan", 500_000.0, null, null, null, null, null));
        var unknown = assertThrows(IllegalArgumentException.class,
                () -> tools.comparePrepayVsInvest("Car loan", 500_000.0, null, null, null, null, null));
        assertTrue(unknown.getMessage().contains("[SBI home loan]"));
    }
}
