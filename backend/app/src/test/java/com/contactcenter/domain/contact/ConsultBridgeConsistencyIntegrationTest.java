package com.contactcenter.domain.contact;

import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.telephony.TelephonyEventPublisher;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.support.PostgresTestDatabase;
import com.contactcenter.support.RedisTestContainer;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** BE-466 on a real PostgreSQL as a role subject to RLS: the TRANSFERRED mark and the record of the handover. */
@DisplayName("Spojnosc bazy przy przekazaniu z konsultacja (BE-466)")
class ConsultBridgeConsistencyIntegrationTest {

    private static HikariDataSource superPool;
    private static HikariDataSource appPool;
    private static JdbcTemplate superJdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static ContactRepository repository;

    private UUID tenant;
    private UUID agent1;
    private UUID agent2;
    private UUID contact;

    @BeforeAll
    static void start() {
        superPool = PostgresTestDatabase.superuserPool(2);
        superJdbc = new JdbcTemplate(superPool);
        String role = "be466_bridge_rls";
        String password = PostgresTestDatabase.createRestrictedLoginRole(superJdbc, role);
        appPool = PostgresTestDatabase.pool(role, password, 4);
        JdbcTemplate jdbc = new JdbcTemplate(appPool);
        ctx = JpaTestContext.create(appPool, new Class<?>[]{Contact.class}, new Class<?>[]{ContactRepository.class},
                c -> {
                    c.getBeanFactory().registerSingleton("jdbcTemplate", jdbc);
                    c.getBeanFactory().registerSingleton("objectMapper", JsonMappers.legacy());
                });
        repository = ctx.getBean(ContactRepository.class);
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        appPool.close();
        superPool.close();
    }

    @BeforeEach
    void seed() {
        tenant = UUID.randomUUID();
        superJdbc.update("INSERT INTO tenant (tenant_id, name) VALUES (?, ?)", tenant, "be466-" + tenant);
        agent1 = user();
        agent2 = user();
        contact = UUID.randomUUID();
        superJdbc.update("""
                INSERT INTO contact (contact_id, tenant_id, channel, direction, status, agent_id, started_at,
                                     assigned_at, queued_at)
                VALUES (?, ?, 'PHONE', 'INBOUND', 'ACTIVE', ?, now(), now(), now())
                """, contact, tenant, agent1);
        TenantContext.setTenantId(tenant);
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    private UUID user() {
        UUID id = UUID.randomUUID();
        superJdbc.update("""
                INSERT INTO app_user (user_id, tenant_id, email, password_hash, first_name, last_name, role)
                VALUES (?, ?, ?, 'x', 'A', 'B', 'AGENT')
                """, id, tenant, id + "@example.test");
        return id;
    }

    private String status(UUID contactId) {
        return superJdbc.queryForObject("SELECT status FROM contact WHERE contact_id = ?", String.class, contactId);
    }

    private int successors() {
        return superJdbc.queryForObject("SELECT count(*) FROM contact WHERE transferred_from_contact_id = ?",
                Integer.class, contact);
    }

    @Test
    @DisplayName("oznaczenie TRANSFERRED jest cofane, a cofniecie nie rusza kontaktu w innym statusie")
    void markAndRestore() {
        repository.updateContactStatusRequiresNew(contact, tenant, "TRANSFERRED", Instant.now());
        assertThat(status(contact)).isEqualTo("TRANSFERRED");

        repository.restoreStatusIfTransferred(contact, tenant, "ACTIVE", null);
        assertThat(status(contact)).isEqualTo("ACTIVE");
        assertThat(superJdbc.queryForObject("SELECT ended_at IS NULL FROM contact WHERE contact_id = ?",
                Boolean.class, contact)).isTrue();

        repository.restoreStatusIfTransferred(contact, tenant, "COMPLETED", Instant.now());
        assertThat(status(contact)).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("blad zapisu po przekazaniu: transakcja cofnieta w calosci, ponowienie zapisuje raz")
    void outcomeIsRecordedAtomicallyAndOnce() {
        ContactEventService events = mock(ContactEventService.class);
        TelephonyAdapter telephony = mock(TelephonyAdapter.class);
        TelephonyEventPublisher publisher = mock(TelephonyEventPublisher.class);
        ContactServiceImpl service = service(events, telephony, publisher);
        CallSession leg1 = CallSession.builder().callId("CA1").tenantId(tenant).contactId(contact).agentId(agent1)
                .status(CallSession.CallStatus.ON_HOLD).build();
        CallSession leg2 = CallSession.builder().callId("CA2").tenantId(tenant).contactId(contact).agentId(agent2)
                .direction("CONSULTATION").status(CallSession.CallStatus.ACTIVE).build();
        when(telephony.getSession("CA1")).thenReturn(Optional.of(leg1));
        when(telephony.getSession("CA2")).thenReturn(Optional.of(leg2));
        // every attempt of the first request fails after the insert: nothing of it may stay
        doThrow(new IllegalStateException("events down")).when(events).openAgent(any(), any(), any(), any());

        service.bridgeCalls(contact.toString(), "CA2", tenant, agent1);
        assertThat(successors()).isZero();

        // the legs are bridged now: the repeated request only records the outcome
        UUID newContactId = ContactServiceImpl.transferContactId(contact, "CA2");
        when(telephony.getSession("CA2")).thenReturn(Optional.of(
                leg2.withContactId(newContactId).withDirection(null)));
        org.mockito.Mockito.reset(events);

        service.bridgeCalls(contact.toString(), "CA2", tenant, agent1);
        service.bridgeCalls(contact.toString(), "CA2", tenant, agent1);

        assertThat(successors()).isEqualTo(1);
        assertThat(status(newContactId)).isEqualTo("ACTIVE");
        org.mockito.Mockito.verify(events).openAgent(newContactId, tenant, agent2, null);
        org.mockito.Mockito.verify(telephony).bridgeCalls(contact.toString(), "CA2", newContactId);
    }

    private ContactServiceImpl service(ContactEventService events, TelephonyAdapter telephony,
                                       TelephonyEventPublisher publisher) {
        var constructor = ContactServiceImpl.class.getDeclaredConstructors()[0];
        Object[] args = java.util.Arrays.stream(constructor.getParameterTypes())
                .map(type -> {
                    if (type == ContactRepository.class) {
                        return repository;
                    }
                    if (type == ContactEventService.class) {
                        return events;
                    }
                    if (type == TelephonyAdapter.class) {
                        return telephony;
                    }
                    if (type == TelephonyEventPublisher.class) {
                        return publisher;
                    }
                    if (type == ConsultBridgeLock.class) {
                        return new ConsultBridgeLock(RedisTestContainer.stringTemplate());
                    }
                    if (type == PlatformTransactionManager.class) {
                        return ctx.getBean(PlatformTransactionManager.class);
                    }
                    return mock(type, RETURNS_DEFAULTS);
                })
                .toArray();
        constructor.setAccessible(true);
        try {
            ContactServiceImpl service = (ContactServiceImpl) constructor.newInstance(args);
            service.setUserService(mock(UserService.class));
            return service;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
