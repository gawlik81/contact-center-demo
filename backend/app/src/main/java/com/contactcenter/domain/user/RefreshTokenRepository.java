package com.contactcenter.domain.user;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Repozytorium JPA dla encji {@link RefreshToken}.
 *
 * <p>Operacje wymagają transakcji dla metod @Modifying
 * (zarządzane przez warstwę serwisową z @Transactional).
 */
/**
 * Deliberately NOT a {@code TenantAwareRepository} (BE-249 review A1): {@code refresh_token} is a global technical table
 * without RLS, used by login/refresh BEFORE any tenant context exists, and {@code tenant_id} is NULL for SUPER_ADMIN.
 * Queries are scoped by {@code user_id} (a globally unique UUID taken from a signed token or the verified user row).
 */
@Repository
interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    /** Znajdź token po jego wartości string (używane przy refresh i logout). */
    Optional<RefreshToken> findByToken(String token);

    /**
     * Unieważnij wszystkie aktywne tokeny użytkownika.
     * Wywoływane przy logout (unieważnia wszystkie sesje użytkownika na wszystkich urządzeniach).
     */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE RefreshToken rt SET rt.revoked = true WHERE rt.userId = :userId AND rt.revoked = false")
    int revokeAllByUserId(@Param("userId") UUID userId);

    /** BE-249 (N-S3): revokes a token by value ONLY when it belongs to {@code userId} (logout must not revoke foreign tokens). */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE RefreshToken rt SET rt.revoked = true WHERE rt.token = :token AND rt.userId = :userId")
    int revokeByTokenAndUserId(@Param("token") String token, @Param("userId") UUID userId);

    /**
     * Unieważnij konkretny token po jego wartości.
     * Wywoływane przy token rotation (stary token unieważniamy po wystawieniu nowego).
     */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE RefreshToken rt SET rt.revoked = true WHERE rt.token = :token")
    int revokeByToken(@Param("token") String token);

    /**
     * Usuń tokeny, które przestały być potrzebne (cleanup job, BE-122 -
     * {@link RefreshTokenCleanupJob}).
     *
     * <p>Semantyka z okresem karencji ({@code cutoff = now - grace-days}):
     * <ul>
     *   <li>wygasły token ({@code expires_at < cutoff}) - usuwany niezależnie od flagi revoked,</li>
     *   <li>unieważniony token ({@code is_revoked = true}) - usuwany dopiero gdy został wystawiony
     *       przed {@code cutoff} ({@code created_at < cutoff}); świeżo unieważnione tokeny (rotacja,
     *       logout) zostają, aby ponowne użycie starego tokenu (replay) było nadal rozpoznawane
     *       w {@code AuthServiceImpl#refresh} jako "unieważniony", a nie "nieznany".</li>
     * </ul>
     * Tabela jest globalna (bez RLS) - zapytanie obejmuje też tokeny z {@code tenant_id IS NULL}
     * (SUPER_ADMIN).
     */
    @Modifying(clearAutomatically = true)
    @Query("DELETE FROM RefreshToken rt WHERE rt.expiresAt < :cutoff "
            + "OR (rt.revoked = true AND rt.createdAt < :cutoff)")
    int deleteExpiredAndRevoked(@Param("cutoff") Instant cutoff);

    /**
     * BE-406: atomically claims a still-active row for rotation (revoked + {@code rotated_at}). The UPDATE takes the row
     * lock, so of two concurrent rotations of the same token exactly one gets 1; the other waits for the commit of the
     * first and gets 0 (READ COMMITTED re-evaluates the predicate). No clearAutomatically: the caller's entities stay.
     */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE RefreshToken rt SET rt.revoked = true, rt.rotatedAt = :now WHERE rt.id = :id AND rt.revoked = false")
    int claimForRotation(@Param("id") UUID id, @Param("now") Instant now);

    /** BE-406: links the claimed row to its successor (flushes the pending INSERT of the successor first). */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE RefreshToken rt SET rt.replacedById = :successorId WHERE rt.id = :id")
    int linkSuccessor(@Param("id") UUID id, @Param("successorId") UUID successorId);

    /**
     * BE-406: the successor of a row that was ROTATED (not merely revoked) at or after {@code notBefore}; empty when the
     * row was never rotated, the window has passed or the successor is gone. A fresh read: not served from the
     * persistence context. Whether the successor is still usable (not revoked / expired) is checked by the caller.
     */
    @Query("SELECT s FROM RefreshToken s WHERE s.id = (SELECT o.replacedById FROM RefreshToken o "
            + "WHERE o.id = :oldId AND o.rotatedAt >= :notBefore)")
    Optional<RefreshToken> findSuccessorRotatedSince(@Param("oldId") UUID oldId, @Param("notBefore") Instant notBefore);

    /** BE-249: revokes the active tokens of one login session (device logout). */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE RefreshToken rt SET rt.revoked = true WHERE rt.userId = :userId "
            + "AND COALESCE(rt.sessionId, rt.id) = :sessionId AND rt.revoked = false")
    int revokeBySessionId(@Param("userId") UUID userId, @Param("sessionId") UUID sessionId);

    /**
     * BE-249: distinct login sessions of the user with a still-active refresh token other than
     * {@code keepSessionId} - the sessions whose access tokens get a per-session revocation marker.
     */
    @Query("SELECT DISTINCT COALESCE(rt.sessionId, rt.id) FROM RefreshToken rt WHERE rt.userId = :userId "
            + "AND rt.revoked = false AND rt.expiresAt > :now AND COALESCE(rt.sessionId, rt.id) <> :keepSessionId")
    java.util.List<UUID> findActiveSessionIdsExcept(@Param("userId") UUID userId,
                                                    @Param("keepSessionId") UUID keepSessionId,
                                                    @Param("now") Instant now);

    /**
     * BE-347: marks the WHOLE login session (every row of the family, revoked ones too) as having passed TOTP, so the
     * rows created by later rotations inherit it. Scoped by the user.
     */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE RefreshToken rt SET rt.mfaVerified = true WHERE rt.userId = :userId "
            + "AND COALESCE(rt.sessionId, rt.id) = :sessionId")
    int markMfaVerifiedBySessionId(@Param("userId") UUID userId, @Param("sessionId") UUID sessionId);

    /** BE-347: has any row of the user's login session passed TOTP (the state to carry over a token re-issue). */
    @Query("SELECT CASE WHEN COUNT(rt) > 0 THEN true ELSE false END FROM RefreshToken rt WHERE rt.userId = :userId "
            + "AND COALESCE(rt.sessionId, rt.id) = :sessionId AND rt.mfaVerified = true")
    boolean existsMfaVerifiedBySessionId(@Param("userId") UUID userId, @Param("sessionId") UUID sessionId);

    /** Policz aktywne tokeny użytkownika (do monitoringu/audit). */
    @Query("SELECT COUNT(rt) FROM RefreshToken rt WHERE rt.userId = :userId AND rt.revoked = false AND rt.expiresAt > :now")
    long countActiveByUserId(@Param("userId") UUID userId, @Param("now") Instant now);
}
