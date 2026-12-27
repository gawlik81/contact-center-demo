package com.contactcenter.domain.telephony.ringfirst;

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
}
