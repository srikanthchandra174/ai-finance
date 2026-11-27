package com.example.aifinance.ai.tools;

import com.example.aifinance.ai.guard.NumericEcho;
import com.example.aifinance.profile.ProfileDtos.ChangeResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Two-step profile writes, enforced in Java rather than by the prompt.
 *
 * <p>Write tools only PROPOSE a change; it is held here, keyed by conversation. It is applied only when
 * the model calls confirm in the NEXT turn and the user's message in that turn is a clear yes. So the
 * model cannot save in the same turn it proposes, and cannot save on a turn where the user said anything
 * other than yes ("Actually, it's 12 lakh" is a correction, not a confirmation). A proposal not
 * confirmed in the very next turn expires.
 *
 * <p>One exception to "propose in an earlier turn": if the model showed a preview without calling propose
 * and proposes only once the user says yes, the proposal counts as approved when the reply the user said yes
 * to contained the item's name and every value of the proposal exactly. The user still approved exactly what
 * gets saved.
 *
 * <p>In memory, like the chat memory. Bounded in the number of conversations. Never logged.
 */
@Component
public class PendingChanges {

    /** Tool context key carrying the conversation id (set by ChatController). */
    public static final String CONVERSATION_ID = "conversationId";

    private static final int MAX_CONVERSATIONS = 50;

    // A short reply that starts with a yes and contains nothing that sounds like a change of mind.
    private static final Pattern YES = Pattern.compile(
            "^\\s*(yes|yeah|yep|yup|y|ok|okay|sure|confirm(ed)?|correct|right|go ahead|save( it)?|do it|"
                    + "please (do|save)|that'?s (right|correct)|that is (right|correct)|looks good|haan|ha|ji)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DOUBT = Pattern.compile(
            "\\b(no|not|don'?t|dont|wait|actually|but|instead|change|wrong|cancel|hold|except|however)\\b|\\d",
            Pattern.CASE_INSENSITIVE);

    /** What the model sees after proposing: nothing has been written yet. */
    public record Proposal(String entityType, String name, String action, @NumericEcho String current,
                           @NumericEcho String proposed, String status) {
    }

    public record Confirmation(List<ChangeResult> saved) {
    }

    private record Pending(Proposal proposal, int proposedInTurn, Supplier<ChangeResult> apply) {
    }

    private static final class Conversation {
        int turn;
        boolean userSaidYes;
        /** The reply the user saw before writing the current message; null if unknown. */
        String previousReply;
        String lastReply;
        final Map<String, Pending> pending = new LinkedHashMap<>();
    }

