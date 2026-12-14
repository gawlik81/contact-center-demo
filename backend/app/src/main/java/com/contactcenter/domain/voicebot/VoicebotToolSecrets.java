package com.contactcenter.domain.voicebot;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;

/**
 * Generation, hashing and constant-time verification of the per-tenant TOOL SECRET (BE-322, OD-11): the secret that the
 * ElevenLabs agent tool sends in the {@code X-CC-Tool-Secret} header (route of BE-325).
 *
 * <p>The plaintext exists only in the response of the rotation; the database holds its SHA-256 only. The secret is
 * 32 random bytes from {@link SecureRandom} (256 bits of entropy), so a plain SHA-256 (no salt, no stretching) is
 * adequate: there is nothing to brute-force. Verification hashes the presented value and compares DIGESTS with
 * {@link MessageDigest#isEqual} (constant time) against every accepted digest without short-circuiting, so neither the
 * position of the match nor which of the two (current / previous) matched leaks through timing.
 *
 * <p>For BE-325: call {@link #matches(VoicebotRuntimeConfig, String, Instant)} AFTER the rate limit and BEFORE any other
 * work that depends on the tenant; never log the presented value.
 */
public final class VoicebotToolSecrets {

    /** Random bytes of a generated secret (hex-encoded: 64 ASCII characters, header-safe). */
    public static final int SECRET_BYTES = 32;

    /** Longer presented values cannot be a secret we issued: rejected without hashing. */
    public static final int MAX_PRESENTED_LENGTH = 256;

    private static final SecureRandom RANDOM = new SecureRandom();

    private VoicebotToolSecrets() {
    }

    /** New secret: 32 random bytes as 64 lowercase hex characters. */
    public static String generate() {
        return generate(RANDOM);
    }

    static String generate(SecureRandom random) {
        byte[] bytes = new byte[SECRET_BYTES];
        random.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /** SHA-256 of the UTF-8 bytes of the secret (the form stored in {@code tool_secret_sha256}). */
    public static byte[] sha256(String secret) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    /**
     * True when {@code presented} is the current tool secret of the configuration or, inside its transition window
     * at {@code now}, the previous one. Null, empty or over-long input never matches.
     */
    public static boolean matches(VoicebotRuntimeConfig config, String presented, Instant now) {
        if (config == null || presented == null || presented.isEmpty() || presented.length() > MAX_PRESENTED_LENGTH) {
            return false;
        }
        return matchesAny(config.acceptedToolSecretDigests(now), sha256(presented));
    }

    /** Constant-time membership test: compares against EVERY accepted digest (no early exit). */
    public static boolean matchesAny(List<byte[]> acceptedDigests, byte[] presentedDigest) {
        boolean matched = false;
        for (byte[] accepted : acceptedDigests) {
            matched |= MessageDigest.isEqual(accepted, presentedDigest);
        }
        return matched;
    }
}
