package com.contactcenter.domain.voicebot;

import lombok.Getter;

/** The tenant exceeded its own limit of connection tests (BE-330); HTTP 429. */
@Getter
public class VoicebotConnectionTestRateLimitedException extends RuntimeException {

    private final long retryAfterSeconds;

    public VoicebotConnectionTestRateLimitedException(long retryAfterSeconds) {
        super("Zbyt wiele testów połączenia - spróbuj ponownie za chwilę");
        this.retryAfterSeconds = retryAfterSeconds;
    }
}