    private final Map<String, Conversation> conversations = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Conversation> eldest) {
            return size() > MAX_CONVERSATIONS;
        }
    };

    /** Called once per user message, before the model runs. Expires proposals older than the previous turn. */
    public synchronized void beginTurn(String conversationId, String userMessage) {
        Conversation c = conversations.computeIfAbsent(conversationId, k -> new Conversation());
        c.turn++;
        c.userSaidYes = isClearYes(userMessage);
        c.previousReply = c.lastReply;
        c.lastReply = null;
        c.pending.values().removeIf(p -> p.proposedInTurn() < c.turn - 1);
    }

    /** Status returned when the model re-proposes, on a yes turn, exactly what the user just approved. */
    static final String ALREADY_PROPOSED = "ALREADY PROPOSED in your previous reply, and the user's current message "
            + "is a clear yes to it. NOT SAVED YET: call confirmPendingChanges now to save it. Do not propose again.";

    synchronized Proposal propose(String conversationId, Proposal proposal, Supplier<ChangeResult> apply) {
        Conversation c = conversation(conversationId);
        String key = proposal.entityType() + ":" + proposal.name().trim().toLowerCase(Locale.ROOT);
        Pending previous = c.pending.get(key);
        // The model sometimes answers the user's "yes" by proposing the same preview again instead of confirming.
        // Replacing it would restart the wait and the user could never save. Keep the approved one, unchanged,
        // only when the user said yes and the preview they saw is identical; any other change must be shown again.
        if (c.userSaidYes && previous != null && previous.proposedInTurn() == c.turn - 1
                && samePreview(previous.proposal(), proposal)) {
            Proposal p = previous.proposal();
            return new Proposal(p.entityType(), p.name(), p.action(), p.current(), p.proposed(), ALREADY_PROPOSED);
        }
        // The model sometimes shows a preview without calling the propose tool, then proposes only after the
        // user's "yes", which would make the user confirm twice (golden case h). Accept it as already approved
        // only when the reply the user said yes to showed this item and every value in this proposal.
        boolean previousIsLive = previous != null && previous.proposedInTurn() == c.turn - 1;
        if (c.userSaidYes && !previousIsLive && shownIn(c.previousReply, proposal)) {
            c.pending.put(key, new Pending(proposal, c.turn - 1, apply));
            return new Proposal(proposal.entityType(), proposal.name(), proposal.action(), proposal.current(),
                    proposal.proposed(), SHOWN_AND_APPROVED);
        }
        // A newer proposal for the same item (a correction) replaces the old one.
        c.pending.put(key, new Pending(proposal, c.turn, apply));
        return proposal;
    }

    /** Status returned when the user's yes answers a preview the model showed without proposing it. */
    static final String SHOWN_AND_APPROVED = "SHOWN AND APPROVED: your previous reply showed exactly these values "
            + "and the user's current message is a clear yes. NOT SAVED YET: call confirmPendingChanges now to save "
            + "it. Do not propose again.";

    // "(12.00 lakh)" restates the amount before it; the model may round it differently, so it is not required.
    private static final Pattern WORDS_AMOUNT = Pattern.compile("\\(\\d+(\\.\\d+)? (lakh|crore)\\)");
    private static final Pattern NUMBER = Pattern.compile("₹-?\\d[\\d,]*(\\.\\d+)?|\\d+(\\.\\d+)?");

    /**
     * True if {@code reply} names the item and contains every number of the proposed value exactly as Java
     * formats it ("₹12,00,000", "8.5"). Proposals without numbers (deletes) never match, and anything written
     * differently falls back to the normal propose-then-confirm wait.
     */
    static boolean shownIn(String reply, Proposal proposal) {
        if (reply == null || proposal.proposed() == null
                || !reply.toLowerCase(Locale.ROOT).contains(proposal.name().trim().toLowerCase(Locale.ROOT))) {
            return false;
        }
        var numbers = NUMBER.matcher(WORDS_AMOUNT.matcher(proposal.proposed()).replaceAll(""));
        boolean any = false;
        while (numbers.find()) {
            any = true;
            String n = numbers.group();
            if (!Pattern.compile("(?<![\\d.,])" + Pattern.quote(n) + "(?![\\d]|[.,]\\d)").matcher(reply).find()) {
                return false;
            }
        }
        return any;
    }

    private static boolean samePreview(Proposal a, Proposal b) {
        return a.entityType().equals(b.entityType()) && a.name().equalsIgnoreCase(b.name().trim())
                && a.action().equals(b.action()) && java.util.Objects.equals(a.current(), b.current())
                && java.util.Objects.equals(a.proposed(), b.proposed());
    }

    synchronized Confirmation confirm(String conversationId) {
        Conversation c = conversation(conversationId);
        List<Map.Entry<String, Pending>> ready = c.pending.entrySet().stream()
                .filter(e -> e.getValue().proposedInTurn() == c.turn - 1).toList();
        if (ready.isEmpty()) {
            throw new IllegalStateException("Nothing is waiting for confirmation. Propose the change first, show it "
                    + "to the user, and let them confirm in their next message.");
        }
        if (!c.userSaidYes) {
            throw new IllegalStateException("NOT SAVED. The user's current message is not a clear yes, so the "
                    + "pending change cannot be confirmed. If they corrected a value, propose it again; otherwise "
                    + "ask them to confirm.");
        }
        List<ChangeResult> saved = new ArrayList<>();
        for (Map.Entry<String, Pending> e : ready) {
            saved.add(e.getValue().apply().get());
            c.pending.remove(e.getKey());
        }
        return new Confirmation(List.copyOf(saved));
    }

    /** Warning shown when the user said yes but the model did not confirm (it may still claim it saved). */
    public static final String NOT_CONFIRMED_WARNING = "Nothing was saved this turn, whatever the reply says: the "
            + "change you approved is still waiting. Reply yes again to save it.";

    /**
     * Called after the model has replied. If the user said a clear yes but a change they approved is still
     * pending (the model did not call confirm), keeps it confirmable for one more turn and returns true so the
     * caller can warn. The proposal is unchanged, so the next yes still applies exactly what the user saw.
     * {@code reply} is what the user now sees; their next yes may approve a preview in it (see propose).
     */
    public synchronized boolean endTurn(String conversationId, String reply) {
        Conversation c = conversations.get(conversationId);
        if (c != null) {
            c.lastReply = reply;
        }
        if (c == null || !c.userSaidYes) {
            return false;
        }
        boolean stranded = false;
        for (Map.Entry<String, Pending> e : c.pending.entrySet()) {
            Pending p = e.getValue();
            if (p.proposedInTurn() == c.turn - 1) {
                e.setValue(new Pending(p.proposal(), c.turn, p.apply()));
                stranded = true;
            }
        }
        return stranded;
    }

    /** Drops everything held for a deleted conversation, including changes waiting for confirmation. */
    public synchronized void forget(String conversationId) {
        conversations.remove(conversationId);
    }

    synchronized int discard(String conversationId) {
        Conversation c = conversation(conversationId);
        int n = c.pending.size();
        c.pending.clear();
        return n;
    }

    static boolean isClearYes(String message) {
        if (message == null || message.length() > 60) {
            return false;
        }
        return YES.matcher(message).find() && !DOUBT.matcher(message).find();
    }

    private Conversation conversation(String conversationId) {
        Conversation c = conversations.get(conversationId);
        if (c == null) {
            throw new IllegalStateException("Unknown conversation; beginTurn was not called.");
        }
        return c;
    }
}
