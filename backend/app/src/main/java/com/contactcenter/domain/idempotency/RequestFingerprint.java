package com.contactcenter.domain.idempotency;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Canonical fingerprint of a request (BE-391): SHA-256 over an explicit, ordered list of the fields that DEFINE the
 * request, independent of Jackson configuration and of the shape of any DTO. Adding an optional field to a DTO therefore
 * does not change the fingerprint of requests sent before (rolling deploys), unless its owner adds the field here on
 * purpose (and bumps the version tag, see {@link #of(String)}).
 *
 * <p>Encoding: every value is length-prefixed ({@code <utf-8 byte length>:<bytes>;}), {@code null} is {@code -;}
 * (distinct from the empty string {@code 0:;}), so no two different field lists give the same byte stream.
 */
public final class RequestFingerprint {

    private final MessageDigest digest;

    private RequestFingerprint(String version) {
        try {
            this.digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        add(version);
    }

    /** @param version tag of the canonical form (e.g. {@code email-outbound/1}); bump it when the field list changes */
    public static RequestFingerprint of(String version) {
        return new RequestFingerprint(version);
    }

    public RequestFingerprint add(Object value) {
        if (value == null) {
            digest.update("-;".getBytes(StandardCharsets.US_ASCII));
        } else {
            byte[] bytes = value.toString().getBytes(StandardCharsets.UTF_8);
            digest.update((bytes.length + ":").getBytes(StandardCharsets.US_ASCII));
            digest.update(bytes);
            digest.update((byte) ';');
        }
        return this;
    }

    /** @return SHA-256 (hex, 64 characters) */
    public String hex() {
        return HexFormat.of().formatHex(digest.digest());
    }
}
