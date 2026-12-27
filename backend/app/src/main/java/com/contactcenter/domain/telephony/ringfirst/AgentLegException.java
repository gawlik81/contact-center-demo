package com.contactcenter.domain.telephony.ringfirst;

import com.contactcenter.domain.telephony.TelephonyAdapter.TelephonyException;

/**
 * Failure to create an agent leg (BE-356). Two kinds, told apart on purpose (BE-311 / BE-377: a network error is NOT a
 * rejection): {@link NotCreated} (the provider certainly did not create it) and {@link OutcomeUnknown} (no answer: the
 * leg may exist and ring).
 */
public abstract class AgentLegException extends TelephonyException {

    protected AgentLegException(String message, Throwable cause) {
        super(null, message, cause);
    }

    /** The provider answered with a refusal (4xx) or the connection never opened: no leg exists. */
    public static final class NotCreated extends AgentLegException {
        public NotCreated(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * The request may have been executed (timeout, reset, 5xx, no code). The caller must NOT dial again and must NOT
     * release the contact on the strength of this alone; callbacks of the attempt (correlated by the attempt id in the
     * callback URL) settle it.
     */
    public static final class OutcomeUnknown extends AgentLegException {
        public OutcomeUnknown(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
