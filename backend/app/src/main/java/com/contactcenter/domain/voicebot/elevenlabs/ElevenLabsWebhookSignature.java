package com.contactcenter.domain.voicebot.elevenlabs;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Verification of the {@code ElevenLabs-Signature} header (BE-307), as done by {@code construct_event} of the
 * official SDKs ({@code elevenlabs-python/src/elevenlabs/webhooks_custom.py},
 * {@code elevenlabs-js/src/wrapper/webhooks.ts}): the header is {@code t=<unix seconds>,v0=<hex>}, where the hex is
 * HMAC-SHA256 of {@code <t>.<raw body>} keyed with the UTF-8 bytes of the whole webhook secret. The SDKs reject
 * timestamps older than 30 minutes; a limit for timestamps from the future is added here.
 */
@Slf4j
@Component
@ConditionalOnElevenLabsPocBridge
public class ElevenLabsWebhookSignature {

    static final Duration MAX_AGE = Duration.ofMinutes(30);
    /** Not in the SDKs: only for clock differences. */
    static final Duration MAX_CLOCK_SKEW = Duration.ofMinutes(5);

    private static final String ALGORITHM = "HmacSHA256";
    private static final Pattern TIMESTAMP = Pattern.compile("\\d{1,12}");

    private final SecretKeySpec key;

    ElevenLabsWebhookSignature(ElevenLabsPocProperties properties) {
        String secret = properties.getWebhookSecret();
        if (secret == null || secret.isBlank()) {
            this.key = null;
            log.warn("[ElevenLabs] ELEVENLABS_WEBHOOK_SECRET is not set: post-call webhooks are rejected");
        } else {
            this.key = new SecretKeySpec(secret.strip().getBytes(StandardCharsets.UTF_8), ALGORITHM);
        }
    }

    public boolean isConfigured() {
        return key != null;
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
        return parse(header, Instant.now()).isPresent();
    }

    boolean isValid(String header, byte[] body, Instant now) {
        Header parsed = parse(header, now).orElse(null);
        if (key == null || parsed == null) {
            return false;
        }
        byte[] expected = HexFormat.of().formatHex(sign(parsed.timestamp(), body)).getBytes(StandardCharsets.US_ASCII);
        boolean matches = false;
        for (String signature : parsed.signatures()) {
            // Constant time for a given length; the length of a digest is public.
            matches |= MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.UTF_8));
        }
        return matches;
    }

    private record Header(String timestamp, List<String> signatures) {}

    private static Optional<Header> parse(String header, Instant now) {
        if (header == null) {
            return Optional.empty();
        }
        String timestamp = null;
        List<String> signatures = new ArrayList<>();
        for (String part : header.split(",")) {
            String value = part.strip();
            if (value.startsWith("t=")) {
                timestamp = value.substring(2);
            } else if (value.startsWith("v0=") && value.length() > 3) {
                signatures.add(value.substring(3));
            }
        }
        if (timestamp == null || !TIMESTAMP.matcher(timestamp).matches() || signatures.isEmpty()) {
            return Optional.empty();
        }
        Instant signedAt = Instant.ofEpochSecond(Long.parseLong(timestamp));
        if (signedAt.isBefore(now.minus(MAX_AGE)) || signedAt.isAfter(now.plus(MAX_CLOCK_SKEW))) {
            return Optional.empty();
        }
        return Optional.of(new Header(timestamp, signatures));
    }

    private byte[] sign(String timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            mac.update((timestamp + ".").getBytes(StandardCharsets.US_ASCII));
            return mac.doFinal(body);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(ALGORITHM + " not available", e);
        }
    }
}
