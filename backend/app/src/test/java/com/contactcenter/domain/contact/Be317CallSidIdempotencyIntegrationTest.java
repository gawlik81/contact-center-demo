package com.contactcenter.domain.contact;

import com.contactcenter.api.contact.dto.CreateContactRequest;
import com.contactcenter.domain.campaign.CampaignService;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.disposition.CustomDispositionService;
import com.contactcenter.domain.email.EmailMessageService;
import com.contactcenter.domain.plugin.runtime.ExtensionPointPublisher;
import com.contactcenter.domain.queue.QueueService;
import com.contactcenter.domain.recording.RecordingService;
import com.contactcenter.domain.routing.ReleaseExclusionStore;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.telephony.TelephonyEventPublisher;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.Connection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * BE-317 on a REAL PostgreSQL: {@link ContactService#createContactForCall} creates at most one contact per
 * tenant + Call SID. Sequential and parallel repeats reuse the first contact; other Call SIDs (also from the same
 * caller) and other tenants get their own.
 */
@DisplayName("BE-317: kontakt polaczenia przychodzacego idempotentny po tenant + CallSid (real DB)")
class Be317CallSidIdempotencyIntegrationTest {

    private static final String TENANT_NAME = "Tenant BE-317 ";
    private static final String ROLE = "be317_app";
    private static final String CALLER = "+48501317317";

    private static HikariDataSource superPool;
    private static HikariDataSource appPool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static ContactService contactService;
    private static ContactRepository contactRepository;
    private static ContactEventRepository eventRepository;
    private static final SimpleMeterRegistry METERS = new SimpleMeterRegistry();
    private static ExecutorService executor;

    private UUID tenant;

    @BeforeAll
    static void start() {
        superPool = PostgresTestDatabase.superuserPool(6);
        jdbc = new JdbcTemplate(superPool);
        String password = PostgresTestDatabase.createRestrictedLoginRole(jdbc, ROLE);
        appPool = PostgresTestDatabase.pool(ROLE, password, 4);
        JdbcTemplate appJdbc = new JdbcTemplate(appPool);
        ctx = JpaTestContext.create(appPool, new Class<?>[]{Contact.class, ContactEvent.class}, new Class<?>[]{ContactRepository.class, ContactEventRepository.class},
                c -> {
                    c.getBeanFactory().registerSingleton("jdbcTemplate", appJdbc);
                    c.getBeanFactory().registerSingleton("objectMapper", JsonMappers.legacy());
                    c.getBeanFactory().registerSingleton("userService", mock(UserService.class));
                    c.getBeanFactory().registerSingleton("extensionPointPublisher", mock(ExtensionPointPublisher.class));
                    c.getBeanFactory().registerSingleton("meterRegistry", METERS);
                    c.registerBean(ContactServiceImpl.class, () -> new ContactServiceImpl(
                            c.getBean(ContactRepository.class), null, null, mock(RecordingService.class),
                            mock(EmailMessageService.class), mock(QueueService.class), mock(CustomerService.class),
                            mock(CampaignService.class), mock(CustomDispositionService.class),
                            mock(ContactEventService.class), mock(TelephonyAdapter.class),
                            mock(TelephonyEventPublisher.class), JsonMappers.legacy(), mock(RabbitTemplate.class),
                            mock(ReleaseExclusionStore.class),
                            c.getBeanProvider(io.micrometer.core.instrument.MeterRegistry.class), null, null));
                });
        contactService = ctx.getBean(ContactService.class);
        contactRepository = ctx.getBean(ContactRepository.class);
        eventRepository = ctx.getBean(ContactEventRepository.class);
        executor = Executors.newCachedThreadPool();
    }

    @AfterAll
    static void stop() {
        executor.shutdownNow();
        JpaTestContext.close(ctx);
        appPool.close();
        superPool.close();
    }

    @BeforeEach
    void setUp() {
        tenant = PostgresTestDatabase.insertTenant(jdbc, TENANT_NAME + UUID.randomUUID());
        TenantContext.setTenantId(tenant);
        // generous: the first insert after the start of the context (Hibernate warm-up) can take seconds
        ReflectionTestUtils.setField((Object) AopTestUtils.getUltimateTargetObject(contactRepository), "callSidLockTimeoutMs", 60_000L);
    }

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
        PostgresTestDatabase.purgeContactsOfTenantsNamed(jdbc, TENANT_NAME + "%");
        jdbc.update("DELETE FROM audit_log WHERE tenant_id = ?", tenant);
    }

    @Test
    @DisplayName("ponowione zadanie dla tego samego CallSid: ten sam kontakt, jeden wiersz, created=false")
    void repeatReusesTheContact() {
        ContactService.CallContact first = contactService.createContactForCall(request("CA317a"), tenant, true, "CA317a");
        ContactService.CallContact retry = contactService.createContactForCall(request("CA317a"), tenant, true, "CA317a");

        assertThat(first.created()).isTrue();
        assertThat(retry.created()).isFalse();
        assertThat(retry.contact().contactId()).isEqualTo(first.contact().contactId());
        assertThat(count("CA317a")).isEqualTo(1);
    }

    @Test
    @DisplayName("rozne CallSid od tego samego numeru: osobne kontakty")
    void differentCallSidsGetSeparateContacts() {
        UUID a = contactService.createContactForCall(request("CA317b1"), tenant, false, "CA317b1").contact().contactId();
        UUID b = contactService.createContactForCall(request("CA317b2"), tenant, false, "CA317b2").contact().contactId();

        assertThat(a).isNotEqualTo(b);
        assertThat(count("CA317b1")).isEqualTo(1);
        assertThat(count("CA317b2")).isEqualTo(1);
    }

    @Test
    @DisplayName("rownolegle duplikaty tego samego CallSid: dokladnie jeden kontakt, wszyscy dostaja jego id")
    void parallelDuplicatesCreateOneContact() throws Exception {
        int threads = 8;
        CountDownLatch go = new CountDownLatch(1);
        List<Future<ContactService.CallContact>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(executor.submit(() -> {
                TenantContext.setTenantId(tenant);
                try {
                    go.await();
                    return contactService.createContactForCall(request("CA317p"), tenant, true, "CA317p");
                } finally {
                    TenantContext.clear();
                }
            }));
        }
        go.countDown();

        List<UUID> ids = new ArrayList<>();
        int created = 0;
        for (Future<ContactService.CallContact> f : results) {
            ContactService.CallContact r = f.get(30, TimeUnit.SECONDS);
            ids.add(r.contact().contactId());
            created += r.created() ? 1 : 0;
        }
        assertThat(count("CA317p")).isEqualTo(1);
        assertThat(created).isEqualTo(1);
        assertThat(ids).containsOnly(ids.getFirst());
    }

    @Test
    @DisplayName("ten sam CallSid w innym tenancie: osobny kontakt (klucz zawiera tenanta)")
    void sameCallSidInAnotherTenantIsSeparate() {
        UUID other = PostgresTestDatabase.insertTenant(jdbc, TENANT_NAME + UUID.randomUUID());
        UUID mine = contactService.createContactForCall(request("CA317t"), tenant, false, "CA317t").contact().contactId();
        TenantContext.setTenantId(other);
        UUID theirs = contactService.createContactForCall(request("CA317t"), other, false, "CA317t").contact().contactId();

        assertThat(theirs).isNotEqualTo(mine);
    }

    @Test
    @DisplayName("brak CallSid: nie da sie zdeduplikowac, kazde wywolanie tworzy kontakt")
    void blankCallSidAlwaysCreates() {
        ContactService.CallContact a = contactService.createContactForCall(request(null), tenant, false, null);
        ContactService.CallContact b = contactService.createContactForCall(request(null), tenant, false, null);

        assertThat(a.created()).isTrue();
        assertThat(b.created()).isTrue();
        assertThat(a.contact().contactId()).isNotEqualTo(b.contact().contactId());
    }

    @Test
    @DisplayName("blokada przetrzymywana przez inna transakcje: po lock_timeout wyjatek (webhook przechodzi w tryb degraded), potem dziala")
    void heldLockTimesOut() throws Exception {
        Object target = AopTestUtils.getUltimateTargetObject(contactRepository);
        ReflectionTestUtils.setField(target, "callSidLockTimeoutMs", 300L);
        try (Connection holder = superPool.getConnection()) {
            holder.setAutoCommit(false);
            try (var st = holder.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))")) {
                st.setString(1, "contact_call_sid:" + tenant + ":CA317lock");
                st.execute();
            }
            long started = System.nanoTime();
            assertThatThrownBy(() -> contactService.createContactForCall(
                    request("CA317lock"), tenant, false, "CA317lock"))
                    .hasStackTraceContaining("lock timeout");
            assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(5_000);
            assertThat(count("CA317lock")).isZero();
            holder.rollback();
        } finally {
            ReflectionTestUtils.setField(target, "callSidLockTimeoutMs", 60_000L);
        }

        assertThat(contactService.createContactForCall(request("CA317lock"), tenant, false, "CA317lock")
                .created()).isTrue();
    }

    @Test
    @DisplayName("zapytanie o kontakt po CallSid uzywa indeksu idx_contact_tenant_sip_call_id (bez Seq Scan)")
    void lookupUsesTheIndex() throws Exception {
        contactService.createContactForCall(request("CA317ix"), tenant, false, "CA317ix");
        try (Connection con = superPool.getConnection()) {
            con.setAutoCommit(false);
            try (var st = con.createStatement()) {
                st.execute("SET LOCAL enable_seqscan = off");
                for (String extra : new String[]{"", "AND started_at >= now() - interval '24 hours'"}) {
                    StringBuilder plan = new StringBuilder();
                    try (var rs = st.executeQuery("EXPLAIN SELECT contact_id FROM contact "
                            + "WHERE channel_metadata->>'sip_call_id' = 'CA317ix' "
                            + "AND tenant_id = CAST('" + tenant + "' AS uuid) " + extra)) {
                        while (rs.next()) {
                            plan.append(rs.getString(1)).append('\n');
                        }
                    }
                    assertThat(plan.toString()).contains("sip_call_id").doesNotContain("Seq Scan");
                }
            } finally {
                con.rollback();
            }
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_indexes WHERE indexname = 'idx_contact_tenant_sip_call_id'",
                Integer.class)).isEqualTo(1);
    }

    @Test
    @DisplayName("etap QUEUE: powtorzone otwarcie nie dubluje wiersza, rownolegle tez; po zamknieciu mozna otworzyc ponownie")
    void queueStageOpenedOnce() throws Exception {
        UUID contact = contactService.createContactForCall(request("CA317q"), tenant, false, "CA317q")
                .contact().contactId();
        assertThat(eventRepository.saveIfNoneOpen(queueEvent(contact))).isTrue();
        assertThat(eventRepository.saveIfNoneOpen(queueEvent(contact))).isFalse();
        assertThat(openQueueStages(contact)).isEqualTo(1);

        UUID parallel = contactService.createContactForCall(request("CA317q2"), tenant, false, "CA317q2")
                .contact().contactId();
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            results.add(executor.submit(() -> {
                TenantContext.setTenantId(tenant);
                try {
                    go.await();
                    return eventRepository.saveIfNoneOpen(queueEvent(parallel));
                } finally {
                    TenantContext.clear();
                }
            }));
        }
        go.countDown();
        int written = 0;
        for (Future<Boolean> f : results) {
            written += f.get(30, TimeUnit.SECONDS) ? 1 : 0;
        }
        assertThat(written).isEqualTo(1);
        assertThat(openQueueStages(parallel)).isEqualTo(1);

        eventRepository.closeLastOpen(contact, tenant, "QUEUE", Instant.now());
        assertThat(eventRepository.saveIfNoneOpen(queueEvent(contact))).isTrue();
    }

    @Test
    @DisplayName("etap IVR: rownolegle zastapienia zostawiaja dokladnie jeden otwarty etap")
    void ivrStageReplacedAtomically() throws Exception {
        UUID contact = contactService.createContactForCall(request("CA317ivr"), tenant, true, "CA317ivr")
                .contact().contactId();
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> results = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            results.add(executor.submit(() -> {
                TenantContext.setTenantId(tenant);
                try {
                    go.await();
                    eventRepository.replaceOpen(ContactEvent.builder().eventId(UUID.randomUUID()).contactId(contact)
                            .tenantId(tenant).stage("IVR").startedAt(Instant.now()).metadata(new HashMap<>()).build());
                    return null;
                } finally {
                    TenantContext.clear();
                }
            }));
        }
        go.countDown();
        for (Future<?> f : results) {
            f.get(30, TimeUnit.SECONDS);
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM contact_event WHERE contact_id = ? AND stage = 'IVR' "
                + "AND ended_at IS NULL", Integer.class, contact)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM contact_event WHERE contact_id = ? AND stage = 'IVR'",
                Integer.class, contact)).isEqualTo(6);
    }

    @Test
    @DisplayName("inny tenant w TenantContext: saveIfNoneOpen i replaceOpen rzucaja CrossTenantAccessException, nic nie zapisane")
    void foreignTenantContextIsRejectedBeforeAnyWrite() {
        UUID contact = contactService.createContactForCall(request("CA317x"), tenant, true, "CA317x")
                .contact().contactId();
        UUID other = PostgresTestDatabase.insertTenant(jdbc, TENANT_NAME + UUID.randomUUID());
        TenantContext.setTenantId(other);

        assertThatThrownBy(() -> eventRepository.saveIfNoneOpen(queueEvent(contact)))
                .isInstanceOf(com.contactcenter.domain.exception.CrossTenantAccessException.class);
        assertThatThrownBy(() -> eventRepository.replaceOpen(ContactEvent.builder().eventId(UUID.randomUUID())
                .contactId(contact).tenantId(tenant).stage("IVR").startedAt(Instant.now())
                .metadata(new HashMap<>()).build()))
                .isInstanceOf(com.contactcenter.domain.exception.CrossTenantAccessException.class);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM contact_event WHERE contact_id = ?", Integer.class,
                contact)).isZero();
    }

    private ContactEvent queueEvent(UUID contact) {
        return ContactEvent.builder().eventId(UUID.randomUUID()).contactId(contact).tenantId(tenant)
                .stage("QUEUE").startedAt(Instant.now()).metadata(new HashMap<>()).build();
    }

    private int openQueueStages(UUID contact) {
        return jdbc.queryForObject("SELECT count(*) FROM contact_event WHERE contact_id = ? AND stage = 'QUEUE' "
                + "AND ended_at IS NULL", Integer.class, contact);
    }

    private CreateContactRequest request(String callSid) {
        HashMap<String, Object> metadata = new HashMap<>();
        metadata.put("sip_call_id", callSid);
        return new CreateContactRequest(null, null, null, null, "PHONE", "INBOUND", CALLER, null, metadata, null);
    }

    private int count(String callSid) {
        return jdbc.queryForObject("SELECT count(*) FROM contact WHERE tenant_id = ? "
                + "AND channel_metadata->>'sip_call_id' = ?", Integer.class, tenant, callSid);
    }
}
