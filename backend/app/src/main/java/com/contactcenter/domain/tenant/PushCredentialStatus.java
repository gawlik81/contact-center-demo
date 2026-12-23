package com.contactcenter.domain.tenant;

import java.time.Instant;

/**
 * Push Credential status of one tenant (BE-351), safe to return over REST: it holds no secret and no SID.
 *
 * @param state                 CONFIGURED / MISSING / ERROR (a failed provisioning attempt since the last success)
 * @param provisionedAt         last successful create/update (null when never)
 * @param account               which Twilio account holds / would hold the credential
 * @param publisherKeyConfigured whether the platform's FCM key is present in the environment (provisioning possible)
 * @param lastErrorCode         stable code of the last failed attempt (only when state = ERROR)
 * @param lastErrorAt           time of that attempt
 * @param outcome               CREATED / UPDATED for a provisioning call, null for a plain read
 */
public record PushCredentialStatus(
        State state,
        Instant provisionedAt,
        Account account,
        boolean publisherKeyConfigured,
        String lastErrorCode,
        Instant lastErrorAt,
        String outcome
) {

    public enum State { CONFIGURED, MISSING, ERROR }

    public enum Account { TENANT, GLOBAL }

    PushCredentialStatus withOutcome(String newOutcome) {
        return new PushCredentialStatus(state, provisionedAt, account, publisherKeyConfigured, lastErrorCode,
                lastErrorAt, newOutcome);
    }
}
