package com.contactcenter.domain.tenant;

import java.util.Optional;
import java.util.UUID;

/**
 * Single answer to "which Twilio account does this tenant use" (BE-351 review A1), shared by the Push Credential
 * service, the Voice access token endpoint and (BE-352) the mobile token.
 *
 * <p>Rule: a tenant with its own complete configuration (API key trio, or Account SID + auth token) uses ONLY that
 * configuration ({@link ResolvedTwilioAccount.Source#TENANT}); otherwise ONLY the global account
 * ({@link ResolvedTwilioAccount.Source#GLOBAL}). Fields are never taken from the other source. The result may lack an
 * API key ({@link ResolvedTwilioAccount#hasApiKey()}); callers that sign tokens must then answer
 * {@code TWILIO_APIKEY_MISSING} and must NOT fall back to the global key.
 */
public interface TwilioAccountResolver {

    /** Empty when the tenant has no own configuration and no global account is configured at all. */
    Optional<ResolvedTwilioAccount> resolve(UUID tenantId);
}
