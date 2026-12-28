package com.contactcenter.domain.telephony.ringfirst;

/**
 * How a ring-first attempt ended (BE-356 records it, BE-357 acts on it).
 *
 * <p>What BE-357 does (see {@code RingFirstServiceImpl}): {@link #NO_ANSWER}, {@link #REJECTED}, {@link #UNREGISTERED}
 * and {@link #FAILED}: the contact returns to {@code QUEUED}, the agent is excluded for it and goes to {@code BREAK}
 * with a reason ({@code NO_ANSWER} when the phone rang, {@code REJECTED}, {@code UNREACHABLE} otherwise);
 * {@link #LOST}: same without BREAK; {@link #NOT_CREATED}: only the exclusion. {@link #CANCELED},
 * {@link #COMPLETED}, {@link #ASSIGN_REFUSED} and {@link #NO_DIAL_TARGET} change nothing (the customer left / the
 * conversation happened / the contact moved on / BE-355 handling).
 *
 * <p>Provider mapping (spike W0, BE-349): answered then ended = {@code completed} 200; {@code no-answer} 487 =
 * {@link #NO_ANSWER}; {@code no-answer} 480 (no registered device, under 1 s, no {@code ringing}) =
 * {@link #UNREGISTERED}; {@code busy} 600 = {@link #REJECTED} (on an agent leg: declined on the phone);
 * {@code canceled} 487 = {@link #CANCELED}.
 */
public enum AgentLegOutcome {

    /** The agent answered and the leg ended later (normal end of the conversation on the phone side). */
    COMPLETED,
    /** The phone rang (or was unreachable) and nobody answered: SIP 487 / timeout. */
    NO_ANSWER,
    /** The agent declined on the phone ({@code busy}, SIP 600). Distinct from {@link #NO_ANSWER} for BE-357. */
    REJECTED,
    /** Twilio had no registration for the identity ({@code no-answer} with SIP 480, no {@code ringing}). */
    UNREGISTERED,
    /** The provider reported {@code failed}, or the leg certainly was not created. */
    FAILED,
    /** The server cancelled / ended the leg (customer hung up, contact released). */
    CANCELED,
    /** The agent has no live device (MOBILE channel): no leg was dialled (BE-355 no-target handling). */
    NO_DIAL_TARGET,
    /**
     * BE-357: the provider certainly refused to create the leg (or there was no customer call to attach it to). The
     * agent is not blamed (no BREAK); the agent is only excluded for the contact.
     */
    NOT_CREATED,
    /**
     * BE-357: no terminal callback within ring time + margin and the provider has no such leg (or its SID was never
     * learnt): the attempt is closed by reconciliation. The contact goes back to the queue with the agent excluded,
     * but the agent is NOT put on BREAK (nothing proves their phone is at fault).
     */
    LOST,
    /** The agent answered, but the contact could not be given to the agent any more; the leg was ended. */
    ASSIGN_REFUSED
}
