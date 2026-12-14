package com.contactcenter.domain.voicebot.elevenlabs;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * Legacy singleton form of the signature check (BE-307) keyed with the global {@code ELEVENLABS_WEBHOOK_SECRET}; the
 * algorithm itself lives in {@link ElevenLabsSignatureVerifier}, shared with the per-tenant route (BE-326).
 *
 * <p>TODO(BE-333): removed with the global post-call route.
 */
@Slf4j
@Component
@ConditionalOnElevenLabsPocBridge
public class ElevenLabsWebhookSignature {

    static final Duration MAX_AGE = ElevenLabsSignatureVerifier.MAX_AGE;
    static final Duration MAX_CLOCK_SKEW = ElevenLabsSignatureVerifier.MAX_CLOCK_SKEW;

    private final String secret;

    ElevenLabsWebhookSignature(ElevenLabsPocProperties properties) {
        String configured = properties.getWebhookSecret();
        if (configured == null || configured.isBlank()) {
            this.secret = null;
            log.warn("[ElevenLabs] ELEVENLABS_WEBHOOK_SECRET is not set: post-call webhooks are rejected");
        } else {
            this.secret = configured.strip();
        }
    }

    public boolean isConfigured() {
        return secret != null;
    }

    /** @param body the request body exactly as received */
    public boolean isValid(String header, byte[] body) {
        return isValid(header, body, Instant.now());
    }

    /**
     * The part of the check that needs no body: the header has both fields and its timestamp is in the window. Says
     * nothing about authenticity, it only spares reading a body that would be rejected anyway.
     */
    public boolean hasAcceptableHeader(String header) {
        return ElevenLabsSignatureVerifier.hasAcceptableHeader(header, Instant.now());
    }

    boolean isValid(String header, byte[] body, Instant now) {
        return secret != null && ElevenLabsSignatureVerifier.isValid(secret, header, body, now);
    }
}
