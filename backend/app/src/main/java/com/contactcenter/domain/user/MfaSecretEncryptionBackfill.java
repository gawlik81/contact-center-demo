package com.contactcenter.domain.user;

import com.contactcenter.infrastructure.persistence.converter.EncryptedStringConverter;
import com.contactcenter.infrastructure.persistence.converter.MfaSecretConverter;
import com.zaxxer.hikari.HikariDataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * BE-375: encrypts plaintext TOTP seeds left in {@code app_user.mfa_secret}. Done by the application, not by SQL,
 * so that the key never reaches the database.
 *
 * <p>Runs on every start, after all singletons (so after Flyway) and before the web server, message listeners and
 * schedulers start. It is idempotent: ciphertext is left untouched, and each update is a compare-and-set on the value
 * that was read, so instances starting at the same time do not double-encrypt or undo an MFA reset.
 *
 * <p><strong>Key check:</strong> before anything is written, the key canary ({@code app_encryption_key_canary}, V165)
 * is decrypted; it is created on the first start. If it cannot be decrypted, the configured key is not the one of this
 * database and the start fails. Seeds that cannot be decrypted although the key is right are only logged. While there
 * is no canary yet, existing ciphertext of which nothing can be decrypted also fails the start.
 *
 * <p><strong>RLS:</strong> {@code app_user} has FORCE ROW LEVEL SECURITY, so rows are read and written tenant by
 * tenant with {@code app.current_tenant_id} set. It therefore also works under a role without {@code BYPASSRLS}.
 */
@Slf4j
@Component
class MfaSecretEncryptionBackfill implements SmartInitializingSingleton {

    /** Tenant GUC value for the SUPER_ADMIN pass; matches no tenant, the policies allow {@code tenant_id IS NULL}. */
    private static final UUID NO_TENANT = new UUID(0L, 0L);

    private static final String CANARY_NAME = "app.encryption.secret";
    private static final String CANARY_TEXT = "contact-center encryption key canary v1";

    private final DataSource dataSource;
    private final MfaSecretConverter converter;
    private final EncryptedStringConverter canaryCipher;

    MfaSecretEncryptionBackfill(DataSource dataSource, MfaSecretConverter converter,
                                EncryptedStringConverter canaryCipher) {
        this.dataSource = dataSource;
        this.converter = converter;
        this.canaryCipher = canaryCipher;
    }

    private record Row(UUID userId, UUID tenantId, String stored) {
    }

    @Override
    public void afterSingletonsInstantiated() {
        encryptLegacySecrets();
    }

