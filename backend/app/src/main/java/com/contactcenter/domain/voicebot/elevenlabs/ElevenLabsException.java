package com.contactcenter.domain.voicebot.elevenlabs;

/** ElevenLabs did not give us usable TwiML. Messages never contain keys or response bodies. */
public class ElevenLabsException extends RuntimeException {

    /** True for failures that may pass on a second attempt (timeout, transport error, 5xx). */
    private final boolean retryable;

    public ElevenLabsException(String message) {
        this(message, null, false);
    }

    public ElevenLabsException(String message, Throwable cause) {
        this(message, cause, false);
    }

    public ElevenLabsException(String message, Throwable cause, boolean retryable) {
        super(message, cause);
        this.retryable = retryable;
    }

    public boolean isRetryable() {
        return retryable;
    }
}
