package com.contactcenter.infrastructure.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Publisher side of the mobile push channel (EPIC-36, BE-351). Prefix {@code mobile.push.fcm}.
 *
 * <p>{@code serviceAccountKey} is the whole Firebase service-account JSON of the platform's project (one app for all
 * tenants); it is a SECRET and comes from the environment / secret store only ({@code MOBILE_PUSH_FCM_SERVICE_ACCOUNT_KEY}).
 * There is deliberately no default value and no {@code toString()} (the class is not annotated with {@code @Data} or
 * {@code @ToString}), and the property name ends in {@code key} so the actuator sanitizer masks it too. It is read
 * only by the provisioning service, which sends it to Twilio and never stores, logs or returns it.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "mobile.push.fcm")
public class MobilePushProperties {

    /** Whole service-account JSON (SECRET; env only). Empty/null = provisioning refuses with PUSH_PUBLISHER_KEY_MISSING. */
    private String serviceAccountKey;

    /**
     * Friendly name of the credential the platform manages in every Twilio account. Also the key under which an
     * existing credential is found again (no duplicate when the stored SID is missing).
     */
    private String credentialFriendlyName = "contact-center-agent-fcm";

    /** How long the SID discovered in the global fallback account is cached (seconds). */
    private int globalSidCacheSeconds = 600;

    /**
     * How long "the global account has no FCM credential" is remembered (seconds), so a misconfigured / not yet
     * provisioned global account does not make every status read and mobile token list the Twilio credentials again.
     * Short on purpose: a successful PUT replaces it at once, and another instance sees the new credential after it.
     */
    private int globalSidNegativeCacheSeconds = 45;

    /** TTL of the per-account provisioning lock in Redis (seconds); a safety net for a crashed instance. */
    private int lockSeconds = 90;
}
