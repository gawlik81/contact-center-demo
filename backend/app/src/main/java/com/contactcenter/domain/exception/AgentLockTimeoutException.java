package com.contactcenter.domain.exception;

/**
 * The per-agent advisory lock (BE-230) stayed held beyond {@code agent-assignment.lock-timeout-ms} (default 500 ms).
 * Holders keep it for a few milliseconds, so a timeout means transient server-side contention (a slow / stuck
 * transaction), not a client mistake and not client rate limiting - hence HTTP 503 + {@code Retry-After}
 * ({@link com.contactcenter.api.GlobalExceptionHandler}), unlike {@link InvalidOperationException} (409, a state conflict
 * the client has to resolve first). Nothing was written when this is thrown.
 */
public class AgentLockTimeoutException extends RuntimeException {

    /** Machine-readable code exposed as the {@code error} property of the problem+json body (stable, as before BE-238). */
    public static final String ERROR_CODE = "AGENT_LOCK_TIMEOUT";

    /**
     * Default {@code Retry-After} in seconds: 4x the default lock wait (500 ms) - long enough for the usual holder
     * (a few ms) and for a retry not to hit the same contention window, short enough for an interactive "dial" click.
     * The header only has whole-second resolution (minimum 1).
     */
    public static final int DEFAULT_RETRY_AFTER_SECONDS = 2;

    private final int retryAfterSeconds;

    public AgentLockTimeoutException(String message) {
        this(message, DEFAULT_RETRY_AFTER_SECONDS);
    }

    public AgentLockTimeoutException(String message, int retryAfterSeconds) {
        super(message);
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

    public int getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
