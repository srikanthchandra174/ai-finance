package com.example.aifinance.ai.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.aifinance.calculation.EmergencyFundCalculator;
import com.example.aifinance.calculation.GoalCalculator;
import com.example.aifinance.calculation.LoanCalculator;
import com.example.aifinance.calculation.LumpsumCalculator;
import com.example.aifinance.calculation.PrepayVsInvestCalculator;
import com.example.aifinance.calculation.RetirementCalculator;
import com.example.aifinance.calculation.SipCalculator;
import com.example.aifinance.common.model.AssetType;
import com.example.aifinance.common.model.Enums.ChangeSource;
import com.example.aifinance.profile.ProfileDtos.AssetRequest;
import com.example.aifinance.profile.ProfileDtos.ChangeResult;
import com.example.aifinance.profile.ProfileDtos.ProfileView;
import com.example.aifinance.profile.ProfileDtos.UserView;
import com.example.aifinance.profile.ProfileService;
import jakarta.validation.Validation;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.support.ToolCallbacks;

/** The confirmation rules, driven through the real FinanceTools write tools with a mocked database. */
class PendingChangesTest {

    private static final String CONVERSATION = "c1";
    private static final ToolContext CTX = new ToolContext(Map.of(PendingChanges.CONVERSATION_ID, CONVERSATION));

    private ProfileService profile;
    private PendingChanges pending;
    private FinanceTools tools;

