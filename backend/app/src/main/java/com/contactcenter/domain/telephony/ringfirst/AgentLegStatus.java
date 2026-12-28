package com.contactcenter.domain.telephony.ringfirst;

/**
 * State of one ring-first attempt (BE-356, ADR-17). Monotonic: a state never goes back to a lower {@link #rank()},
 * so a repeated or late provider callback can never rewind it.
 */
public enum AgentLegStatus {

    /** The leg was requested (or its creation outcome is unknown); no provider callback yet. */
    DIALING(0),
    /** The phone received the invitation ("ringing" callback). */
    RINGING(1),
    /** The agent picked up ("in-progress" callback, or "completed" with SIP 200 seen first). */
    ANSWERED(2),
    /** Terminal; see {@link AgentLegOutcome}. */
    ENDED(3);

    private final int rank;

    AgentLegStatus(int rank) {
        this.rank = rank;
    }

    public int rank() {
        return rank;
    }

    /** Still waiting for the agent: nothing was answered or ended yet. */
    public boolean isRinging() {
        return this == DIALING || this == RINGING;
    }
}
