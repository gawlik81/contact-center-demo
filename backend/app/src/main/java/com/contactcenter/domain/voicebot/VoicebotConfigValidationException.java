package com.contactcenter.domain.voicebot;

import java.util.Map;

/**
 * Invalid input of {@code PUT /api/supervisor/voicebot-config} (HTTP 400, {@code errors} = field to message). Messages
 * never contain the submitted values (the API key must not be echoed back).
 */
public class VoicebotConfigValidationException extends RuntimeException {

    private final Map<String, String> errors;

    public VoicebotConfigValidationException(Map<String, String> errors) {
        super("Invalid voicebot configuration: " + errors.keySet());
        this.errors = Map.copyOf(errors);
    }

    public Map<String, String> getErrors() {
        return errors;
    }
}
