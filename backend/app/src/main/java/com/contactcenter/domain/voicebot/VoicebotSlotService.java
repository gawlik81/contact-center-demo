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

    /**
     * How many bot sessions one call may have (BE-339, a platform constant). A slot is held per session, so the
     * members of one call are {@code callSid} (a session started before BE-339 had no number) and
     * {@code callSid#1 .. callSid#MAX}.
     */
    int MAX_BOT_SESSIONS_PER_CALL = 3;

    /** The slot member of one bot session of a call; {@code sessionNumber <= 0} is a session without a number. */
    static String member(String callSid, int sessionNumber) {
        return sessionNumber > 0 ? callSid + "#" + sessionNumber : callSid;
    }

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

    /**
     * Idempotent; only the tenant that holds the slot can release it. Never throws.
     *
     * @param callSid the member the slot was taken with: the CallSid, or {@link #member} of a numbered session
     */
    void release(UUID tenantId, String callSid);

    /** Frees every slot of the call, whatever the session (the call is over). Idempotent, never throws. */
    void releaseCall(UUID tenantId, String callSid);

    /**
     * Frees every slot of the call except the one of {@code keepSession}: a new session never starts while an earlier
     * one of the same call still holds a slot (BE-339). Idempotent, never throws.
     */
    void releaseOtherSessions(UUID tenantId, String callSid, int keepSession);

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
