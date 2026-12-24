package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.exception.ConflictException;

/**
 * The voice channel cannot be switched in the agent's current state (BE-353). HTTP 409 with a machine-readable
 * {@code code} that the UI and the app map to a message.
 */
public class VoiceEndpointConflictException extends ConflictException {

    /** Codes of the 409 responses of {@code PUT /api/agent/me/voice-endpoint}. */
    public enum Code {
        /** The agent has a call in progress or ringing (open PHONE contact, dialer record or callback): ADR-18. */
        CALL_IN_PROGRESS,
        /** {@code MOBILE} was requested but the agent has no live mobile device (none, revoked, session ended). */
        NO_ACTIVE_DEVICE
    }

    private final Code code;

    public VoiceEndpointConflictException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code getCode() {
        return code;
    }
}
