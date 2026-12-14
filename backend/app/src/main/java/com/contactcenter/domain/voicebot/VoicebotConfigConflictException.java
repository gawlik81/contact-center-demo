package com.contactcenter.domain.voicebot;

import com.contactcenter.domain.exception.ConflictException;

/**
 * The voicebot configuration cannot be saved in its current state (HTTP 409 with a machine-readable {@code code} that
 * the UI maps to a message). The message is shown to the administrator, so it never carries configuration values.
 */
public class VoicebotConfigConflictException extends ConflictException {

    /** Codes of the 409 responses of {@code /api/supervisor/voicebot-config}. */
    public enum Code {
        /** {@code enabled=true} but the platform permission {@code ai_agents_enabled} is off (OD-2). */
        AI_AGENTS_NOT_ALLOWED,
        /** {@code enabled=true} but the agent id, API key or tool secret is missing. */
        CONFIGURATION_INCOMPLETE,
        /** The {@code version} of the request is not the current one (somebody saved in the meantime). */
        VERSION_CONFLICT
    }

    private final Code code;

    public VoicebotConfigConflictException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code getCode() {
        return code;
    }
}
