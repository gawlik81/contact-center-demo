package com.contactcenter.support;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;

/**
 * BE-385: a throw-away RSA 2048 key pair in PEM form for tests that start the {@code prod} profile. The repository key
 * pair is refused there (JwtKeyGuard), so such tests supply their own through {@code jwt.*-key-value}.
 */
public final class JwtTestKeys {

    private final String publicPem;
    private final String privatePem;

    private JwtTestKeys(KeyPair pair) {
        this.publicPem = pem("PUBLIC KEY", pair.getPublic().getEncoded());
        this.privatePem = pem("PRIVATE KEY", pair.getPrivate().getEncoded());
    }

    public static JwtTestKeys generate() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return new JwtTestKeys(generator.generateKeyPair());
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public String publicPem() {
        return publicPem;
    }

    public String privatePem() {
        return privatePem;
    }

    private static String pem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n" + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(der)
                + "\n-----END " + type + "-----\n";
    }
}
