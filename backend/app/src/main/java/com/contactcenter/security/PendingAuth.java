package com.contactcenter.security;

import java.util.Set;

/**
 * BE-347: the step a login still has to finish before the access token is good for anything else. Carried by the
 * {@code pending} claim, which is present ONLY on tokens of an unfinished login (accounts without MFA and without a
 * forced password change never get it). The claim is a separate marker on purpose: {@code mfaVerified=false} is
 * issued to every user by the pre-BE-347 {@code /refresh}, so it cannot tell "unfinished" from "no MFA".
 *
 * <p>A pending token opens exactly the endpoints in {@link #allows(String, String)} (POST only, exact path); every
 * other authenticated request is refused by {@link JwtAuthFilter} with 403 {@code application/problem+json} and
 * {@code code} = {@link #errorCode()}. 403 and not 401, so the client does not answer with a token refresh.
 */
public enum PendingAuth {

    /** TOTP not yet entered in this login session (refresh-token family). */
    MFA("MFA_REQUIRED", "mfa-required", "Wymagana weryfikacja kodu MFA",
            Set.of("/api/auth/mfa/verify", "/api/auth/logout")),

    /** An administrator forced a password change; it comes BEFORE the MFA step. */
    PASSWORD_CHANGE("PASSWORD_CHANGE_REQUIRED", "password-change-required", "Wymagana zmiana hasła",
            Set.of("/api/auth/change-password", "/api/auth/logout"));

    /** Value of the {@code pending} claim of the access token. */
    public static final String CLAIM = "pending";

    private final String errorCode;
    private final String problemType;
    private final String title;
    private final Set<String> allowedPostPaths;

    PendingAuth(String errorCode, String problemType, String title, Set<String> allowedPostPaths) {
        this.errorCode = errorCode;
        this.problemType = problemType;
        this.title = title;
        this.allowedPostPaths = allowedPostPaths;
    }

    /** Stable code of the 403 problem ({@code code} property) - contract with the frontend. */
    public String errorCode() {
        return errorCode;
    }

    String problemType() {
        return problemType;
    }

    String title() {
        return title;
    }

    /** Whether a request with this pending token may reach the endpoint (default deny, exact match). */
    public boolean allows(String httpMethod, String requestPath) {
        return "POST".equals(httpMethod) && requestPath != null && allowedPostPaths.contains(requestPath);
    }

    /**
     * Parses the claim value; {@code null}/blank = no pending step. An unknown value is refused (the token is signed
     * by us, so it can only come from a newer/older build) rather than treated as a full token.
     *
     * @throws IllegalArgumentException for an unknown value
     */
    static PendingAuth fromClaim(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return valueOf(value);
    }
}
