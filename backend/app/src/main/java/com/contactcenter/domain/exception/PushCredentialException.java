package com.contactcenter.domain.exception;

/**
 * Push Credential (mobile app) cannot be used or provisioned (BE-351). Carries a stable {@link Code} that the REST
 * layer returns in the {@code code} field of the problem document; the message never contains a secret.
 */
public class PushCredentialException extends RuntimeException {

    /** Stable error codes (HTTP status is decided by the exception handler). */
    public enum Code {
        /** The tenant's Twilio account has no FCM Push Credential - the mobile app is unavailable for the tenant (409). */
        PUSH_NOT_CONFIGURED,
        /** The platform's FCM service-account key is not configured in the environment (409). */
        PUSH_PUBLISHER_KEY_MISSING,
        /** The platform's FCM service-account key is not a valid service-account JSON (409). */
        PUSH_PUBLISHER_KEY_INVALID,
        /** The tenant's Twilio account credentials changed while provisioning ran; nothing was stored (409). */
        PUSH_TENANT_ACCOUNT_CHANGED,
        /** Twilio refused or did not answer the credential create/update (502). */
        PUSH_PROVISIONING_FAILED,
        /** Another provisioning for the same Twilio account is running right now; nothing was done, retry shortly (409). */
        PUSH_PROVISIONING_IN_PROGRESS,
        /**
         * The tenant's Twilio account (own or global) has no API key, so no Voice access token can be signed for the
         * mobile app; there is deliberately no fallback to another account's key (404, same code as the web token).
         */
        TWILIO_APIKEY_MISSING
    }

    private final Code code;

    public PushCredentialException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public PushCredentialException(Code code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public Code getCode() {
        return code;
    }
}
