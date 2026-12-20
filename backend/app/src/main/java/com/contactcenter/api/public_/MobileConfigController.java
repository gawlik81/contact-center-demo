package com.contactcenter.api.public_;

import com.contactcenter.infrastructure.config.MobileAppProperties;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.regex.Pattern;

/**
 * Public mobile client configuration (BE-371, EPIC-36): minimum and recommended app version per platform.
 *
 * <p>Lives under {@code /api/public/}, so it needs no entry in {@code SecurityConfig} or
 * {@code PublicPathsConfig.PUBLIC_PREFIXES} (the prefix is already public on both lists and on
 * {@code CrossTenantAspect.EXPECTED_PUBLIC_PREFIXES_WITHOUT_TENANT}). The endpoint is global: no JWT, no tenant data,
 * no database access; values come from {@code mobile.app.*} configuration only.
 */
@Slf4j
@RestController
@RequestMapping("/api/public/mobile")
@Tag(name = "Public", description = "Endpointy publiczne (bez autentykacji)")
public class MobileConfigController {

    private static final Pattern VERSION = Pattern.compile("\\d{1,9}(\\.\\d{1,9}){0,3}");

    private final MobileConfigResponse response;

    public MobileConfigController(MobileAppProperties properties) {
        this.response = new MobileConfigResponse(resolve("android", properties.getAndroid()));
    }

    @GetMapping("/config")
    @Operation(summary = "Minimalna i zalecana wersja aplikacji mobilnej (publiczne)",
               description = "Zwraca per platforma (v1: android) minimalną wersję (wymuszona aktualizacja) i "
                       + "zalecaną wersję (podpowiedź). Bez JWT i bez danych tenanta.")
    public ResponseEntity<MobileConfigResponse> getConfig() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofSeconds(60)).cachePublic())
                .body(response);
    }

    private static PlatformVersions resolve(String platform, MobileAppProperties.Platform configured) {
        return new PlatformVersions(
                valid(platform, "min-version", configured.getMinVersion()),
                valid(platform, "recommended-version", configured.getRecommendedVersion()));
    }

    /**
     * A malformed value (empty, {@code 1.2.3-beta}, {@code v1.2}...) never blocks users: it degrades to
     * "no restriction" ({@code 0.0.0}) and is reported once at startup. Clients compare versions segment by segment,
     * numerically ({@code 1.2} equals {@code 1.2.0}).
     */
    private static String valid(String platform, String key, String value) {
        String trimmed = value == null ? "" : value.trim();
        if (VERSION.matcher(trimmed).matches()) {
            return trimmed;
        }
        log.warn("[MobileConfig] Invalid mobile.app.{}.{}='{}' - using {}", platform, key, value,
                MobileAppProperties.NO_RESTRICTION);
        return MobileAppProperties.NO_RESTRICTION;
    }

    /** Response of {@code GET /api/public/mobile/config}. */
    public record MobileConfigResponse(PlatformVersions android) {
    }

    /** Version thresholds of one platform. */
    public record PlatformVersions(String minVersion, String recommendedVersion) {
    }
}
