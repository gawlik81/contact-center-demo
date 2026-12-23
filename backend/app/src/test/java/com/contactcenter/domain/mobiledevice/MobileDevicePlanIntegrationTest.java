package com.contactcenter.domain.mobiledevice;

import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-350 (criterion "plan of the refresh liveness probe checked with EXPLAIN"): realistic volumes are seeded inside a
 * transaction that is ROLLED BACK (foreign keys relaxed for the seed only; statistics refreshed in the same
 * transaction), then the real statements of {@link AgentMobileDeviceRepository} are explained. Result: the probe on
 * {@code refresh_token} is served by {@code idx_refresh_token_user_id}, the lookup by family by
 * {@code idx_amd_auth_session}; no migration is needed.
 */
@DisplayName("BE-350: plany EXPLAIN sondy żywotności rodziny refresh i odczytów po auth_session_id")
class MobileDevicePlanIntegrationTest {

    private static HikariDataSource pool;

    @BeforeAll
    static void start() {
        pool = PostgresTestDatabase.superuserPool(2);
    }

    @AfterAll
    static void stop() {
        pool.close();
    }

    private static String literal(String sql, UUID tenant, UUID user, UUID session) {
        return sql.replace(":tenantId", "'" + tenant + "'").replace(":userId", "'" + user + "'")
                .replace(":sessionId", "'" + session + "'").replace(":now", "now()");
    }

    private static String explain(Statement st, String sql) throws Exception {
        StringBuilder plan = new StringBuilder();
        try (ResultSet rs = st.executeQuery("EXPLAIN (ANALYZE, COSTS OFF, TIMING OFF) " + sql)) {
            while (rs.next()) {
                plan.append(rs.getString(1)).append('\n');
            }
        }
        return plan.toString();
    }

    @Test
    @DisplayName("sonda żywotności używa idx_refresh_token_user_id, odczyt po rodzinie idx_amd_auth_session (bez Seq Scan)")
    void probePlans() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        UUID session = UUID.randomUUID();
        try (Connection c = pool.getConnection()) {
            c.setAutoCommit(false);
            try (Statement st = c.createStatement()) {
                st.execute("SET LOCAL session_replication_role = replica");
                // 3000 agents x 40 refresh rows (7 days of rotations, 5 families each) = 120 000 rows
                st.execute("""
                        INSERT INTO refresh_token (token_id, user_id, tenant_id, token_hash, expires_at, is_revoked,
                                                   session_id, created_at)
                        SELECT gen_random_uuid(), u.id, 'TENANT', gen_random_uuid()::text, now() + interval '3 days',
                               (g % 4 <> 0), s.sid, now()
                        FROM (SELECT gen_random_uuid() AS id FROM generate_series(1, 3000)) u
                        CROSS JOIN generate_series(1, 40) g
                        CROSS JOIN LATERAL (SELECT gen_random_uuid() AS sid) s
                        """.replace("TENANT", tenant.toString()));
                st.execute("INSERT INTO refresh_token (token_id, user_id, tenant_id, token_hash, expires_at, is_revoked, "
                        + "session_id) VALUES (gen_random_uuid(), '" + user + "', '" + tenant
                        + "', 'probe-" + user + "', now() + interval '1 day', FALSE, '" + session + "')");
                // the probed agent also has a realistic rotation history: 150 rows of 5 older, revoked families
                st.execute("INSERT INTO refresh_token (token_id, user_id, tenant_id, token_hash, expires_at, is_revoked, "
                        + "session_id) SELECT gen_random_uuid(), '" + user + "', '" + tenant
                        + "', gen_random_uuid()::text, now() + interval '3 days', TRUE, "
                        + "('00000000-0000-0000-0000-00000000000' || (g % 5))::uuid FROM generate_series(1, 150) g");
                // 30 000 devices over 30 tenants (1000 each); 10% active; the probed agent has one active device
                st.execute("""
                        INSERT INTO agent_mobile_device (device_id, tenant_id, user_id, installation_id, platform,
                                                         voice_identity, auth_session_id, revoked_at, revoke_reason)
                        SELECT gen_random_uuid(), t.tid, gen_random_uuid(), gen_random_uuid(), 'ANDROID', 'agent_x',
                               gen_random_uuid(), CASE WHEN g % 10 = 0 THEN NULL ELSE now() END,
                               CASE WHEN g % 10 = 0 THEN NULL ELSE 'LOGOUT' END
                        FROM (SELECT gen_random_uuid() AS tid FROM generate_series(1, 30)) t
                        CROSS JOIN generate_series(1, 1000) g""");
                st.execute("INSERT INTO agent_mobile_device (tenant_id, user_id, installation_id, platform, "
                        + "voice_identity, auth_session_id) VALUES ('" + tenant + "', '" + user + "', "
                        + "gen_random_uuid(), 'ANDROID', 'agent_probe', '" + session + "')");
                st.execute("ANALYZE refresh_token");
                st.execute("ANALYZE agent_mobile_device");

                String live = explain(st, literal(AgentMobileDeviceRepository.LIVE_ACTIVE_BASE
                        + " AND d.user_id = CAST(:userId AS uuid)", tenant, user, session));
                String bound = explain(st, literal(AgentMobileDeviceRepository.BOUND_TO_SESSION_SQL, tenant, user,
                        session));
                String probe = explain(st, "SELECT 1 FROM refresh_token rt WHERE rt.user_id = '" + user
                        + "' AND (rt.session_id = '" + session + "' OR rt.token_id = '" + session + "') "
                        + "AND rt.is_revoked = FALSE AND rt.expires_at > now()");
                System.out.println("=== BE-350 EXPLAIN: live device of the agent (device + family probe) ===\n" + live);
                System.out.println("=== BE-350 EXPLAIN: device bound to a family ===\n" + bound);
                System.out.println("=== BE-350 EXPLAIN: bare refresh liveness probe ===\n" + probe);

                assertThat(probe).contains("idx_refresh_token_user_id").doesNotContain("Seq Scan");
                assertThat(bound).contains("idx_amd_auth_session").doesNotContain("Seq Scan");
                assertThat(live).doesNotContain("Seq Scan on refresh_token").doesNotContain("Seq Scan on agent_mobile_device");
                assertThat(live).contains("idx_refresh_token_user_id");
            } finally {
                c.rollback();
            }
        }
    }
}
