package com.contactcenter.security;

import com.contactcenter.domain.user.AppUser;
import com.contactcenter.domain.user.AppUser.UserRole;
import com.contactcenter.domain.user.AppUser.UserStatus;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.UUID;

/**
 * Test bridge (BE-352): a real {@link JwtParser} plus real RS256 access tokens signed by the production
 * {@link JwtService}, for tests of other packages (the init methods are package-private). In-memory keys only.
 */
public final class JwtTestTokens {

    private static final String ISSUER = "contact-center-test";

    private final JwtService jwtService;
    private final JwtParser jwtParser;

    public JwtTestTokens() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair keys = generator.generateKeyPair();
            JwtProperties props = new JwtProperties(null, null, null, null, ISSUER, 900L, 604_800L);
            jwtService = new JwtService(props);
            jwtService.initWithPrivateKey(keys.getPrivate());
            jwtParser = new JwtParser(props);
            jwtParser.initWithPublicKey(keys.getPublic(), ISSUER);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public JwtParser parser() {
        return jwtParser;
    }

    /** Access token of an AGENT; {@code sessionId == null} gives a token without the {@code sid} claim. */
    public String accessToken(UUID tenantId, UUID userId, UUID sessionId) {
        AppUser user = AppUser.builder().id(userId).tenantId(tenantId).email("agent@test.com")
                .passwordHash("$2a$12$hash").role(UserRole.AGENT).active(true).mfaEnabled(false)
                .status(UserStatus.ACTIVE).build();
        return jwtService.issueAccessToken(user, "tenant", false, sessionId);
    }

    /** A token signed with another key: syntactically valid, but must not verify. */
    public String foreignToken(UUID tenantId, UUID userId, UUID sessionId) {
        return new JwtTestTokens().accessToken(tenantId, userId, sessionId);
    }

    /**
     * Request post-processor that does what {@link JwtAuthFilter} does for a valid token in MVC tests running with
     * {@code addFilters=false}: puts the verified claims in the request attribute. Tokens that do not verify add
     * nothing (as in production, where the filter would not authenticate the request).
     */
    public org.springframework.test.web.servlet.request.RequestPostProcessor verifiedBy(String token) {
        return request -> {
            JwtParser.JwtClaims claims = jwtParser.parseQuiet(token);
            if (claims != null) {
                request.setAttribute(AccessTokenSessionResolver.VERIFIED_CLAIMS_ATTRIBUTE, claims);
            }
            return request;
        };
    }
}
