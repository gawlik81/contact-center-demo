package com.contactcenter.domain.tenant;

import java.time.Instant;

/**
 * The ONE Twilio account a tenant runs on, with a complete credential set taken from a single source (BE-351 review A1).
 *
 * <p>Never mix sources: a Push Credential, the API key that signs the Voice access token and the TwiML application
 * must all belong to the same Twilio account, otherwise Twilio rejects the token (and a push never arrives, with no
 * error visible to the app). Hence {@link #accountSid()}, the keys and {@link #twimlAppSid()} always come from
 * {@link #source()} together; there is no field-by-field fallback to the other source.
 *
 * <p>Holds secrets: {@link #toString()} is redacted, never log or serialize an instance.
 *
 * @param source                       where every field below comes from
 * @param accountSid                   Twilio Account SID (AC...)
 * @param authToken                    account auth token (may be null for a global account configured with an API key only)
 * @param apiKeySid                    API key SID (SK...) of THIS account, null when none is configured
 * @param apiKeySecret                 API key secret of that key
 * @param twimlAppSid                  TwiML application of THIS account (may be null)
 * @param pushCredentialSidFcm         stored FCM Push Credential SID (TENANT source only; the global one is looked up)
 * @param pushCredentialsProvisionedAt when the stored SID was written (TENANT source only)
 */
public record ResolvedTwilioAccount(
        Source source,
        String accountSid,
        String authToken,
        String apiKeySid,
        String apiKeySecret,
        String twimlAppSid,
        String pushCredentialSidFcm,
        Instant pushCredentialsProvisionedAt
) {

    public enum Source { TENANT, GLOBAL }

    /** True when a complete API key (SID + secret) of this account is available: required to sign Voice tokens. */
    public boolean hasApiKey() {
        return hasText(apiKeySid) && hasText(apiKeySecret);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    @Override
    public String toString() {
        return "ResolvedTwilioAccount[source=" + source + ", redacted]";
    }
}
