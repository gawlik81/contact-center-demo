package com.contactcenter.security;

/** Client-facing authentication error texts shared by the filter chain (BE-257) and /api/auth/refresh (BE-271). */
public final class AuthErrorMessages {

    /**
     * The only {@code detail} of every 401 (BE-257, BE-271): no parser messages and no distinction of the cause
     * (missing / bad / revoked token, unknown refresh token or user). The cause is visible only in metrics and logs.
     */
    public static final String UNIFORM_DETAIL = "Brak uwierzytelnienia lub token nieważny. Zaloguj się ponownie.";

    private AuthErrorMessages() {
    }
}
