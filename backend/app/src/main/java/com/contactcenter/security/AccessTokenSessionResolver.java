package com.contactcenter.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Reads the {@code sid} (session family) of the access token of the current request, in ONE place for the mobile
 * endpoints (device registration, Voice token).
 *
 * <p>{@link JwtAuthFilter} already verified the token (signature, expiry, issuer, revocation) and leaves its claims in
 * the request attribute {@link #VERIFIED_CLAIMS_ATTRIBUTE}; they are reused so the token is not verified twice. When
 * the attribute is missing (e.g. the filter is not in the chain) nothing is read from the header and the result is
 * {@code null}, so the claim can never be taken from a token that did not pass the whole filter.
 */
@Component
public class AccessTokenSessionResolver {

    /** Request attribute with the {@link JwtParser.JwtClaims} the filter verified for an authenticated request. */
    public static final String VERIFIED_CLAIMS_ATTRIBUTE = AccessTokenSessionResolver.class.getName() + ".claims";

    /**
     * @return claim {@code sid}, or {@code null} when the token has none or the verified claims are absent. Fails
     *         closed: there is no header fallback, because a parse here would skip the blacklist, revocation marker,
     *         tenant status and pending/MFA checks of {@link JwtAuthFilter}.
     */
    public UUID sessionIdOf(HttpServletRequest request) {
        if (request.getAttribute(VERIFIED_CLAIMS_ATTRIBUTE) instanceof JwtParser.JwtClaims verified) {
            return verified.sessionId();
        }
        return null;
    }
}
