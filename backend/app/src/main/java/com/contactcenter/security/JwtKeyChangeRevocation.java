package com.contactcenter.security;

import com.zaxxer.hikari.HikariDataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.ResourceLoader;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.security.PublicKey;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * BE-385: revokes every refresh token when the JWT signing key changes.
 *
 * <p>A new key pair invalidates access tokens by itself (signature), but a refresh token is an opaque value in
 * {@code refresh_token} that does not depend on the key: without this a client would renew its session silently after
 * a key change. At every start the fingerprint of the configured public key is compared with the one stored in
 * {@code jwt_signing_key_state} (V166); on a difference ALL refresh tokens are revoked and the new fingerprint is
 * recorded in ONE transaction, so a failure leaves the old fingerprint and the next start retries.
 *
 * <p>First start with this table (no row): the previous key is unknown. When the key is the repository key
 * ({@link JwtKeyMaterial#REPOSITORY_KEY_FINGERPRINTS}: local demo, dev) nothing is revoked, as that is the key
 * everything so far was signed with; with any other key all sessions are revoked, which is the safe side.
 *
 * <p><strong>Multi-instance:</strong> {@code INSERT ... ON CONFLICT DO NOTHING} and {@code SELECT ... FOR UPDATE} make
 * the first instance do the work and the others wait and then see the recorded fingerprint. Instances must all run the
 * same key (DEPLOYMENT.md): an old-key instance still running keeps issuing tokens the new instances reject, and an
 * instance started with the old key again revokes everything once more.
 *
 * <p><strong>Tenancy/RLS:</strong> {@code refresh_token} is a platform-wide table without RLS (see
 * {@code RefreshTokenCleanupJob}); one statement covers every tenant and SUPER_ADMIN, no tenant context is set or
 * cleared. Runs after all singletons (after Flyway) and before the web server starts. Only a hash of public data is
 * stored or logged, never key material.
 */
@Slf4j
@Component
class JwtKeyChangeRevocation implements SmartInitializingSingleton {

    static final String KEY_NAME = "jwt.rs256";

    private final DataSource dataSource;
    private final JwtProperties properties;
    private final ResourceLoader resourceLoader = new DefaultResourceLoader();

    JwtKeyChangeRevocation(DataSource dataSource, JwtProperties properties) {
        this.dataSource = dataSource;
        this.properties = properties;
    }

    @Override
    public void afterSingletonsInstantiated() {
        revokeIfKeyChanged(currentFingerprint());
    }

    private String currentFingerprint() {
        try {
            String pem = JwtKeyMaterial.readPem(properties.publicKeyValue(), properties.publicKeyLocation(),
                    resourceLoader, "JWT_PUBLIC_KEY_LOCATION (jwt.public-key-location)");
            if (pem == null) {
                throw new IllegalStateException("[JWT] No public key configured (jwt.public-key-value or "
                        + "jwt.public-key-location)");
            }
            PublicKey key = JwtKeyMaterial.parsePublic(pem);
            return JwtKeyMaterial.fingerprint(key);
        } catch (JwtKeyMaterial.KeyProblem e) {
            throw new IllegalStateException("[JWT] " + e.getMessage());
        }
    }

    /**
     * @param fingerprint SHA-256 (hex) of the configured public key
     * @return number of refresh tokens revoked by this call (0 when the key is unchanged)
     */
    int revokeIfKeyChanged(String fingerprint) {
        try (Connection connection = dataSource.getConnection()) {
            try {
                connection.setAutoCommit(false);
                int revoked = run(new JdbcTemplate(new SingleConnectionDataSource(connection, true)), fingerprint);
                connection.commit();
                return revoked;
            } catch (RuntimeException e) {
                connection.rollback();
                throw e;
            } finally {
                restoreConnection(connection);
            }
        } catch (SQLException e) {
            // the cause is a database error, not key material; it is also what an operator needs
            throw new IllegalStateException("[JWT] Checking the signing key against the database failed: "
                    + "refresh tokens were not revoked, the application does not start", e);
        }
    }

    /** Cleanup must not mask the original exception: failures here are only logged. */
    private void restoreConnection(Connection connection) {
        try {
            connection.setAutoCommit(true);
        } catch (SQLException e) {
            log.debug("[JWT] Could not restore auto-commit on the connection: {}", e.getMessage());
        }
        try {
            if (dataSource.isWrapperFor(HikariDataSource.class)) {
                dataSource.unwrap(HikariDataSource.class).evictConnection(connection);
            }
        } catch (SQLException | RuntimeException e) {
            log.debug("[JWT] Could not evict the connection: {}", e.getMessage());
        }
    }

    private int run(JdbcTemplate jdbc, String fingerprint) {
        int inserted = jdbc.update("INSERT INTO jwt_signing_key_state (key_name, public_key_fingerprint) "
                + "VALUES (?, ?) ON CONFLICT (key_name) DO NOTHING", KEY_NAME, fingerprint);
        if (inserted == 1) {
            if (JwtKeyMaterial.REPOSITORY_KEY_FINGERPRINTS.contains(fingerprint)) {
                log.info("[JWT] Signing key fingerprint recorded (the repository key: sessions kept)");
                return 0;
            }
            int revoked = revokeAll(jdbc);
            if (revoked == 0) {
                log.info("[JWT] Signing key fingerprint recorded for the first time with a key of your own "
                        + "(no refresh tokens to revoke, fingerprint={})", fingerprint);
            } else {
                log.warn("[JWT] Signing key fingerprint recorded for the first time with a key of your own: {} "
                        + "refresh tokens revoked, users must log in again (fingerprint={})", revoked, fingerprint);
            }
            return revoked;
        }
        String stored = jdbc.queryForObject("SELECT public_key_fingerprint FROM jwt_signing_key_state "
                + "WHERE key_name = ? FOR UPDATE", String.class, KEY_NAME);
        if (fingerprint.equals(stored)) {
            return 0;
        }
        int revoked = revokeAll(jdbc);
        jdbc.update("UPDATE jwt_signing_key_state SET public_key_fingerprint = ?, changed_at = NOW() "
                + "WHERE key_name = ?", fingerprint, KEY_NAME);
        if (revoked == 0) {
            log.info("[JWT] The signing key has changed (no refresh tokens to revoke, fingerprint {} -> {})",
                    stored, fingerprint);
        } else {
            log.warn("[JWT] The signing key has changed: {} refresh tokens revoked, users must log in again "
                    + "(fingerprint {} -> {})", revoked, stored, fingerprint);
        }
        return revoked;
    }

    private static int revokeAll(JdbcTemplate jdbc) {
        return jdbc.update("UPDATE refresh_token SET is_revoked = TRUE WHERE is_revoked = FALSE");
    }
}
