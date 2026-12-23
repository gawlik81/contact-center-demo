package com.contactcenter.domain.tenant;

import com.contactcenter.domain.exception.PushCredentialException;

import java.util.UUID;

/**
 * Provisioning and lookup of the FCM Push Credential the platform keeps in the Twilio account of a tenant (BE-351,
 * ADR-21). The publisher's service-account JSON comes from {@code mobile.push.fcm.service-account-key} (environment)
 * and is only ever sent to Twilio.
 */
public interface PushCredentialService {

    /**
     * SUPER_ADMIN operation: creates or updates the FCM credential in the tenant's Twilio account (the tenant's own
     * complete configuration) or, when the tenant has none, in the global fallback account. Idempotent: a repeated call
     * updates the same credential (found by SID, else by friendly name) and never creates a duplicate; the credential
     * is never deleted. For a tenant account the SID and the date are stored in {@code tenant_twilio_config}.
     *
     * @throws PushCredentialException PUSH_PUBLISHER_KEY_MISSING / _INVALID, PUSH_TENANT_ACCOUNT_CHANGED,
     *                                 PUSH_NOT_CONFIGURED (no Twilio account at all), PUSH_PROVISIONING_FAILED
     *                                 PUSH_PROVISIONING_IN_PROGRESS (another call for the same account is running)
     * @throws org.springframework.security.access.AccessDeniedException when the caller is not SUPER_ADMIN
     */
    PushCredentialStatus provisionFcm(UUID tenantId);

    /** SUPER_ADMIN read of the status (CONFIGURED / MISSING / ERROR / UNKNOWN with date); never returns a secret. */
    PushCredentialStatus getFcmStatus(UUID tenantId);

    /**
     * App path (BE-352): the FCM credential to put in the Voice grant for this tenant TOGETHER with the Twilio account
     * it lives in. The access token MUST be signed with {@link FcmCredentialRef#account()} (its API key, its Account
     * SID, its TwiML app): a credential is valid only for tokens of its own account, and the pair is returned as one
     * object so that the two cannot be mixed. There is no fallback to another account's API key.
     *
     * @throws PushCredentialException TWILIO_APIKEY_MISSING (404) when the tenant's account has no API key;
     *                                 PUSH_NOT_CONFIGURED (409) when it has no credential
     */
    FcmCredentialRef requireFcmCredential(UUID tenantId);

    /**
     * @param credentialSid FCM Push Credential SID (CR...)
     * @param account       the account that holds it and must sign the token; always has an API key
     */
    record FcmCredentialRef(String credentialSid, ResolvedTwilioAccount account) {
    }
}
