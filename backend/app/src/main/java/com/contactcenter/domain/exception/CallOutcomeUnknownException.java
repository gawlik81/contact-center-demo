package com.contactcenter.domain.exception;

/**
 * An outbound call was requested but Twilio gave no answer and the call could not be found afterwards (BE-311):
 * the call may exist, so the caller must not simply redial. Mapped to HTTP 502 {@code CALL_OUTCOME_UNKNOWN}.
 */
public class CallOutcomeUnknownException extends RuntimeException {

    public CallOutcomeUnknownException(String message, Throwable cause) {
        super(message, cause);
    }
}
