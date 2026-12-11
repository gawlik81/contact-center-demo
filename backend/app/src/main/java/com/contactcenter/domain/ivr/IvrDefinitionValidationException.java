package com.contactcenter.domain.ivr;

import java.util.Map;

/**
 * Invalid IVR tree definition (HTTP 400, {@code errors} = {@code nodes.<node_id>.<field>} to message).
 */
public class IvrDefinitionValidationException extends RuntimeException {

    private final Map<String, String> errors;

    public IvrDefinitionValidationException(Map<String, String> errors) {
        super("Invalid IVR definition: " + errors.keySet());
        this.errors = Map.copyOf(errors);
    }

    public Map<String, String> getErrors() {
        return errors;
    }
}
