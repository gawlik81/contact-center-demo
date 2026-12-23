package com.contactcenter.domain.tenant;

import java.time.Instant;

/**
 * Push Credential status of one tenant (BE-351), safe to return over REST: it holds no secret and no SID.
 *
 * @param state                  CONFIGURED / MISSING / ERROR (a failed provisioning attempt since the last success) /
 *                               UNKNOWN (the status could not be read right now; NOT a failed provisioning)
 * @param provisionedAt          last successful create/update (null when never)
 * @param account                which Twilio account holds / would hold the credential
 * @param publisherKeyConfigured whether the platform's FCM key is present in the environment (provisioning possible)
 * @param signingKeyConfigured   whether the tenant's Twilio account has an API key, i.e. a mobile Voice token can be
 *                               signed; false = the mobile app is unavailable for the tenant (TWILIO_APIKEY_MISSING)
 * @param lastErrorCode          stable code of the last failed provisioning (only when state = ERROR)
 * @param lastErrorAt            time of that attempt
 * @param statusReadErrorCode    stable code of a transient read failure (only when state = UNKNOWN), e.g. TWILIO_20003
 * @param outcome                CREATED / UPDATED for a provisioning call, null for a plain read
 */
public record PushCredentialStatus(
        State state,
        Instant provisionedAt,
        Account account,
        boolean publisherKeyConfigured,
        boolean signingKeyConfigured,
        String lastErrorCode,
        Instant lastErrorAt,
        String statusReadErrorCode,
        String outcome
) {

    public enum State { CONFIGURED, MISSING, ERROR, UNKNOWN }

    public enum Account { TENANT, GLOBAL }

    PushCredentialStatus withOutcome(String newOutcome) {
        return new PushCredentialStatus(state, provisionedAt, account, publisherKeyConfigured, signingKeyConfigured,
                lastErrorCode, lastErrorAt, statusReadErrorCode, newOutcome);
    }
}
