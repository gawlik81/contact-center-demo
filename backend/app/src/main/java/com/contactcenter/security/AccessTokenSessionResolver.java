package com.contactcenter.security;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.UUID;

/**
 * Reads the {@code sid} (session family) of the access token of the current request, in ONE place for the mobile
 * endpoints (device registration, Voice token).
 *
 * <p>{@link JwtAuthFilter} already verified the token (signature, expiry, issuer, revocation) and leaves its claims in
 * the request attribute {@link #VERIFIED_CLAIMS_ATTRIBUTE}; they are reused so the token is not verified twice. When
 * the attribute is missing (e.g. the filter is not in the chain) the header is parsed and verified here, so the claim
 * can never be taken from an unverified token.
 */
@Component
@RequiredArgsConstructor
public class AccessTokenSessionResolver {

    /** Request attribute with the {@link JwtParser.JwtClaims} the filter verified for an authenticated request. */
    public static final String VERIFIED_CLAIMS_ATTRIBUTE = AccessTokenSessionResolver.class.getName() + ".claims";

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtParser jwtParser;

    /** @return claim {@code sid}, or {@code null} when the token has none or the request carries no valid token */
    public UUID sessionIdOf(HttpServletRequest request) {
        if (request.getAttribute(VERIFIED_CLAIMS_ATTRIBUTE) instanceof JwtParser.JwtClaims verified) {
            return verified.sessionId();
        }
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (!StringUtils.hasText(header) || !header.startsWith(BEARER_PREFIX)) {
            return null;
        }
        String token = header.substring(BEARER_PREFIX.length()).trim();
        if (token.isEmpty()) {
            return null;
        }
        JwtParser.JwtClaims claims = jwtParser.parseQuiet(token);
        return claims == null ? null : claims.sessionId();
    }
}
