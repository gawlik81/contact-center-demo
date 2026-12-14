package com.contactcenter.domain.voicebot.elevenlabs;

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
 * Verification of the {@code ElevenLabs-Signature} header (BE-307, per-tenant secret since BE-326), as done by
 * {@code construct_event} of the official SDKs ({@code elevenlabs-python/src/elevenlabs/webhooks_custom.py},
 * {@code elevenlabs-js/src/wrapper/webhooks.ts}): the header is {@code t=<unix seconds>,v0=<hex>}, where the hex is
 * HMAC-SHA256 of {@code <t>.<raw body>} keyed with the UTF-8 bytes of the whole webhook secret. The SDKs reject
 * timestamps older than 30 minutes; a limit for timestamps from the future is added here.
 *
 * <p>Stateless: the secret is passed per call, so one instance of the application can verify the webhooks of any
 * number of tenants. The secret is never logged and never part of an exception message.
 */
public final class ElevenLabsSignatureVerifier {

    public static final Duration MAX_AGE = Duration.ofMinutes(30);
    /** Not in the SDKs: only for clock differences. */
    public static final Duration MAX_CLOCK_SKEW = Duration.ofMinutes(5);

    private static final String ALGORITHM = "HmacSHA256";
    private static final Pattern TIMESTAMP = Pattern.compile("\\d{1,12}");

    private ElevenLabsSignatureVerifier() {
    }

    /**
     * The part of the check that needs no secret and no body: the header has the timestamp and at least one
     * signature, and the timestamp is inside the window. Says nothing about authenticity.
     */
    public static boolean hasAcceptableHeader(String header, Instant now) {
        return parse(header, now).isPresent();
    }

    /**
     * @param secret the webhook secret of the tenant (non-blank; stripped like in the legacy form)
     * @param body   the request body exactly as received
     * @return true only for a fresh header carrying a valid signature of this body made with this secret
     */
    public static boolean isValid(String secret, String header, byte[] body, Instant now) {
        Header parsed = parse(header, now).orElse(null);
        if (secret == null || secret.isBlank() || parsed == null) {
            return false;
        }
        byte[] expected = HexFormat.of().formatHex(sign(secret.strip(), parsed.timestamp(), body))
                .getBytes(StandardCharsets.US_ASCII);
        boolean matches = false;
        for (String signature : parsed.signatures()) {
            // Constant time for a given length; the length of a digest is public.
            matches |= MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.UTF_8));
        }
        return matches;
    }

    /**
     * Does the same work as {@link #isValid} against a throw-away key and discards the outcome: used for tenants that
     * have no usable secret, so that the cost of the request does not tell them apart from a wrong signature. The
     * caller rejects the request itself.
     */
    public static void dummyWork(String header, byte[] body, Instant now) {
        Header parsed = parse(header, now).orElse(null);
        byte[] expected = HexFormat.of().formatHex(sign(DUMMY_SECRET, parsed == null ? "0" : parsed.timestamp(), body))
                .getBytes(StandardCharsets.US_ASCII);
        if (parsed != null) {
            for (String signature : parsed.signatures()) {
                MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.UTF_8));
            }
        }
    }

    private static final String DUMMY_SECRET = "dummy-secret-never-issued-to-any-tenant";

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

    private static byte[] sign(String secret, String timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), ALGORITHM));
            mac.update((timestamp + ".").getBytes(StandardCharsets.US_ASCII));
            return mac.doFinal(body);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(ALGORITHM + " not available", e);
        }
    }
}
