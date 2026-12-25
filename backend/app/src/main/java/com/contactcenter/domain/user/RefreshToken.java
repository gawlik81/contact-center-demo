package com.contactcenter.domain.user;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;
import java.util.UUID;

/**
 * Encja przechowująca refresh tokeny w bazie danych.
 *
 * <p>Mapuje tabelę {@code refresh_token} (schemat z DB-001).
 *
 * <p>Strategia bezpieczeństwa:
 * <ul>
 *   <li>Token to bezpieczny losowy ciąg (UUID v4) – nieprzewidywalny</li>
 *   <li>Po użyciu token jest unieważniany (rotation), nowy token jest wystawiany</li>
 *   <li>Token może być jawnie unieważniony przy logout ({@code isRevoked=true})</li>
 *   <li>Sprawdzamy: token istnieje AND NOT revoked AND expires_at &gt; now()</li>
 * </ul>
 */
@Entity
@Table(name = "refresh_token")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RefreshToken {

    @Id
    @GeneratedValue
    @UuidGenerator
    @Column(name = "token_id", updatable = false, nullable = false)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    /**
     * FK do tenant. NULL wyłącznie dla refresh tokenów użytkownika SUPER_ADMIN
     * (globalny administrator platformy, bez tenanta) – spójnie z
     * {@code AppUser.tenantId} (V080/V081).
     */
    @Column(name = "tenant_id")
    private UUID tenantId;

    /**
     * Unikalny raw token (bezpieczny UUID random). Mapuje kolumnę {@code token_hash}
     * (dodaną w V018 jako alias raw tokenu – zgodnie z podejściem aplikacyjnym BE-003).
     */
    @Column(name = "token_hash", nullable = false, unique = true)
    private String token;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    /**
     * Login-session (device) id = refresh-token family (V152, BE-249). Started by a login, INHERITED on every
     * rotation, carried as the {@code sid} claim of the access tokens of the family.
     */
    @Column(name = "session_id")
    private UUID sessionId;

    /**
     * The login session (family {@code session_id}) has passed TOTP (V161, DB-124). Inherited on rotation.
     * FALSE for rows created before V161 and for accounts without MFA until verified.
     */
    @Column(name = "mfa_verified", nullable = false)
    private boolean mfaVerified;

    @Column(name = "is_revoked", nullable = false)
    private boolean revoked;

    /** BE-406 (V173): when this row was rotated into {@link #replacedById}; null = never rotated (e.g. revoked by logout). */
    @Column(name = "rotated_at")
    private Instant rotatedAt;

    /** BE-406 (V173): successor issued by the rotation of this row (same successor is returned within the grace window). */
    @Column(name = "replaced_by_id")
    private UUID replacedById;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    /** Sprawdza czy token jest aktywny (nie wygasł i nie unieważniony). */
    public boolean isValid() {
        return isValid(Instant.now());
    }

    /** Same, against a given instant (BE-406: the injectable clock of the auth service). */
    public boolean isValid(Instant now) {
        return !revoked && now.isBefore(expiresAt);
    }
}
