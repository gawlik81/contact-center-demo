package com.contactcenter.domain.telephony.ringfirst;

import lombok.Builder;

import java.time.Instant;
import java.util.UUID;

/**
 * One ring-first attempt: the agent leg created for a contact assigned to a MOBILE agent (BE-356). Immutable; the
 * {@link AgentLegStore} changes it only by compare-and-set on {@link #version()}.
 *
 * <p>The attempt id is OUR identifier (carried in the callback URL, signed by Twilio's request signature). The
 * provider call SID is bound to it by the first callback or by the create response, so a leg whose creation outcome is
 * unknown (lost response) is still correlated when its callbacks arrive.
 *
 * @param attemptId        our id of the attempt; part of the status callback URL
 * @param legSid           provider SID of the agent leg; {@code null} until known (create response / first callback)
 * @param tenantId         tenant owning the attempt
 * @param contactId        the contact being offered
 * @param agentId          the agent who is rung
 * @param customerCallSid  SID of the customer's call (the session the leg belongs to)
 * @param status           see {@link AgentLegStatus}
 * @param outcome          set when {@code status == ENDED}
 * @param lastSequence     highest provider {@code SequenceNumber} applied; {@code null} = none yet
 * @param version          compare-and-set counter, incremented by every write
 * @param creationUnknown  the create request got no answer: the leg may or may not exist (never re-dialled)
 * @param endRequested     the server wants the leg gone (customer hung up / contact released)
 * @param endDispatched    the end request ({@code canceled} / {@code completed}) was sent to the provider
 * @param completeOnEnd    the end must be {@code completed} even if the leg looks unanswered (it may have been answered
 *                         unnoticed: released after the ring timeout / unknown state); {@code canceled} would be a no-op
 * @param assignPending   the agent answered but assigning the contact failed on an INFRASTRUCTURE error: the live call is
 *                         kept and the assignment is retried by the next applied callback / the BE-357 reconciliation
 * @param ringTimeoutSeconds the ring time this attempt was created with (the tenant's value, BE-357); {@code 0} =
 *                         unknown (an attempt stored before BE-357): the configured fallback applies
 * @param dispositionStage what became of the contact and the agent after an UNANSWERED end: {@code 0} nothing yet,
 *                         {@code 1} the contact went back to the queue (agent BREAK still pending), {@code 2} done.
 *                         Lets a failed step be retried exactly (reconciliation) without doing a done step twice
 * @param reconcileAttempts how many reconciliation passes could not reach the provider (bounded, BE-357)
 * @param createdAt        when the attempt was registered
 * @param ringingAt        when the phone started ringing ({@code ringing} callback); {@code null} = never
 * @param answeredAt       when the answer was applied to the contact; {@code null} = never
 * @param endedAt          when the attempt ended
 * @param outbound         BE-360: the leg of an agent-initiated (outbound) call, {@code intent=outbound} (ADR-20); an
 *                         unanswered end ends the customer's call instead of re-queuing the contact
 * @param orphanEndPending BE-360: the provider did not accept the end of a leg whose SID arrived after the attempt was
 *                         closed; the reconciliation retries it
 * @param web              BE-433: the leg rings the agent's browser (only a takeover of a dialer / callback call does
 *                         that); it is answered with {@code /answer}, declined with {@code /reject}
 * @param takeover         BE-433: the leg of a progressive dialer / scheduled callback call ({@code outbound} is also
 *                         set, but the app is NOT told {@code intent=outbound}); an unanswered end puts the agent on
 *                         BREAK and passes the call to another agent ({@link DialerLegTakeover}). Absent in attempts
 *                         stored by an older instance: {@code false}
 */
@Builder(toBuilder = true)
public record AgentLeg(
        UUID attemptId,
        String legSid,
        UUID tenantId,
        UUID contactId,
        UUID agentId,
        String customerCallSid,
        AgentLegStatus status,
        AgentLegOutcome outcome,
        Long lastSequence,
        long version,
        boolean creationUnknown,
        boolean endRequested,
        boolean endDispatched,
        boolean completeOnEnd,
        boolean assignPending,
        int ringTimeoutSeconds,
        int dispositionStage,
        int reconcileAttempts,
        Instant createdAt,
        Instant ringingAt,
        Instant answeredAt,
        Instant endedAt,
        boolean outbound,
        boolean orphanEndPending,
        boolean takeover,
        boolean web) {
}
