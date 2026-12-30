package com.contactcenter.api.tenant.dto;

import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.tenant.Tenant.TenantStatus;
import com.contactcenter.domain.tenant.TenantConfigSanitizer;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * DTO odpowiedzi z danymi tenanta.
 *
 * <p>Zwracany przez endpointy:
 * <ul>
 *   <li>POST   /api/tenants</li>
 *   <li>GET    /api/tenants/{id}</li>
 *   <li>PATCH  /api/tenants/{id}</li>
 * </ul>
 */
@Schema(description = "Dane tenanta")
public record TenantResponse(

        @Schema(description = "UUID tenanta", example = "3fa85f64-5717-4562-b3fc-2c963f66afa6")
        UUID id,

        @Schema(description = "Unikalna nazwa tenanta", example = "Acme Corporation")
        String name,

        @Schema(description = "Status operacyjny tenanta", example = "ACTIVE")
        TenantStatus status,

        @Schema(description = "Konfiguracja tenanta zawierająca limity zasobów (JSONB). Tylko klucze publiczne "
                              + "(TenantConfigSanitizer); sekrety, np. hasło skrzynki e-mail, nie są zwracane.")
        Map<String, Object> config,

        @Schema(description = "Limity zasobów tenanta wyodrębnione z config")
        TenantResourceLimitsDto limits,

        @Schema(description = "Uprawnienie platformy 'agenci AI' (voicebot). Tylko do odczytu dla ADMIN/SUPERVISOR tenanta " +
                              "- zmienia je wyłącznie SUPER_ADMIN przez PATCH /api/tenants/{id}.",
                example = "false")
        boolean aiAgentsEnabled,

        @Schema(description = "Wlacznik aplikacji mobilnej agenta dla tenanta (EPIC-36). Tylko do odczytu dla " +
                              "ADMIN/SUPERVISOR - zmienia go wylacznie SUPER_ADMIN przez PATCH /api/tenants/{id}.",
                example = "false")
        boolean mobileAppEnabled,

        @Schema(description = "Czas dzwonienia telefonu agenta mobilnego (s, 10-60) przed uznaniem braku odpowiedzi "
                              + "(EPIC-36, BE-357). Zmienia go SUPER_ADMIN lub ADMIN wlasnego tenanta przez PATCH /api/tenants/{id}/mobile-ring-timeout.",
                example = "30")
        int mobileRingTimeoutSeconds,

        @Schema(description = "Maksymalny czas ciszy aplikacji mobilnej agenta (minuty, 15-1440, domyslnie 480) - po nim "
                              + "agent mobilny przechodzi na OFFLINE (EPIC-36, BE-358). Zmienia go SUPER_ADMIN lub ADMIN "
                              + "wlasnego tenanta przez PATCH /api/tenants/{id}/mobile-presence-max-silence.",
                example = "480")
        int mobilePresenceMaxSilenceMinutes,

        @Schema(description = "Czas pracy po rozmowie agenta mobilnego (sekundy, 0-600, domyslnie 30) - po nim serwer "
                              + "automatycznie przywraca agenta ze stanu AFTER_CONTACT na AVAILABLE; 0 = od razu "
                              + "AVAILABLE (EPIC-36, BE-359). Zmienia go SUPER_ADMIN lub ADMIN wlasnego tenanta przez "
                              + "PATCH /api/tenants/{id}/mobile-after-contact-seconds.",
                example = "30")
        int mobileAfterContactSeconds,

        @Schema(description = "Czas utworzenia (UTC)")
        Instant createdAt,

        @Schema(description = "Czas ostatniej modyfikacji (UTC)")
        Instant updatedAt

) {

    /**
     * Fabryczna metoda tworząca DTO z encji JPA {@link Tenant}.
     *
     * @param tenant encja tenanta
     * @return DTO z danymi tenanta
     */
    public static TenantResponse from(Tenant tenant) {
        TenantResourceLimitsDto limits = new TenantResourceLimitsDto(
                tenant.getMaxAgents(),
                tenant.getMaxQueues(),
                tenant.getMaxCampaigns(),
                extractString(tenant.getConfig(), "timezone", "Europe/Warsaw")
        );

        return new TenantResponse(
                tenant.getId(),
                tenant.getName(),
                tenant.getStatus(),
                TenantConfigSanitizer.sanitize(tenant.getConfig()), // BE-465: never expose secrets
                limits,
                tenant.isAiAgentsEnabled(),
                tenant.isMobileAppEnabled(),
                tenant.getMobileRingTimeoutSeconds(),
                tenant.getMobilePresenceMaxSilenceMinutes(),
                tenant.getMobileAfterContactSeconds(),
                tenant.getCreatedAt(),
                tenant.getUpdatedAt()
        );
    }

    private static String extractString(Map<String, Object> config, String key, String defaultValue) {
        if (config == null || !config.containsKey(key)) {
            return defaultValue;
        }
        Object val = config.get(key);
        return val != null ? String.valueOf(val) : defaultValue;
    }
}
