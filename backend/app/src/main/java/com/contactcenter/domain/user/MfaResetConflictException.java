package com.contactcenter.domain.user;

import com.contactcenter.domain.exception.ConflictException;

/**
 * The MFA of the account cannot be reset in its current state (BE-373). HTTP 409 with a machine-readable
 * {@code code} that the UI maps to a message.
 */
public class MfaResetConflictException extends ConflictException {

    /** Codes of the 409 responses of {@code POST /api/auth/mfa/reset/{userId}}. */
    public enum Code {
        /** An administrator tried to reset his own MFA (that would lock him out of the account recovery path). */
        MFA_RESET_SELF,
        /** The target account has no active MFA, so there is nothing to reset. */
        MFA_NOT_ENABLED
    }

    private final Code code;

    public MfaResetConflictException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code getCode() {
        return code;
    }
}
