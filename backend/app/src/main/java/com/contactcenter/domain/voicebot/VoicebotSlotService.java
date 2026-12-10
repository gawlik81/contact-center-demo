package com.contactcenter.domain.voicebot;

import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * Counter of concurrent bot calls per tenant and platform-wide (EPIC-35, BE-327). A "slot" is held by one {@code callSid}
 * from the moment the call is handed to the bot until it ends; it is taken BEFORE register-call, because that is the only
 * protection against ElevenLabs queueing or bursting (BE-318, OD-6).
 *
 * <p><strong>Never throws</strong> into the call path: a Redis (or limit lookup) failure is {@link Acquisition#UNAVAILABLE}
 * and the caller goes to the consultant queue. A slot whose {@link #release} never comes (dropped connection) expires
 * after {@code voicebot.platform.slot-ttl}; a call longer than that loses its slot (the counter then under-counts, which
 * is the safe side for the caller and the unsafe side for the ElevenLabs plan - keep the limit below the plan).
 *
 * <p>Lowering a tenant's limit never removes or interrupts existing slots: it only blocks new ones until the count drops.
 */
public interface VoicebotSlotService {

    enum Acquisition {
        /** The slot was taken now: the caller owns it and must release it if the call does not go on. */
        ACQUIRED,
        /**
         * The same {@code callSid} already held the slot (repeated {@code /voice}): the call may go on, but the slot
         * belongs to the earlier attempt, so a failure of THIS attempt must not release it.
         */
        ALREADY_HELD,
        /** The tenant has reached {@code max_concurrent_calls}. */
        TENANT_LIMIT,
        /** The platform ceiling ({@code voicebot.platform.global-max-concurrent-calls}) has been reached. */
        GLOBAL_CEILING,
        /** {@code max_concurrent_calls = 0}: the tenant's bot is paused. */
        PAUSED,
        /** Redis (or the limit lookup) failed; nothing is known about the capacity. */
        UNAVAILABLE
    }

    /**
     * @param tenantLimit the limit the caller has already read from the configuration the call is started with
     *                    ({@code null} = no tenant limit, {@code 0} = paused)
     */
    Acquisition acquire(UUID tenantId, String callSid, Integer tenantLimit);

    /** Idempotent; only the tenant that holds the slot can release it. Never throws. */
    void release(UUID tenantId, String callSid);

    /**
     * Counts a call that was not given to the bot because of the limit ({@code CAPACITY} or {@code PAUSED}) in the
     * per-day Redis counter read by BE-329. Best effort: never throws.
     */
    void recordSkipped(UUID tenantId, String reason);

    /** Calls skipped because of the limit or pause: today (UTC) and in the last 7 days including today. */
    record SkippedCalls(long today, long last7Days) {}

    /** Reads the counters written by {@link #recordSkipped}; zeros when there is no data, empty when Redis fails. */
    Optional<SkippedCalls> skippedCalls(UUID tenantId);

    /** Slots of the tenant that have not expired; empty when Redis cannot be read. */
    OptionalLong activeCount(UUID tenantId);

    /** Slots of all tenants that have not expired; empty when Redis cannot be read. */
    OptionalLong activeCountGlobal();
}
