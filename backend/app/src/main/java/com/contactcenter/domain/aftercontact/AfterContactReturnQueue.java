package com.contactcenter.domain.aftercontact;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The delay queue of the automatic AFTER_CONTACT -> AVAILABLE return of mobile agents (EPIC-36, BE-359), plus the
 * marker that ONE specific call was dialled to the agent's PHONE (needed by the campaign dialer, which does not go
 * through ring-first, see {@link MobileAfterContactService#recordCallLeg}). The marker carries the identity of the call
 * (its call SID) and is honoured only for that same call, so a marker left behind by another call can never schedule a
 * return for a call it does not belong to.
 *
 * <p>Shared between instances (Redis in production): whichever instance polls first picks an entry up, and the
 * compare-and-set on the agent's row makes a duplicate harmless, so the queue itself needs no exactly-once guarantee.
 */
public interface AfterContactReturnQueue {

    /**
     * One scheduled return.
     *
     * @param since  the {@code status_changed_at} of the AFTER_CONTACT period this return is pinned to
     * @param dueAt  when the return becomes due
     */
    record Entry(UUID tenantId, UUID agentId, Instant since, Instant dueAt) {
    }

    /** Schedules (idempotently: same tenant, agent and {@code since} = same entry) the return of the agent. */
    void schedule(UUID tenantId, UUID agentId, Instant since, Instant dueAt);

    /** Drops a scheduled return; unknown entry = no-op. */
    void cancel(UUID tenantId, UUID agentId, Instant since);

    /** Entries due at {@code now} (oldest first), at most {@code limit}; they stay queued until {@link #remove}. */
    List<Entry> due(Instant now, int limit);

    /** Removes a processed entry; unknown entry = no-op. */
    void remove(Entry entry);

    /** Moves a failing entry to {@code retryAt} so that it cannot starve the entries behind it; unknown entry = no-op. */
    void retryLater(Entry entry, Instant retryAt);

    /**
     * Marks that the call {@code callId} of the agent was dialled to the PHONE ({@code mobile}); {@code false} (a dial to
     * the browser) deletes any marker of the agent.
     */
    void markCallLeg(UUID tenantId, UUID agentId, String callId, boolean mobile);

    /**
     * Reads and clears the marker of {@link #markCallLeg}; {@code true} only when the marker belongs to the call
     * {@code callId} (a marker of another call is left alone and is never honoured for this one).
     */
    boolean consumeMobileCallMark(UUID tenantId, UUID agentId, String callId);
}
