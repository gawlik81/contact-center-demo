package com.contactcenter.domain.tenant;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Encja reprezentująca tenanta (klienta SaaS) systemu Contact Center.
 *
 * <p>Mapuje tabelę {@code tenant} (schemat z DB-002/V002__create_tenant.sql).
 * Tabela nie posiada RLS w stylu per-tenant – sama IS tenantami.
 * Operacje ADMIN działają cross-tenant bez filtrowania po tenant_id.
 *
 * <p>Pole {@code config} jest przechowywane jako JSONB w PostgreSQL i mapowane
 * przez {@link JsonMapConverter}. Zawiera limity zasobów:
 * {@code max_agents}, {@code max_queues}, {@code max_campaigns}.
 *
 * <p><strong>BE-465:</strong> {@link DynamicUpdate} makes an UPDATE write only the changed columns, so concurrent
 * changes of different settings do not revert each other. It does not protect a read-merge-write of one column:
 * every path that merges into {@link #config} must first call {@code TenantRowLock#refreshForUpdate}.
 */
@Entity
@DynamicUpdate
@Table(name = "tenant")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@ToString
public class Tenant {

    @Id
    @GeneratedValue
    @UuidGenerator
    @Column(name = "tenant_id", updatable = false, nullable = false)
    private UUID id;

    @Column(name = "name", nullable = false, length = 255)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 50)
    @Builder.Default
    private TenantStatus status = TenantStatus.ACTIVE;

    /**
     * Konfiguracja per-tenant jako JSONB.
     * Wymagane klucze: max_agents, max_queues, max_campaigns.
     * Opcjonalne: timezone.
     *
     * <p><strong>BE-116:</strong> {@code recording_retention_days} NIE jest już częścią tej
     * konfiguracji — jedynym źródłem prawdy dla retencji nagrań jest
     * {@code tenant_retention_policy} (kategoria {@code RECORDINGS}).
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "config", nullable = false, columnDefinition = "jsonb")
    @Builder.Default
    @ToString.Exclude // BE-465: holds encrypted secrets (email_password)
    private Map<String, Object> config = defaultConfig();

    /**
     * Platform permission "AI agents" (voicebot), granted ONLY by SUPER_ADMIN through {@code PATCH /api/tenants/{id}}
     * (BE-320, OD-2). Deliberately a column and not a key of {@link #config}: {@code PATCH /api/tenants/{id}/config}
     * is open to the tenant's ADMIN/SUPERVISOR, who could otherwise grant it to themselves. Default {@code false}.
     * The tenant administrator's own switch is {@code tenant_voicebot_config.enabled}.
     */
    @Column(name = "ai_agents_enabled", nullable = false)
    @Builder.Default
    private boolean aiAgentsEnabled = false;

    /**
     * Per-tenant switch of the mobile agent app (EPIC-36, DB-125/V171, BE-351). Set ONLY by SUPER_ADMIN through
     * {@code PATCH /api/tenants/{id}}; a column and not a key of {@link #config} for the same reason as
     * {@link #aiAgentsEnabled} (config is editable by the tenant's ADMIN). Default {@code false}.
     */
    @Column(name = "mobile_app_enabled", nullable = false)
    @Builder.Default
    private boolean mobileAppEnabled = false;

    /**
     * How long the phone of a MOBILE agent rings before the attempt counts as "no answer" and the contact is offered
     * to another agent (EPIC-36, BE-357, V174). Seconds, 10-60 (DB CHECK), default 30. Used as the provider
     * {@code timeout} of the ring-first leg. Changed by SUPER_ADMIN or by the ADMIN of the own tenant
     * through {@code PATCH /api/tenants/{id}/mobile-ring-timeout} ({@link #mobileAppEnabled} stays SUPER_ADMIN only).
     */
    @Column(name = "mobile_ring_timeout_seconds", nullable = false)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.SMALLINT)
    @Builder.Default
    private int mobileRingTimeoutSeconds = DEFAULT_MOBILE_RING_TIMEOUT_SECONDS;

    /**
     * How long (minutes) an agent on the mobile channel may stay silent (no {@code last_seen_at} refresh from the app)
     * before the presence sweeper switches them to OFFLINE (EPIC-36, BE-358, V175; owner decision 2026-12-28, Q-13).
     * 15-1440 (DB CHECK), default 480 (8 h). Changed by SUPER_ADMIN or by the ADMIN of the own tenant through
     * {@code PATCH /api/tenants/{id}/mobile-presence-max-silence}.
     */
    @Column(name = "mobile_presence_max_silence_minutes", nullable = false)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.SMALLINT)
    @Builder.Default
    private int mobilePresenceMaxSilenceMinutes = DEFAULT_MOBILE_PRESENCE_MAX_SILENCE_MINUTES;

    /**
     * After-call work time (seconds) of an agent on the mobile channel: after a phone call ends the server keeps the
     * agent in AFTER_CONTACT this long, then returns them to AVAILABLE automatically (EPIC-36, BE-359, V176;
     * owner decision 2026-12-28). 0-600 (DB CHECK), default 30; 0 = straight to AVAILABLE. Changed by SUPER_ADMIN or by
     * the ADMIN of the own tenant through {@code PATCH /api/tenants/{id}/mobile-after-contact-seconds}.
     */
    @Column(name = "mobile_after_contact_seconds", nullable = false)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.SMALLINT)
    @Builder.Default
    private int mobileAfterContactSeconds = DEFAULT_MOBILE_AFTER_CONTACT_SECONDS;

    public static final int DEFAULT_MOBILE_AFTER_CONTACT_SECONDS = 30;
    public static final int MIN_MOBILE_AFTER_CONTACT_SECONDS = 0;
    public static final int MAX_MOBILE_AFTER_CONTACT_SECONDS = 600;

    public static final int DEFAULT_MOBILE_PRESENCE_MAX_SILENCE_MINUTES = 480;
    public static final int MIN_MOBILE_PRESENCE_MAX_SILENCE_MINUTES = 15;
    public static final int MAX_MOBILE_PRESENCE_MAX_SILENCE_MINUTES = 1440;

    public static final int DEFAULT_MOBILE_RING_TIMEOUT_SECONDS = 30;
    public static final int MIN_MOBILE_RING_TIMEOUT_SECONDS = 10;
    public static final int MAX_MOBILE_RING_TIMEOUT_SECONDS = 60;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (config == null) {
            config = defaultConfig();
        }
    }

    // =========================================================================
    // Metody pomocnicze dostępu do limitów z konfiguracji JSONB
    // =========================================================================

    /**
     * Zwraca limit agentów z konfiguracji JSONB.
     * Domyślnie 100 jeśli klucz nie istnieje.
     */
    public int getMaxAgents() {
        return getConfigInt("max_agents", 100);
    }

    /**
     * Zwraca limit kolejek z konfiguracji JSONB.
     * Domyślnie 50 jeśli klucz nie istnieje.
     */
    public int getMaxQueues() {
        return getConfigInt("max_queues", 50);
    }

    /**
     * Zwraca limit kampanii z konfiguracji JSONB.
     * Domyślnie 20 jeśli klucz nie istnieje.
     */
    public int getMaxCampaigns() {
        return getConfigInt("max_campaigns", 20);
    }

    /**
     * Zwraca per-tenant numer telefonu Twilio z konfiguracji JSONB.
     * Klucz: {@code twilio_phone_number}.
     *
     * @return numer w formacie E.164 lub {@code null} gdy nie skonfigurowano
     */
    public String getTwilioPhoneNumber() {
        return getConfigString("twilio_phone_number");
    }

    /**
     * Zwraca per-tenant URL webhooka Twilio z konfiguracji JSONB.
     * Klucz: {@code twilio_status_callback_url}.
     *
     * @return URL callbacku lub {@code null} gdy nie skonfigurowano
     */
    public String getTwilioStatusCallbackUrl() {
        return getConfigString("twilio_status_callback_url");
    }

    /**
     * Zwraca strefę czasową tenanta z konfiguracji JSONB.
     * Klucz: {@code timezone}. Domyślnie {@code Europe/Warsaw}.
     *
     * @return identyfikator strefy czasowej zgodny z java.time.ZoneId (np. "Europe/Warsaw")
     */
    public String getTimezone() {
        String tz = getConfigString("timezone");
        return tz != null ? tz : "Europe/Warsaw";
    }

    private String getConfigString(String key) {
        if (config == null || !config.containsKey(key)) {
            return null;
        }
        Object val = config.get(key);
        if (val == null) {
            return null;
        }
        String str = String.valueOf(val);
        return str.isBlank() ? null : str;
    }

    private int getConfigInt(String key, int defaultValue) {
        if (config == null || !config.containsKey(key)) {
            return defaultValue;
        }
        Object val = config.get(key);
        if (val instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(val));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private static Map<String, Object> defaultConfig() {
        Map<String, Object> defaults = new HashMap<>();
        defaults.put("max_agents", 100);
        defaults.put("max_queues", 50);
        defaults.put("max_campaigns", 20);
        defaults.put("timezone", "Europe/Warsaw");
        return defaults;
    }

    // =========================================================================
    // Enum statusu tenanta (zgodny z typem tenant_status w PostgreSQL DB)
    // =========================================================================

    public enum TenantStatus {
        ACTIVE, INACTIVE, SUSPENDED;

        /**
         * {@code true} when the users of a tenant in this status may not use the platform at all (BE-256: SUSPENDED
         * is a full lockout, exactly like INACTIVE).
         */
        public boolean blocksAccess() {
            return this == INACTIVE || this == SUSPENDED;
        }
    }
}
