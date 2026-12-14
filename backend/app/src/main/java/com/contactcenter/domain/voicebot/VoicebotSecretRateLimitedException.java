package com.contactcenter.domain.voicebot;

/** Too many tool-secret rotations of the tenant in the current window (HTTP 429, {@code Retry-After}). */
public class VoicebotSecretRateLimitedException extends RuntimeException {

    private final long retryAfterSeconds;

    public VoicebotSecretRateLimitedException(long retryAfterSeconds) {
        super("Zbyt wiele rotacji sekretu narzędzia - spróbuj ponownie później");
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
