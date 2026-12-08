package com.contactcenter.domain.voicebot.elevenlabs;

/** ElevenLabs did not give us usable TwiML. Messages never contain keys or response bodies. */
public class ElevenLabsException extends RuntimeException {

    public ElevenLabsException(String message) {
        super(message);
    }

    public ElevenLabsException(String message, Throwable cause) {
        super(message, cause);
    }
}
