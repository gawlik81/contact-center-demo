package com.contactcenter.domain.telephony.ringfirst;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Shared (cross-instance) store of ring-first attempts (BE-356). Holds the per-attempt state that the status
 * callbacks drive. The transition logic lives in {@link RingFirstServiceImpl} (read, compute, compare-and-set), so
 * every implementation only has to be atomic per attempt.
 */
public interface AgentLegStore {

    /** Registers a new attempt (version 0) and makes it the CURRENT attempt of its contact. */
    void create(AgentLeg leg);

    Optional<AgentLeg> find(UUID attemptId);

    /** The latest attempt registered for the contact (it may already be ended). */
    Optional<AgentLeg> findCurrentByContact(UUID tenantId, UUID contactId);

    /**
     * Writes {@code next} only when the stored attempt still has {@code expectedVersion}; the stored version becomes
     * {@code expectedVersion + 1}.
     *
     * @return {@code false} when somebody else changed (or removed) the attempt in the meantime
     */
    boolean compareAndSet(long expectedVersion, AgentLeg next);

    /**
     * BE-360: registers (or postpones) the reconciliation of an outbound attempt: from {@code dueAt} on it is returned
     * by {@link #dueOutbound}. Shared, so that it survives a restart of the instance that rang the phone.
     */
    void watchOutbound(OutboundWatch watch, Instant dueAt);

    /** The watched outbound attempts that are due, oldest first. */
    List<OutboundWatch> dueOutbound(Instant now, int limit);

    void unwatchOutbound(OutboundWatch watch);

    /** Counts a failed retry of a watched attempt (forgotten by {@link #unwatchOutbound}); returns the total. */
    int countOutboundFailure(OutboundWatch watch);

    /** An outbound attempt under watch. */
    record OutboundWatch(UUID tenantId, UUID contactId, UUID attemptId) { }
}
