package com.contactcenter.domain.customer;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Encja reprezentująca profil klienta końcowego.
 *
 * <p>Mapuje tabelę {@code customer} (schemat z V006__create_customer.sql).
 * Dane PII (first_name, last_name, phone, email) podlegają RODO.
 *
 * <p>Pola {@code phone} i {@code email} przechowywane jako JSONB string[]
 * i mapowane przez {@link JdbcTypeCode} (SqlTypes.JSON) – Hibernate 6 obsługuje
 * PGobject ↔ List<String> natywnie bez potrzeby AttributeConverter.
 *
 * <p>Pola {@code customFields} i {@code gdprConsent} przechowywane jako JSONB object
 * i mapowane na {@code Map<String, Object>}.
 */
@Entity
@Table(name = "customer")
@Getter
@Setter
@AllArgsConstructor
@Builder
public class Customer {

    /**
     * No-arg constructor (JPA and {@code new}): seeds {@code version} with 0, as the former field initializer did.
     * Deliberately NOT done via a field initializer: {@code @Builder} would ignore it (Lombok warning) and
     * {@code @Builder.Default} would change builder-created instances from version=null (Spring Data
     * isNew -> persist) to version=0 (-> merge). Builder instances keep version=null, as before.
     */
    public Customer() {
        this.version = 0L;
    }

    @Id
    @GeneratedValue
    @UuidGenerator
    @Column(name = "customer_id", updatable = false, nullable = false)
    private UUID customerId;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "first_name", length = 100)
    private String firstName;

    @Column(name = "last_name", length = 100)
    private String lastName;

    /**
     * Zewnętrzny identyfikator klienta z systemu zewnętrznego (np. CRM).
     * Opcjonalny; unikalny w obrębie tenanta dla aktywnych, nie-zanonimizowanych rekordów
     * (patrz V079__add_external_id_to_customer.sql).
     */
    @Column(name = "external_id", length = 255)
    private String externalId;

    /**
     * Tablica numerów telefonu klienta (JSONB).
     * Format międzynarodowy: ["+48501234567", "+48601234567"].
     *
     * <p>Mapowanie przez @JdbcTypeCode(SqlTypes.JSON) – Hibernate 6 przez JDBC
     * otrzymuje JSONB jako PGobject, nie String. @Convert(AttributeConverter)
     * rzuciłby ClassCastException na PostgreSQL z Hibernate 6.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "phone", columnDefinition = "jsonb", nullable = false)
    @Builder.Default
    private List<String> phone = new ArrayList<>();

    /**
     * Tablica adresów email klienta (JSONB).
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "email", columnDefinition = "jsonb", nullable = false)
    @Builder.Default
    private List<String> email = new ArrayList<>();

    /**
     * Dowolne pola niestandardowe konfigurowane przez supervisora (JSONB object).
     * Przykład: {"account_number": "123456", "vip_tier": "gold"}
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "custom_fields", columnDefinition = "jsonb", nullable = false)
    @Builder.Default
    private Map<String, Object> customFields = new HashMap<>();

    /**
     * Zarządzanie zgodą RODO (JSONB object).
     * Struktura: {"consent_given": true, "consent_date": "2026-01-15T10:00:00Z",
     *             "consent_source": "WEB_FORM", "marketing_consent": true}
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "gdpr_consent", columnDefinition = "jsonb", nullable = false)
    @Builder.Default
    private Map<String, Object> gdprConsent = new HashMap<>();

    /**
     * Źródło danych klienta.
     * Wartości: MANUAL, CSV_IMPORT, INBOUND_PHONE, INBOUND_EMAIL, INBOUND_SOCIAL, API, AUTO.
     */
    @Column(name = "source", length = 50, nullable = false)
    @Builder.Default
    private String source = "MANUAL";

    @Version
    @Column(nullable = false)
    private Long version;

    /** Soft delete – anonimizacja RODO zachowuje rekord bez PII. */
    @Column(name = "is_deleted", nullable = false)
    private boolean deleted;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (phone == null) {
            phone = new ArrayList<>();
        }
        if (email == null) {
            email = new ArrayList<>();
        }
        if (customFields == null) {
            customFields = new HashMap<>();
        }
        if (gdprConsent == null) {
            gdprConsent = new HashMap<>();
        }
        if (source == null) {
            source = "MANUAL";
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }
}
