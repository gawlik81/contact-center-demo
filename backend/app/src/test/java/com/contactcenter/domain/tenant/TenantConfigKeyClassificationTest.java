package com.contactcenter.domain.tenant;

import com.contactcenter.domain.email.EmailAccountConfig;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-465 guard: every key written to {@code tenant.config} is classified as either public or secret.
 * A new non-email key written by a service must be added to {@link #WRITTEN_KEYS} by hand.
 */
class TenantConfigKeyClassificationTest {

    /** Keys that must never leave the server. */
    private static final Set<String> SECRET_KEYS = Set.of("email_password");

    /** Keys written outside {@link EmailAccountConfig#toTenantConfig()}. */
    private static final Set<String> WRITTEN_KEYS = Set.of(
            // createTenant and the limits path of updateTenant
            "max_agents", "max_queues", "max_campaigns", "timezone",
            // updateTwilioConfig
            "twilio_phone_number", "twilio_status_callback_url",
            // PUT /api/email/config, next to the account settings
            "email_enabled", "email_default_queue_id"
    );

    @Test
    void everyWrittenKeyExceptSecretsIsPublic() {
        Set<String> written = new HashSet<>(WRITTEN_KEYS);
        written.addAll(EmailAccountConfig.builder().password("encrypted").build().toTenantConfig().keySet());

        assertThat(written).containsAll(SECRET_KEYS);
        written.removeAll(SECRET_KEYS);
        assertThat(TenantConfigSanitizer.PUBLIC_KEYS).containsAll(written);
    }

    @Test
    void secretKeysAreNotPublic() {
        assertThat(TenantConfigSanitizer.PUBLIC_KEYS).doesNotContainAnyElementsOf(SECRET_KEYS);
    }
}