    @BeforeEach
    void setUp() {
        profile = mock(ProfileService.class);
        when(profile.profile()).thenReturn(new ProfileView(new UserView(null, null, (short) 0, null), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), null, List.of()));
        when(profile.upsertAsset(any(), any())).thenAnswer(inv -> {
            AssetRequest r = inv.getArgument(0);
            return new ChangeResult("ASSET", r.name(), "CREATE", null, r.type() + " " + r.currentValue());
        });
        pending = new PendingChanges();
        tools = new FinanceTools(profile, new SipCalculator(), new LumpsumCalculator(), new LoanCalculator(),
                new RetirementCalculator(), new GoalCalculator(), new PrepayVsInvestCalculator(), new EmergencyFundCalculator(),
                Validation.buildDefaultValidatorFactory().getValidator(), pending);
    }

    private void userSays(String message) {
        pending.beginTurn(CONVERSATION, message);
    }

    private PendingChanges.Proposal proposeHdfc(long rupees) {
        return tools.proposeAsset(new FinanceTools.AssetInput("HDFC savings", AssetType.BANK_ACCOUNT,
                BigDecimal.valueOf(rupees), null), CTX);
    }

    @Test
    void proposingSavesNothingAndShowsIndianFormat() {
        userSays("I have 1.5 crore in mutual funds");
        var p = tools.proposeAsset(new FinanceTools.AssetInput("Mutual funds", AssetType.MUTUAL_FUND,
                new BigDecimal("15000000"), null), CTX);
        assertEquals("CREATE", p.action());
        assertTrue(p.proposed().contains("₹1,50,00,000 (1.50 crore)"));
        assertTrue(p.status().startsWith("NOT SAVED"));
        verify(profile, never()).upsertAsset(any(), any());
    }

    @Test
    void cannotConfirmInTheSameTurnAsTheProposal() {
        userSays("I have 10 lakh in my HDFC savings account");
        proposeHdfc(1_000_000);
        assertThrows(IllegalStateException.class, () -> tools.confirmPendingChanges(CTX));
        verify(profile, never()).upsertAsset(any(), any());
    }

    @Test
    void clearYesInTheNextTurnSaves() {
        userSays("I have 10 lakh in my HDFC savings account");
        proposeHdfc(1_000_000);
        userSays("yes, save it");
        var c = tools.confirmPendingChanges(CTX);
        assertEquals(1, c.saved().size());
        verify(profile).upsertAsset(any(), eq(ChangeSource.CHAT));
        // Applied once: a second confirm has nothing left.
        assertThrows(IllegalStateException.class, () -> tools.confirmPendingChanges(CTX));
    }

    @Test
    void aCorrectionIsNotAConfirmation() {
        userSays("I have 10 lakh in my HDFC savings account");
        proposeHdfc(1_000_000);
        userSays("Actually, it's 12 lakh");
        assertThrows(IllegalStateException.class, () -> tools.confirmPendingChanges(CTX));
        verify(profile, never()).upsertAsset(any(), any());
    }

    @Test
    void theCorrectedProposalReplacesTheOldOne() {
        userSays("I have 10 lakh in my HDFC savings account");
        proposeHdfc(1_000_000);
        userSays("Actually, it's 12 lakh");
        proposeHdfc(1_200_000);
        userSays("yes");
        tools.confirmPendingChanges(CTX);

        ArgumentCaptor<AssetRequest> saved = ArgumentCaptor.forClass(AssetRequest.class);
        verify(profile).upsertAsset(saved.capture(), eq(ChangeSource.CHAT)); // exactly once
        assertEquals(0, new BigDecimal("1200000").compareTo(saved.getValue().currentValue()));
    }

    @Test
    void reProposingTheSamePreviewOnYesKeepsItConfirmable() {
        // Seen with DeepSeek: on "yes" the model proposed the identical change again instead of confirming.
        userSays("I have 10 lakh in my HDFC savings account");
        proposeHdfc(1_000_000);
        userSays("yes, save it");
        var again = proposeHdfc(1_000_000);
        assertEquals(PendingChanges.ALREADY_PROPOSED, again.status());
        verify(profile, never()).upsertAsset(any(), any());

        tools.confirmPendingChanges(CTX);
        ArgumentCaptor<AssetRequest> saved = ArgumentCaptor.forClass(AssetRequest.class);
        verify(profile).upsertAsset(saved.capture(), eq(ChangeSource.CHAT)); // exactly once
        assertEquals(0, new BigDecimal("1000000").compareTo(saved.getValue().currentValue()));
    }

    @Test
    void reProposingADifferentValueOnYesNeedsAFreshConfirmation() {
        userSays("I have 10 lakh in my HDFC savings account");
        proposeHdfc(1_000_000);
        userSays("yes");
        var changed = proposeHdfc(1_100_000); // not what the user saw
        assertTrue(changed.status().startsWith("NOT SAVED"));
        assertThrows(IllegalStateException.class, () -> tools.confirmPendingChanges(CTX));
        verify(profile, never()).upsertAsset(any(), any());
    }

    @Test
    void reProposingTheSamePreviewWithoutAYesRestartsTheWait() {
        userSays("I have 10 lakh in my HDFC savings account");
        proposeHdfc(1_000_000);
        userSays("hmm, let me think");
        var again = proposeHdfc(1_000_000);
        assertTrue(again.status().startsWith("NOT SAVED"));
        assertThrows(IllegalStateException.class, () -> tools.confirmPendingChanges(CTX));
        userSays("yes");
        tools.confirmPendingChanges(CTX);
        verify(profile).upsertAsset(any(), eq(ChangeSource.CHAT));
    }

    @Test
    void aYesTheModelIgnoredIsFlaggedAndStaysConfirmableOneMoreTurn() {
        // Seen with DeepSeek: on "yes" the model replied "Saved." without calling confirm.
        userSays("I have 10 lakh in my HDFC savings account");
        proposeHdfc(1_000_000);
        userSays("yes");
        assertTrue(pending.endTurn(CONVERSATION, null)); // model did not confirm
        verify(profile, never()).upsertAsset(any(), any());

        userSays("yes");
        tools.confirmPendingChanges(CTX);
        verify(profile).upsertAsset(any(), eq(ChangeSource.CHAT));
        assertFalse(pending.endTurn(CONVERSATION, null));
    }

    @Test
    void endTurnDoesNotFlagWhenTheUserDidNotSayYesOrTheSaveWentThrough() {
        userSays("I have 10 lakh in my HDFC savings account");
        proposeHdfc(1_000_000);
        assertFalse(pending.endTurn(CONVERSATION, null)); // proposal turn, not a yes
        userSays("Actually, it's 12 lakh");
        assertFalse(pending.endTurn(CONVERSATION, null));
        userSays("yes");
        assertThrows(IllegalStateException.class, () -> tools.confirmPendingChanges(CTX)); // 10 lakh expired
        assertFalse(pending.endTurn(CONVERSATION, null));
    }

    private static final String TEXT_ONLY_PREVIEW = """
            Corrected preview, still not saved:
            | Name | HDFC savings |
            | Type | Bank account |
            | Current value | ₹12,00,000 (12 lakh) |
            Confirm and I'll save it.""";

    @Test
    void aYesToAPreviewTheModelOnlyWroteSavesWhatTheUserSaw() {
        // Golden case h: on "Actually, it's 12 lakh" the model wrote this preview but called no tool,
        // then proposed only after the user's yes. The user must not have to confirm twice.
        userSays("Actually, it's 12 lakh");
        pending.endTurn(CONVERSATION, TEXT_ONLY_PREVIEW);
        userSays("yes");
        var p = proposeHdfc(1_200_000);
        assertEquals(PendingChanges.SHOWN_AND_APPROVED, p.status());

        tools.confirmPendingChanges(CTX);
        ArgumentCaptor<AssetRequest> saved = ArgumentCaptor.forClass(AssetRequest.class);
        verify(profile).upsertAsset(saved.capture(), eq(ChangeSource.CHAT)); // exactly once
        assertEquals(0, new BigDecimal("1200000").compareTo(saved.getValue().currentValue()));
    }

    @Test
    void aYesDoesNotApproveAValueThePreviewDidNotShow() {
        userSays("Actually, it's 12 lakh");
        pending.endTurn(CONVERSATION, TEXT_ONLY_PREVIEW);
        userSays("yes");
        // ₹1,20,000 is not ₹12,00,000; ₹12,000 must not match inside "₹12,00,000" either.
        assertTrue(proposeHdfc(120_000).status().startsWith("NOT SAVED"));
        assertTrue(proposeHdfc(12_000).status().startsWith("NOT SAVED"));
        assertThrows(IllegalStateException.class, () -> tools.confirmPendingChanges(CTX));
        verify(profile, never()).upsertAsset(any(), any());
    }

    @Test
    void aShownPreviewNeedsTheItemNameAndAClearYes() {
        userSays("Actually, it's 12 lakh");
        pending.endTurn(CONVERSATION, "Confirm: ₹12,00,000 (12 lakh) in your bank account?");
        userSays("yes");
        assertTrue(proposeHdfc(1_200_000).status().startsWith("NOT SAVED")); // name never shown

        userSays("Actually, it's 12 lakh");
        pending.endTurn(CONVERSATION, TEXT_ONLY_PREVIEW);
        userSays("yes but make it 13");
        assertTrue(proposeHdfc(1_200_000).status().startsWith("NOT SAVED")); // not a clear yes
        verify(profile, never()).upsertAsset(any(), any());
    }

    @Test
    void aShownPreviewOnlyCountsForTheVeryNextMessage() {
        userSays("Actually, it's 12 lakh");
        pending.endTurn(CONVERSATION, TEXT_ONLY_PREVIEW);
        userSays("what is my net worth?");
        pending.endTurn(CONVERSATION, "Your net worth is not set yet.");
        userSays("yes");
        assertTrue(proposeHdfc(1_200_000).status().startsWith("NOT SAVED"));
        verify(profile, never()).upsertAsset(any(), any());
    }

    @Test
    void shownInMatchesEveryNumberOfTheProposalExactly() {
        var loan = new PendingChanges.Proposal("LOAN", "Home loan", "CREATE", null,
                "HOME_LOAN outstanding ₹40,00,000 (40.00 lakh) at 8.5% a year, EMI ₹35,000, 180 months remaining",
                "NOT SAVED");
        String shown = "Home loan: ₹40,00,000 at 8.5% a year, EMI ₹35,000, 180 months remaining. Save it?";
        assertTrue(PendingChanges.shownIn(shown, loan));
        assertFalse(PendingChanges.shownIn(shown.replace("8.5%", "8.25%"), loan)); // different rate
        assertFalse(PendingChanges.shownIn(shown.replace("180", "120"), loan));
        var delete = new PendingChanges.Proposal("ASSET", "HDFC savings", "DELETE", "x", "delete", "NOT SAVED");
        assertFalse(PendingChanges.shownIn("Delete HDFC savings?", delete)); // no values to match: never
    }

    @Test
    void anUnconfirmedProposalExpiresAfterOneTurn() {
        userSays("I have 10 lakh in my HDFC savings account");
        proposeHdfc(1_000_000);
        userSays("what is my net worth?");
        userSays("yes");
        assertThrows(IllegalStateException.class, () -> tools.confirmPendingChanges(CTX));
        verify(profile, never()).upsertAsset(any(), any());
    }

    @Test
    void discardDropsPendingChanges() {
        userSays("I have 10 lakh in my HDFC savings account");
        proposeHdfc(1_000_000);
        userSays("no, leave it");
        tools.discardPendingChanges(CTX);
        userSays("yes");
        assertThrows(IllegalStateException.class, () -> tools.confirmPendingChanges(CTX));
    }

    @Test
    void conversationsAreIsolated() {
        userSays("I have 10 lakh in my HDFC savings account");
        proposeHdfc(1_000_000);
        pending.beginTurn("other", "hi");
        pending.beginTurn("other", "yes");
        var otherCtx = new ToolContext(Map.of(PendingChanges.CONVERSATION_ID, "other"));
        assertThrows(IllegalStateException.class, () -> tools.confirmPendingChanges(otherCtx));
    }

    @Test
    void chatSavesAreAlwaysDatedToday() {
        userSays("I have 10 lakh in my HDFC savings account");
        proposeHdfc(1_000_000);
        userSays("yes");
        tools.confirmPendingChanges(CTX);
        ArgumentCaptor<AssetRequest> saved = ArgumentCaptor.forClass(AssetRequest.class);
        verify(profile).upsertAsset(saved.capture(), eq(ChangeSource.CHAT));
        assertNull(saved.getValue().asOfDate()); // ProfileService uses today for a null date
    }

    @Test
    void theModelCannotSendAnAsOfDateOrSeeTheToolContext() {
        String schemas = String.join("\n", Arrays.stream(ToolCallbacks.from(tools))
                .filter(t -> t.getToolDefinition().name().startsWith("propose")
                        || t.getToolDefinition().name().endsWith("PendingChanges"))
                .map(t -> t.getToolDefinition().name() + " " + t.getToolDefinition().inputSchema()).toList());
        assertTrue(schemas.contains("proposeAsset") && schemas.contains("proposeLoan"), schemas);
        assertFalse(schemas.contains("asOfDate"), schemas);
        assertFalse(schemas.contains("ctx") || schemas.contains("ToolContext"), schemas);
        assertTrue(Arrays.stream(ToolCallbacks.from(tools)).noneMatch(t -> t.getToolDefinition().name().startsWith("save")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"yes", "Yes, save it", "yeah", "ok", "okay go ahead", "confirm", "correct", "that's right",
            "save it", "haan"})
    void clearYes(String message) {
        assertTrue(PendingChanges.isClearYes(message));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Actually, it's 12 lakh", "yes but make it 13 lakh", "no", "wait", "yes 12 lakh",
            "I have 1.5 crore in mutual funds", "what is my net worth?", "sure, but change the name", ""})
    void notAClearYes(String message) {
        assertFalse(PendingChanges.isClearYes(message));
    }
}
