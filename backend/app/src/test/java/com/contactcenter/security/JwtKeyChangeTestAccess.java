package com.contactcenter.security;

import javax.sql.DataSource;

/** BE-385 test bridge: lets tests of other packages run the package-private key-change revocation. */
public final class JwtKeyChangeTestAccess {

    private JwtKeyChangeTestAccess() {
    }

    /** @return number of refresh tokens revoked for the given fingerprint of the configured public key */
    public static int revokeIfKeyChanged(DataSource dataSource, String fingerprint) {
        return new JwtKeyChangeRevocation(dataSource, new JwtProperties("", "", "", "", "contact-center", 900, 604800))
                .revokeIfKeyChanged(fingerprint);
    }
}
