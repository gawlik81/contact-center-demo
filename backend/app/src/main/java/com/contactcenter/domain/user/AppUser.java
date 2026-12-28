package com.contactcenter.domain.user;

import com.contactcenter.infrastructure.persistence.converter.MfaSecretConverter;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Encja reprezentująca użytkownika systemu Contact Center.
 *
 * <p>Mapuje tabelę {@code app_user} (schemat z DB-001 / V003).
 * Obsługuje multi-tenancy przez pole {@code tenantId} – każdy użytkownik
 * należy do dokładnie jednego tenanta.
 *
 * <p>Pola bezpieczeństwa:
 * <ul>
 *   <li>{@code passwordHash} – bcrypt cost=12 (nigdy nie przechowujemy plain text)</li>
 *   <li>{@code mfaSecret} – TOTP secret (Base32 encoded, NULL gdy MFA nie skonfigurowane)</li>
 *   <li>{@code mfaEnabled} – true gdy użytkownik ukończył setup MFA i zweryfikował kod</li>
 * </ul>
 *
 * <p>Skills przechowywane jako JSONB string[] w tabeli – mapowane przez
 * {@link JsonType} (hypersistence-utils).
 */
@Entity
@Table(name = "app_user")
@Getter
@Setter
@AllArgsConstructor
@Builder
@ToString(exclude = {"passwordHash", "mfaSecret"})
public class AppUser {

    /**
     * No-arg constructor (JPA and {@code new}): seeds {@code version} with 0, as the former field initializer did.
     * Deliberately NOT done via a field initializer: {@code @Builder} would ignore it (Lombok warning) and
     * {@code @Builder.Default} would change builder-created instances from version=null (Spring Data
     * isNew -> persist) to version=0 (-> merge). Builder instances keep version=null, as before.
     */
    public AppUser() {
        this.version = 0L;
    }

    @Id
    @GeneratedValue
    @UuidGenerator
    @Column(name = "user_id", updatable = false, nullable = false)
    private UUID id;

    /**
     * FK do tenant. NULL wyłącznie dla roli {@link UserRole#SUPER_ADMIN} (globalny
     * administrator platformy, bez przypisania do tenanta) – wymuszone przez
     * constraint {@code chk_super_admin_tenant_invariant} (V080). Dla ADMIN/SUPERVISOR/AGENT
     * zawsze NOT NULL (tenant-scoped).
     */
    @Column(name = "tenant_id")
    private UUID tenantId;

    @Column(name = "email", nullable = false)
    private String email;

