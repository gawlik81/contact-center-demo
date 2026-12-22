package com.contactcenter.domain.idempotency;

import com.contactcenter.domain.exception.ConflictException;

/**
 * An {@code Idempotency-Key} cannot be honoured (BE-391). Mapped to HTTP 409 with a machine readable {@code code}, so
 * that a client can tell "fix the request" from "wait" from "check the result before trying again".
 */
public class IdempotencyConflictException extends ConflictException {

    /** Why the key was refused. */
    public enum Code {
        /** The key was already used with a different request: a client bug, retrying cannot help. */
        KEY_REUSED_WITH_DIFFERENT_REQUEST,
        /** The first request with this key is still running: retry later with the same key. */
        REQUEST_IN_PROGRESS,
        /**
         * The first request with this key may or may not have taken effect (e.g. SMTP failed after the data was
         * sent). It is NOT repeated: check the result (sent items) and use a new key only if it really did not happen.
         */
        OUTCOME_UNKNOWN,
        /** The first request succeeded but its result no longer exists (e.g. removed by retention). */
        RESULT_UNAVAILABLE
    }

    private final Code code;

    public IdempotencyConflictException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code getCode() {
        return code;
    }
}
