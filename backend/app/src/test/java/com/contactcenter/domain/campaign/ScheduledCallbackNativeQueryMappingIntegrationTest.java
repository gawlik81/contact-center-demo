package com.contactcenter.domain.campaign;

import com.contactcenter.support.RealHibernateFixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * BE-276: every {@code ScheduledCallbackRepository} read built on {@code createNativeQuery(sql, ScheduledCallback.class)}
 * returns a NON-EMPTY, fully mapped result on real Hibernate + Postgres (mocked {@code EntityManager} tests never go
 * through Hibernate's result mapping). One parameterized case per repository method, so a failure names the method.
 */
@DisplayName("BE-276: ScheduledCallbackRepository - natywne zapytania z resultClass (prawdziwy Hibernate + Postgres)")
class ScheduledCallbackNativeQueryMappingIntegrationTest {

    private static RealHibernateFixture fx;
    private static JdbcTemplate seed;
    private static ScheduledCallbackRepository repository;

    private static UUID tenantId;
    private static UUID agentId;
    private static UUID callbackId;
    private static UUID originContactId;
    private static UUID otherTenantId;

    @BeforeAll
    static void start() {
        fx = RealHibernateFixture.start("be276_callback_role", new Class<?>[]{ScheduledCallbackRepository.class},
                "scheduled_callback", "app_user");
        seed = fx.seed();
        repository = fx.bean(ScheduledCallbackRepository.class);

        tenantId = fx.newTenant("BE-276 callback");
        agentId = insertAgent(tenantId);
        originContactId = UUID.randomUUID();
        callbackId = insertCallback(tenantId, agentId, originContactId, "+48600000042");

        // another tenant with its own callback: must never show up in the results of the tenant above
        otherTenantId = fx.newTenant("BE-276 callback other");
        insertCallback(otherTenantId, insertAgent(otherTenantId), UUID.randomUUID(), "+48600000099");
    }

    @AfterAll
    static void stop() {
        fx.close();
    }

    private static UUID insertAgent(UUID tenant) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) VALUES (?, ?, 'AGENT', ?, 'x')",
                id, tenant, "agent-" + id + "@example.com");
        return id;
    }

    private static UUID insertCallback(UUID tenant, UUID agent, UUID origin, String phone) {
        UUID id = UUID.randomUUID();
        seed.update("""
                INSERT INTO scheduled_callback (callback_id, tenant_id, agent_id, phone, first_name, last_name,
                                                scheduled_at, notes, status, source_type, origin_contact_id)
                VALUES (?, ?, ?, ?, 'Jan', 'Kowalski', NOW() - INTERVAL '1 minute', 'call back',
                        'PENDING', 'AGENT_MANUAL', ?)
                """, id, tenant, agent, phone, origin);
        return id;
    }

    /** Label + the repository call under test. */
    static Stream<Arguments> reads() {
        Instant now = Instant.now();
        return Stream.of(
                arguments("findDueCallbacks",
                        (Function<ScheduledCallbackRepository, List<ScheduledCallback>>) r ->
                                r.findDueCallbacks(tenantId, 10)),
                arguments("findPendingByTenantId",
                        (Function<ScheduledCallbackRepository, List<ScheduledCallback>>) r ->
                                r.findPendingByTenantId(tenantId, 0, 10)),
                arguments("findByAgentId (no status filter)",
                        (Function<ScheduledCallbackRepository, List<ScheduledCallback>>) r ->
                                r.findByAgentId(tenantId, agentId, null, "ASC", 0, 10)),
                arguments("findByAgentId (status filter)",
                        (Function<ScheduledCallbackRepository, List<ScheduledCallback>>) r ->
                                r.findByAgentId(tenantId, agentId, "PENDING", "DESC", 0, 10)),
                arguments("findByTenantIdWithFilters (no filters)",
                        (Function<ScheduledCallbackRepository, List<ScheduledCallback>>) r ->
                                r.findByTenantIdWithFilters(tenantId, null, null, "ASC", 0, 10)),
                arguments("findByTenantIdWithFilters (status + agent)",
                        (Function<ScheduledCallbackRepository, List<ScheduledCallback>>) r ->
                                r.findByTenantIdWithFilters(tenantId, "PENDING", agentId, "ASC", 0, 10)),
                arguments("findByAgentIdAndScheduledAtBetween",
                        (Function<ScheduledCallbackRepository, List<ScheduledCallback>>) r ->
                                r.findByAgentIdAndScheduledAtBetween(tenantId, agentId,
                                        now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.HOURS))),
                arguments("findByOriginContactId",
                        (Function<ScheduledCallbackRepository, List<ScheduledCallback>>) r ->
                                r.findByOriginContactId(originContactId, tenantId)),
                arguments("findById",
                        (Function<ScheduledCallbackRepository, List<ScheduledCallback>>) r ->
                                r.findById(callbackId, tenantId).stream().toList()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("reads")
    @DisplayName("metoda zwraca jedyny callback tenanta z zmapowanymi polami")
    void readIsHydrated(String label, Function<ScheduledCallbackRepository, List<ScheduledCallback>> call) {
        List<ScheduledCallback> rows = call.apply(repository);

        assertThat(rows).as(label).hasSize(1);
        ScheduledCallback cb = rows.get(0);
        assertThat(cb.getCallbackId()).isEqualTo(callbackId);
        assertThat(cb.getTenantId()).isEqualTo(tenantId);
        assertThat(cb.getAgentId()).isEqualTo(agentId);
        assertThat(cb.getPhone()).isEqualTo("+48600000042");
        assertThat(cb.getFirstName()).isEqualTo("Jan");
        assertThat(cb.getLastName()).isEqualTo("Kowalski");
        assertThat(cb.getNotes()).isEqualTo("call back");
        assertThat(cb.getStatus()).isEqualTo("PENDING");
        assertThat(cb.getSourceType()).isEqualTo("AGENT_MANUAL");
        assertThat(cb.getOriginContactId()).isEqualTo(originContactId);
        assertThat(cb.getScheduledAt()).isNotNull();
        assertThat(cb.getCreatedAt()).isNotNull();
    }

    @Test
    @DisplayName("izolacja tenantow: callbacki drugiego tenanta nie wyciekaja do zadnego odczytu")
    void otherTenantsCallbacksDoNotLeak() {
        assertThat(repository.findDueCallbacks(otherTenantId, 10)).hasSize(1)
                .allSatisfy(cb -> assertThat(cb.getTenantId()).isEqualTo(otherTenantId));
        assertThat(repository.findByTenantIdWithFilters(tenantId, null, null, "ASC", 0, 10))
                .extracting(ScheduledCallback::getCallbackId).containsExactly(callbackId);
        assertThat(repository.findById(callbackId, otherTenantId)).as("foreign callback id").isEmpty();
        assertThat(repository.findByOriginContactId(originContactId, otherTenantId)).isEmpty();
    }
}
