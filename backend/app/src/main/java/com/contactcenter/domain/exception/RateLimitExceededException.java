package com.contactcenter.domain.exception;

/**
 * Rzucany gdy klient przekroczy dopuszczalną liczbę prób logowania w oknie czasowym.
 *
 * <p>Obsługiwany przez {@code GlobalExceptionHandler} → HTTP 429 Too Many Requests
 * z nagłówkiem {@code Retry-After: 900} (15 minut).
 */
public class RateLimitExceededException extends RuntimeException {

    /** Window length used when the limiter cannot tell the remaining time (the login limiter's fixed window). */
    public static final long DEFAULT_RETRY_AFTER_SECONDS = 900L;

    private final long retryAfterSeconds;

    public RateLimitExceededException(String message) {
        this(message, DEFAULT_RETRY_AFTER_SECONDS);
    }

    /** @param retryAfterSeconds real remaining seconds of the window (becomes {@code Retry-After}); at least 1 */
    public RateLimitExceededException(String message, long retryAfterSeconds) {
        super(message);
        this.retryAfterSeconds = Math.max(1L, retryAfterSeconds);
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
