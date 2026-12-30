package com.contactcenter.domain.tenant;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The single place deciding which keys of {@link Tenant#getConfig()} may leave the server (BE-465): API responses and
 * the audit log.
 *
 * <p>An <strong>allowlist</strong>, not a denylist: a key added later (possibly a secret, like {@code email_password})
 * stays hidden until somebody lists it here on purpose. Add a key only when it is safe for ADMIN, SUPERVISOR and
 * SUPER_ADMIN to read it. This only filters what is shown; the stored config is never changed, and the config PATCH
 * endpoints merge single named keys, so a client that sends the filtered config back cannot wipe a hidden value.
 */
public final class TenantConfigSanitizer {

    static final Set<String> PUBLIC_KEYS = Set.of(
            "max_agents", "max_queues", "max_campaigns", "timezone", "recording_retention_days",
            "twilio_phone_number", "twilio_status_callback_url",
            "social_default_queue_id",
            "email_enabled", "email_default_queue_id", "email_username", "email_poll_interval_seconds",
            "email_imap_host", "email_imap_port", "email_imap_ssl",
            "email_smtp_host", "email_smtp_port", "email_smtp_ssl"
    );

    private TenantConfigSanitizer() {
    }

    public static boolean isPublicKey(String key) {
        return PUBLIC_KEYS.contains(key);
    }

    /** A filtered copy of the config; {@code null} stays {@code null}. */
    public static Map<String, Object> sanitize(Map<String, Object> config) {
        if (config == null) {
            return null;
        }
        Map<String, Object> visible = new LinkedHashMap<>();
        config.forEach((key, value) -> {
            if (isPublicKey(key)) {
                visible.put(key, value);
            }
        });
        return visible;
    }
}
