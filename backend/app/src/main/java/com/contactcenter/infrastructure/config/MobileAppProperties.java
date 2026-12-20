package com.contactcenter.infrastructure.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Minimum and recommended version of the mobile agent app per platform (BE-371, EPIC-36). Prefix {@code mobile.app}. v1: tylko {@code android}; {@code ios} dochodzi razem z klientem iOS.
 *
 * <p>Versions are dotted numbers ({@code 1}, {@code 1.4}, {@code 1.4.2}, {@code 1.4.2.7}). The defaults
 * ({@code 0.0.0}) mean "every version is allowed and nothing is recommended": a missing or malformed value must never
 * lock users out, so {@code MobileConfigController} falls back to the default for an invalid value.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "mobile.app")
public class MobileAppProperties {

    /** Version meaning "no restriction". */
    public static final String NO_RESTRICTION = "0.0.0";

    private final Platform android = new Platform();

    /** Version thresholds of one platform. */
    @Getter
    @Setter
    public static class Platform {

        /** Versions below this must be updated before use (forced update). */
        private String minVersion = NO_RESTRICTION;

        /** Versions below this get a non-blocking update prompt. */
        private String recommendedVersion = NO_RESTRICTION;
    }
}