    /**
     * Bcrypt hash hasła (cost=12). Nigdy nie eksponować w DTO/logach.
     *
     * <p><strong>Uwaga dotycząca długości kolumny:</strong> BCrypt zawsze generuje hash
     * o długości 60 znaków (format {@code $2a$12$...}). Jeśli w przyszłości zostanie
     * zmieniony algorytm hashowania (np. Argon2id), kolumna {@code password_hash}
     * może wymagać migracji {@code ALTER TABLE app_user ALTER COLUMN password_hash TYPE VARCHAR(256)}.
     * Nie zmieniaj algorytmu bez jednoczesnej migracji bazy danych.
     */
    @Column(name = "password_hash", nullable = false, length = 60)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 50)
    private UserRole role;

    /**
     * Czy konto jest aktywne. Mapuje kolumnę {@code is_active} (dodaną w V018).
     * Konto nieaktywne ({@code false}) nie może się zalogować.
     */
    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "mfa_enabled", nullable = false)
    private boolean mfaEnabled;

    /**
     * TOTP secret zakodowany w Base32.
     * NULL gdy MFA nie zostało skonfigurowane przez użytkownika.
     * Długość 32 znaki (160 bitów = 20 bajtów w Base32).
     *
     * <p>BE-375: the column (V164, {@code VARCHAR(255)}) and SQL bind parameters hold only ciphertext.
     * <strong>The attribute of a loaded entity is the stored value, not the seed</strong>: decrypt it with
     * {@link MfaSecretConverter#reveal(String)} where the seed is verified. A plaintext seed assigned here is encrypted
     * on write.
     */
    @Convert(converter = MfaSecretConverter.class)
    @Column(name = "mfa_secret", length = 255)
    private String mfaSecret;

    @Column(name = "password_reset_required", nullable = false)
    private boolean passwordResetRequired;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 50)
    private UserStatus status;

    /**
     * Moment the CURRENT value of {@link #status} started (UTC, microsecond precision), column
     * {@code status_changed_at} (V144, BE-153 {@code statusSince}). NULL = unknown. Move it only through
     * {@link #changeStatus(UserStatus, Instant)} so a same-status write never shifts the timestamp.
     */
    @Column(name = "status_changed_at")
    private Instant statusChangedAt;

    /**
     * BE-357 (V174): why the system moved the agent to BREAK after an unanswered mobile call; {@code null} = none.
     * Never set directly: {@link #changeStatus(UserStatus, Instant)} clears it on every real transition, and the
     * reason is written together with the transition by {@code AppUserRepository#breakWithReasonIfCurrent}.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "status_reason", length = 32)
    private AgentStatusReason statusReason;

    @Column(name = "first_name", length = 100)
    private String firstName;

    @Column(name = "last_name", length = 100)
    private String lastName;

    /**
     * Lista umiejętności agenta (skill tags) przechowywana jako JSONB string[].
     * Używana przez routing engine (BE-019) do dopasowania agent–kolejka.
     * Przykład: ["SALES", "TECH_SUPPORT", "BILLING"]
     *
     * <p>Mapowanie przez {@link JdbcTypeCode} zamiast {@link jakarta.persistence.Convert} –
     * Hibernate 6 przez JDBC otrzymuje JSONB jako {@code PGobject}, nie jako {@code String},
     * więc {@code AttributeConverter<List, String>} rzuciłby ClassCastException.
     * {@code @JdbcTypeCode(SqlTypes.JSON)} obsługuje konwersję PGobject ↔ Java type natywnie.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "skills", columnDefinition = "jsonb", nullable = false)
    @Builder.Default
    private List<String> skills = new ArrayList<>();

    /**
     * Preferowany język interfejsu użytkownika (ISO 639-1).
     * Wartości dozwolone: "pl", "en", "de". Dodane w V050.
     */
    @Column(name = "preferred_language", nullable = false, length = 10)
    @Builder.Default
    private String preferredLanguage = "pl";

    /** Soft delete – konto usunięte logicznie, użytkownik nie może się zalogować. */
    @Column(name = "is_deleted", nullable = false)
    private boolean deleted;

    @Version
    @Column(nullable = false)
    private Long version;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (skills == null) {
            skills = new ArrayList<>();
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }

    /**
     * Sets the status and, only on a real transition (old != new), stamps {@link #statusChangedAt}.
     *
     * @param newStatus new status
     * @param now       transition time (truncated to micros to match what PostgreSQL stores)
     * @return true when the status actually changed
     */
    public boolean changeStatus(UserStatus newStatus, Instant now) {
        if (newStatus == status) {
            return false;
        }
        this.status = newStatus;
        this.statusReason = null; // BE-357: a reason belongs to ONE status period; any change by any path clears it
        this.statusChangedAt = now.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        return true;
    }

    /** Wyliczona rola Spring Security – alias dla pola role. */
    public String getRoleName() {
        return role != null ? role.name() : null;
    }

    // =========================================================================
    // Enumy zgodne ze schematem DB-001
    // =========================================================================

    /**
     * Role użytkownika, zgodne z {@code chk_app_user_role} (V019, rozszerzone w V080).
     *
     * <p>{@link #SUPER_ADMIN} – globalny administrator platformy (cross-tenant),
     * {@code tenantId == null}, tworzony wyłącznie przez bootstrap przy starcie
     * systemu (patrz {@code SuperAdminBootstrapRunner}), nie przez UI/API.
     * {@link #ADMIN} i {@link #SUPERVISOR} i {@link #AGENT} są zawsze tenant-scoped
     * ({@code tenantId != null}).
     */
    public enum UserRole {
        SUPER_ADMIN, ADMIN, SUPERVISOR, AGENT
    }

    public enum UserStatus {
        ACTIVE, INACTIVE, BREAK, AVAILABLE, BUSY, AFTER_CONTACT, OFFLINE
    }
}
