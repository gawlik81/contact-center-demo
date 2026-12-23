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
     * @throws org.springframework.security.access.AccessDeniedException when the caller is not SUPER_ADMIN
     */
    PushCredentialStatus provisionFcm(UUID tenantId);

    /** SUPER_ADMIN read of the status (CONFIGURED / MISSING / ERROR with date); never returns a secret. */
    PushCredentialStatus getFcmStatus(UUID tenantId);

    /**
     * App path (BE-352): the SID of the FCM credential to put in the Voice grant for this tenant.
     *
     * @throws PushCredentialException PUSH_NOT_CONFIGURED when the tenant's account has no credential
     */
    String requireFcmCredentialSid(UUID tenantId);
}
