package com.contactcenter.security;

import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Set;

/**
 * BE-385: loading and fingerprinting of the JWT RS256 key pair, shared by {@link JwtKeyGuard} and
 * {@link JwtKeyChangeRevocation}. Resolution order and PEM parsing are the same as in {@link JwtService} and
 * {@link JwtParser} (value over location), so what is checked is what is used.
 *
 * <p>Nothing here ever puts key material (or a fragment of it) into an exception message or a log line: parse failures
 * are reported without the cause, because the message of a Base64 or key-spec exception can quote the input.
 */
final class JwtKeyMaterial {

    /**
     * SHA-256 (hex) of the X.509 encoding of the public key committed to the repository in
     * {@code backend/app/src/main/resources/keys} (git history since commit 9b55d4d7). That private key is public
     * knowledge for good: it stays on this list even if the files are regenerated.
     */
    static final Set<String> REPOSITORY_KEY_FINGERPRINTS =
            Set.of("054e427d7624a29d1b026f8bc667c608d05e45ea6dd23722fdc4330a8fe6d3eb");

    /** The key bundled in the artifact (classpath), the second source of the "repository key" decision. */
    static final String BUNDLED_PUBLIC_KEY = "classpath:keys/public.pem";

    static final int MIN_MODULUS_BITS = 2048;

    /** Longer than any sane resource path; such a value is treated as key content and never echoed. */
    static final int MAX_LOCATION_LENGTH = 512;

    private JwtKeyMaterial() {
    }

    /** Thrown for any problem with the key; the message never contains key material. */
    static final class KeyProblem extends Exception {
        KeyProblem(String message) {
            super(message);
        }
    }

    /**
     * @return PEM text from {@code value} (preferred) or from the resource at {@code location}; {@code null} when
     *         neither is configured
     */
    static String readPem(String value, String location, ResourceLoader loader) throws KeyProblem {
        return readPem(value, location, loader, "the key location");
    }

    /**
     * @param locationName name of the property / environment variable the location came from; used in messages
     *        instead of the value whenever the value could be key content (PEM pasted into a *_LOCATION variable)
     */
    static String readPem(String value, String location, ResourceLoader loader, String locationName)
            throws KeyProblem {
        if (StringUtils.hasText(value)) {
            return value;
        }
        if (!StringUtils.hasText(location)) {
            return null;
        }
        try {
            Resource resource = loader.getResource(location);
            try (InputStream is = resource.getInputStream()) {
                return new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (IOException | RuntimeException e) {
            if (looksLikeKeyContent(location)) {
                throw new KeyProblem("the value of " + locationName + " is not a readable file location (it looks like "
                        + "key content: put the PEM text in the matching *_VALUE variable and a path in *_LOCATION)");
            }
            throw new KeyProblem("the key file '" + location + "' (" + locationName + ") cannot be read");
        }
    }

    /** A location holding PEM text (or anything too long / multi-line for a path) must never be echoed. */
    static boolean looksLikeKeyContent(String location) {
        return location.contains("-----") || location.indexOf('\n') >= 0 || location.indexOf('\r') >= 0
                || location.length() > MAX_LOCATION_LENGTH;
    }

    static PublicKey parsePublic(String pem) throws KeyProblem {
        try {
            byte[] der = decode(pem, "PUBLIC KEY");
            return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new KeyProblem("the public key is not an RSA public key in PEM format (X.509 SubjectPublicKeyInfo)");
        }
    }

    static PrivateKey parsePrivate(String pem) throws KeyProblem {
        try {
            byte[] der = decode(pem, "PRIVATE KEY");
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new KeyProblem("the private key is not an RSA private key in PKCS#8 PEM format "
                    + "(-----BEGIN PRIVATE KEY-----)");
        }
    }

    /** Public key computed from the private one; the pair matches when this equals the configured public key. */
    static PublicKey derivePublic(PrivateKey privateKey) throws KeyProblem {
        if (!(privateKey instanceof RSAPrivateCrtKey crt)) {
            throw new KeyProblem("the private key has no public exponent (not an RSA CRT key)");
        }
        try {
            return KeyFactory.getInstance("RSA")
                    .generatePublic(new RSAPublicKeySpec(crt.getModulus(), crt.getPublicExponent()));
        } catch (GeneralSecurityException e) {
            throw new KeyProblem("the public key cannot be derived from the private key");
        }
    }

    static boolean samePublicKey(PublicKey a, PublicKey b) {
        return a instanceof RSAPublicKey x && b instanceof RSAPublicKey y
                && x.getModulus().equals(y.getModulus()) && x.getPublicExponent().equals(y.getPublicExponent());
    }

    static int modulusBits(PublicKey key) {
        BigInteger modulus = key instanceof RSAPublicKey rsa ? rsa.getModulus() : BigInteger.ZERO;
        return modulus.bitLength();
    }

    /** SHA-256 of the DER (X.509) encoding of the public key, hex. Not secret: derived from public data only. */
    static String fingerprint(PublicKey key) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key.getEncoded()));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private static byte[] decode(String pem, String type) {
        String base64 = pem
                .replace("-----BEGIN " + type + "-----", "")
                .replace("-----END " + type + "-----", "")
                .replaceAll("\\s+", "");
        return Base64.getDecoder().decode(base64);
    }
}
