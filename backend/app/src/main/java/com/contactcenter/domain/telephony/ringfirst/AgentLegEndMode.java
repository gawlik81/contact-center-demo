package com.contactcenter.domain.telephony.ringfirst;

/**
 * How to end an agent leg. Twilio (spike W0, BE-349): {@code Status=canceled} works only while the leg still rings and
 * has NO effect after the agent answered, where {@code Status=completed} is needed.
 */
public enum AgentLegEndMode {
    /** The leg rings: {@code Status=canceled}. */
    CANCEL,
    /** The leg is answered: {@code Status=completed}. */
    COMPLETE
}
