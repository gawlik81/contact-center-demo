package com.contactcenter.domain.user;

/**
 * {@code PATCH /api/users/{id}} was sent with {@code mfaEnabled} (BE-373). MFA is not changed through PATCH: reset is
 * {@code POST /api/auth/mfa/reset/{userId}}, enabling is {@code /api/auth/mfa/setup} + {@code /verify}. Mapped to HTTP
 * 400 with an {@code errors} map by {@link com.contactcenter.api.GlobalExceptionHandler}.
 */
public class MfaFieldNotSupportedException extends RuntimeException {

    public static final String FIELD = "mfaEnabled";

    public MfaFieldNotSupportedException() {
        super("Pole mfaEnabled nie jest obsługiwane - użyj POST /api/auth/mfa/reset/{userId}");
    }
}
