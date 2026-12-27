package com.contactcenter.domain.telephony.ringfirst;

/**
 * How a ring-first attempt ended. The attempt model that BE-357 reads to decide what happens to the contact and the
 * agent (this ticket only RECORDS it, nothing is re-routed on the strength of it).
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
    /** The agent answered, but the contact could not be given to the agent any more; the leg was ended. */
    ASSIGN_REFUSED
}
