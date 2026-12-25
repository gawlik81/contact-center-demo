package com.contactcenter.domain.exception;

import org.springframework.security.access.AccessDeniedException;

/**
 * Refusal of a mobile-app request (BE-352) that the app must tell apart from a plain "no permission". Still HTTP 403
 * (it extends {@link AccessDeniedException}); the REST layer adds the stable {@link Code} as the {@code code} field.
 * The message never carries identifiers or secrets.
 */
public class MobileAccessDeniedException extends AccessDeniedException {

    /** Stable codes for the mobile client (MOB-010). */
    public enum Code {
        /** No live own device for this installation (revoked, unknown, dead session, platform mismatch): re-register. */
        MOBILE_DEVICE_NOT_ACTIVE,
        /** The device is bound to another session family than the access token: re-register in this session. */
        MOBILE_DEVICE_SESSION_MISMATCH,
        /** The tenant's mobile app is switched off by an administrator: show "disabled", do NOT re-register. */
        MOBILE_APP_DISABLED,
        /** The caller is not an AGENT of the tenant (BE-407): the mobile app is for agents only, do NOT retry. */
        MOBILE_ROLE_NOT_ALLOWED
    }

    private final Code code;

    public MobileAccessDeniedException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code getCode() {
        return code;
    }
}
