package com.contactcenter.domain.social;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * BE-299: verification of the Meta {@code X-Hub-Signature-256} header.
 *
 * <p>Header format: {@code sha256=<lowercase hex of HMAC-SHA256(appSecret, rawBody)>}. The HMAC is
 * computed over the RAW request bytes (before any JSON parsing / re-serialisation), and compared
 * in constant time ({@link MessageDigest#isEqual}) on the decoded bytes.
 */
public final class MetaSignatureVerifier {

    /** Name of the HTTP header carrying the signature. */
    public static final String HEADER_NAME = "X-Hub-Signature-256";

    static final String PREFIX = "sha256=";
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private MetaSignatureVerifier() {
    }

    /**
     * @return {@code true} only when the header is well-formed and equals HMAC-SHA256(appSecret, rawBody)
     */
    public static boolean isValid(String headerValue, byte[] rawBody, String appSecret) {
        if (headerValue == null || rawBody == null || appSecret == null || appSecret.isEmpty()) {
            return false;
        }
        if (!headerValue.startsWith(PREFIX)) {
            return false;
        }
        byte[] provided;
        try {
            provided = HexFormat.of().parseHex(headerValue.substring(PREFIX.length()));
        } catch (IllegalArgumentException e) {
            return false; // not valid hex / odd length
        }
        byte[] expected = hmacSha256(rawBody, appSecret);
        return MessageDigest.isEqual(expected, provided);
    }

    private static final java.util.regex.Pattern HEADER_FORMAT =
            java.util.regex.Pattern.compile("sha256=[0-9a-fA-F]{64}");
    private static final int MAX_LOG_VALUE_LENGTH = 64;

    /**
     * Cheap structural check done BEFORE any parsing or DB access: {@code sha256=} followed by exactly
     * 64 hex characters (a SHA-256 digest).
     */
    public static boolean hasValidFormat(String headerValue) {
        return headerValue != null && HEADER_FORMAT.matcher(headerValue).matches();
    }

    /**
     * Makes a value taken from an UNVERIFIED request safe to log: control characters (incl. CR/LF, which
     * would allow forging log lines) are replaced with '?', and the value is truncated.
     */
    public static String sanitizeForLog(String value) {
        if (value == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder(Math.min(value.length(), MAX_LOG_VALUE_LENGTH) + 3);
        int limit = Math.min(value.length(), MAX_LOG_VALUE_LENGTH);
        for (int i = 0; i < limit; i++) {
            char c = value.charAt(i);
            sb.append(Character.isISOControl(c) || Character.isSurrogate(c) ? '?' : c);
        }
        if (value.length() > MAX_LOG_VALUE_LENGTH) {
            sb.append("...");
        }
        return sb.toString();
    }

    /** Computes the full header value ({@code sha256=<hex>}); used by tests and tooling. */
    public static String computeHeader(byte[] rawBody, String appSecret) {
        return PREFIX + HexFormat.of().formatHex(hmacSha256(rawBody, appSecret));
    }

    /**
     * Constant-time equality of two secrets of any length (both are hashed first so the comparison
     * runs over equal-length digests and does not leak the length of the configured secret).
     */
    static boolean secretsEqual(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] da = sha.digest(a.getBytes(StandardCharsets.UTF_8));
            byte[] db = sha.digest(b.getBytes(StandardCharsets.UTF_8));
            return MessageDigest.isEqual(da, db);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static byte[] hmacSha256(byte[] data, String secret) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }
}