    /**
     * Works on one dedicated connection in autocommit mode (every update commits on its own). The connection is evicted
     * from the pool afterwards: a custom GUC that was once set on a session cannot be unset again (it reads as
     * {@code ''}, which the RLS policies cannot cast to uuid), so it must not be handed to anyone else.
     *
     * @return number of seeds encrypted by this call
     * @throws IllegalStateException when the configured key fails the key check
     */
    int encryptLegacySecrets() {
        try (Connection connection = dataSource.getConnection()) {
            try {
                connection.setAutoCommit(true);
                return encrypt(new JdbcTemplate(new SingleConnectionDataSource(connection, true)));
            } finally {
                evict(connection);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("[MFA] Encryption of TOTP seeds failed", e);
        }
    }

    private void evict(Connection connection) throws SQLException {
        if (dataSource.isWrapperFor(HikariDataSource.class)) {
            dataSource.unwrap(HikariDataSource.class).evictConnection(connection);
        }
    }

    private int encrypt(JdbcTemplate jdbc) {
        List<Row> rows = readRows(jdbc);
        List<Row> legacy = rows.stream().filter(r -> MfaSecretConverter.isLegacyPlaintext(r.stored())).toList();
        verifyKey(jdbc, rows.stream().filter(r -> !MfaSecretConverter.isLegacyPlaintext(r.stored())).toList());

        int encrypted = 0;
        for (Row row : legacy) {
            selectTenant(jdbc, row.tenantId());
            encrypted += jdbc.update("UPDATE app_user SET mfa_secret = ? WHERE user_id = ? AND mfa_secret = ?",
                    converter.convertToDatabaseColumn(row.stored()), row.userId(), row.stored());
        }
        if (!legacy.isEmpty()) {
            log.info("[MFA] Encrypted {} of {} plaintext TOTP seeds (others changed or removed since they were read)",
                    encrypted, legacy.size());
        }
        return encrypted;
    }

    private List<Row> readRows(JdbcTemplate jdbc) {
        List<UUID> scopes = new ArrayList<>(jdbc.queryForList("SELECT tenant_id FROM tenant", UUID.class));
        scopes.add(null); // SUPER_ADMIN accounts have no tenant
        List<Row> rows = new ArrayList<>();
        for (UUID tenantId : scopes) {
            selectTenant(jdbc, tenantId);
            String sql = "SELECT user_id, mfa_secret FROM app_user WHERE mfa_secret IS NOT NULL AND tenant_id "
                    + (tenantId == null ? "IS NULL" : "= ?");
            Object[] args = tenantId == null ? new Object[0] : new Object[]{tenantId};
            rows.addAll(jdbc.query(sql,
                    (rs, i) -> new Row(rs.getObject("user_id", UUID.class), tenantId, rs.getString("mfa_secret")),
                    args));
        }
        return rows;
    }

    private static void selectTenant(JdbcTemplate jdbc, UUID tenantId) {
        jdbc.queryForObject("SELECT set_config('app.current_tenant_id', ?, false)", String.class,
                (tenantId == null ? NO_TENANT : tenantId).toString());
    }

    private void verifyKey(JdbcTemplate jdbc, List<Row> ciphertextRows) {
        List<UUID> unreadable = ciphertextRows.stream().filter(r -> !isReadable(r)).map(Row::userId).toList();
        String canary = readCanary(jdbc);
        if (canary == null) {
            if (!ciphertextRows.isEmpty() && unreadable.size() == ciphertextRows.size()) {
                throw new IllegalStateException("[MFA] There is no key canary yet and none of the " + unreadable.size()
                        + " encrypted TOTP seeds can be decrypted: either APP_ENCRYPTION_SECRET "
                        + "(app.encryption.secret) differs from the key that wrote them, or these values are damaged. "
                        + "Restore the original key, or clear the values in SQL (mfa_enabled=false, "
                        + "mfa_secret=NULL). Nothing was modified. userIds=" + unreadable);
            }
            jdbc.update("INSERT INTO app_encryption_key_canary (key_name, ciphertext) VALUES (?, ?) "
                    + "ON CONFLICT (key_name) DO NOTHING", CANARY_NAME, canaryCipher.convertToDatabaseColumn(CANARY_TEXT));
            canary = readCanary(jdbc); // another instance may have inserted it first
        }
        if (!isCurrentKey(canary)) {
            throw new IllegalStateException("[Encryption] APP_ENCRYPTION_SECRET (app.encryption.secret) is not the key "
                    + "this database was initialised with: the key canary (table app_encryption_key_canary) cannot be "
                    + "decrypted. Restore the original key. Only if the configured key is the intended one, and secrets "
                    + "encrypted with the old key may be lost, delete the canary row and restart. Nothing was modified.");
        }
        if (!unreadable.isEmpty()) {
            log.error("[MFA] {} stored TOTP seeds cannot be decrypted although the key is correct. These users cannot "
                    + "pass MFA until an administrator resets it. userIds={}", unreadable.size(), unreadable);
        }
    }

    private static String readCanary(JdbcTemplate jdbc) {
        List<String> values = jdbc.queryForList(
                "SELECT ciphertext FROM app_encryption_key_canary WHERE key_name = ?", String.class, CANARY_NAME);
        return values.isEmpty() ? null : values.get(0);
    }

    private boolean isCurrentKey(String canary) {
        try {
            return CANARY_TEXT.equals(canaryCipher.convertToEntityAttribute(canary));
        } catch (IllegalStateException e) {
            return false;
        }
    }

    private boolean isReadable(Row row) {
        try {
            converter.reveal(row.stored());
            return true;
        } catch (IllegalStateException e) {
            return false;
        }
    }
}
