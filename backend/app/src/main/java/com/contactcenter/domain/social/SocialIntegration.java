package com.contactcenter.domain.social;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * Encja JPA mapująca tabelę {@code social_integration} (schemat z V010__create_email_social.sql).
 *
 * <p>Tabela przechowuje konfigurację połączeń z platformami social media per tenant.
 * Token dostępu jest przechowywany wyłącznie w formie zaszyfrowanej (AES-256-GCM)
 * w polu {@code access_token_encrypted} (BYTEA) – nigdy w plaintext.
 *
 * <p>Kolumna {@code platform} mapuje typ ENUM {@code social_platform}.
 * Ponieważ typy ENUM w tym projekcie są zachowane dla tabeli social_integration
 * (konwersja do VARCHAR dotyczyła tylko contact/campaign), używamy
 * {@code columnDefinition = "social_platform"}.
 */
@Entity
@Table(name = "social_integration")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SocialIntegration {

    @Id
    @GeneratedValue
    @UuidGenerator
    @Column(name = "integration_id", updatable = false, nullable = false)
    private UUID integrationId;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    // NAMED_ENUM: bind as the native PostgreSQL ENUM social_platform (a plain @Enumerated(STRING) binds
    // VARCHAR and fails with "operator does not exist: social_platform = character varying").
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(name = "platform", nullable = false, columnDefinition = "social_platform")
    private SocialPlatform platform;

    @Column(name = "page_id", nullable = false, length = 255)
    private String pageId;

    @Column(name = "display_name", length = 255)
    private String displayName;

    /**
     * Token dostępu zaszyfrowany AES-256-GCM.
     * Format: [IV (12B)][ciphertext+GCM-tag]. Nigdy nie przechowuj w plaintext.
     */
    @Column(name = "access_token_encrypted", columnDefinition = "BYTEA")
    private byte[] accessTokenEncrypted;

    /**
     * BE-299: Meta App Secret (AES-256-GCM, ten sam schemat co {@code access_token_encrypted}).
     * Klucz HMAC SHA-256 dla {@code X-Hub-Signature-256}. NULL = brak (webhook odrzucany, chyba że
     * ustawiony platformowy fallback). Nigdy plaintext, nigdy w logach.
     */
    @Column(name = "app_secret_encrypted", columnDefinition = "BYTEA")
    private byte[] appSecretEncrypted;

    /**
     * BE-299: token weryfikacyjny subskrypcji webhooka ({@code hub.verify_token}), AES-256-GCM.
     * NULL = brak. Nigdy plaintext, nigdy w logach.
     */
    @Column(name = "verify_token_encrypted", columnDefinition = "BYTEA")
    private byte[] verifyTokenEncrypted;

    @Column(name = "token_expires_at")
    private Instant tokenExpiresAt;

    @Column(name = "webhook_url", columnDefinition = "TEXT")
    private String webhookUrl;

    /**
     * Status webhooka: ACTIVE, INACTIVE, ERROR, EXPIRED_TOKEN.
     * Zgodny z constraint CHECK w tabeli.
     */
    @Column(name = "webhook_status", length = 20, nullable = false)
    @Builder.Default
    private String webhookStatus = "ACTIVE";

    // JSON jdbc type: a plain String would be bound as VARCHAR and rejected by the JSONB column
    // (same latent INSERT bug as the platform enum; same mapping as SocialMessage.attachments).
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "platform_config", columnDefinition = "JSONB")
    @Builder.Default
    private String platformConfig = "{}";

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (platformConfig == null) {
            platformConfig = "{}";
        }
        if (webhookStatus == null) {
            webhookStatus = "ACTIVE";
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }
}
