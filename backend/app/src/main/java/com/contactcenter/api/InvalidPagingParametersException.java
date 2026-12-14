package com.contactcenter.api;

import java.util.Map;

/**
 * Thrown by {@link PagingParamsInterceptor} when a request carries an out-of-range paging parameter
 * ({@code page < 0} or {@code size < 1}). Mapped to HTTP 400 {@code validation-failed} by
 * {@link GlobalExceptionHandler} (same problem+json shape as other parameter validation errors).
 *
 * <p>The messages never contain the submitted value.
 */
public class InvalidPagingParametersException extends RuntimeException {

    private final transient Map<String, String> errors;

    public InvalidPagingParametersException(Map<String, String> errors) {
        super("Invalid paging parameters: " + errors.keySet());
        this.errors = Map.copyOf(errors);
    }

    /** Parameter name to constraint message. */
    public Map<String, String> getErrors() {
        return errors;
    }
}
