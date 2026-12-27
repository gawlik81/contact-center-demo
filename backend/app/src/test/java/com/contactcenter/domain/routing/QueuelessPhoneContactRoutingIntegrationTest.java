package com.contactcenter.domain.routing;

import com.contactcenter.api.user.dto.AgentStatusChangedEvent;
import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.contact.ContactRepositoryTestBridge;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.contact.QueuedContactView;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.queue.QueueAssignmentService;
import com.contactcenter.domain.queue.QueueService;
import com.contactcenter.domain.social.SocialDefaultQueueResolver;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.domain.user.AppUser.UserStatus;
import com.contactcenter.domain.websocket.WebSocketEventBroadcaster;
import com.contactcenter.infrastructure.lock.LockSkipMetrics;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.NoOpLockProvider;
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
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BE-231 on a real database: an inbound PHONE contact is stored {@code QUEUED} without {@code queue_id} (the IVR sets
 * the queue later). Owner decision: {@code findQueuedContacts} excludes such contacts in SQL, so the routing pass never
 * marks them ERROR (any age) nor lets them occupy LIMIT slots; once the IVR assigns a queue they are routable, and the
 * 30 min stale-contact cleanup abandons real orphans.
 */
@DisplayName("Kontakt PHONE QUEUED bez queue_id w przebiegu routingu - prawdziwa baza (BE-231)")
class QueuelessPhoneContactRoutingIntegrationTest {

    private static HikariDataSource pool;
    private static JdbcTemplate jdbc;
    private static ContactRepositoryTestBridge repository;

    private UUID tenantId;
    private RoutingServiceImpl routing;

    @BeforeAll
    static void startContext() {
        pool = PostgresTestDatabase.superuserPool(5);
        jdbc = new JdbcTemplate(pool);
        repository = new ContactRepositoryTestBridge(pool, jdbc);
    }

    @AfterAll
    static void stopContext() {
        repository.close();
        pool.close();
    }

    @BeforeEach
    void setUp() {
        tenantId = PostgresTestDatabase.insertTenant(jdbc, "Tenant BE-231 " + UUID.randomUUID());
        TenantContext.setTenantId(tenantId);

        // ContactService mock delegating the two calls the queue-less path uses to the REAL repository
        ContactService contactService = mock(ContactService.class);
        when(contactService.findQueuedContacts(any(UUID.class))).thenAnswer(inv -> repository.findQueuedContacts(inv.getArgument(0)));
        when(contactService.markQueuedContactWithoutQueueAsError(any(Contact.class), any(Instant.class)))
                .thenAnswer(inv -> {
                    Contact c = inv.getArgument(0);
                    return repository.markErrorIfQueuedWithoutQueue(c, inv.getArgument(1)) > 0;
                });
        routing = new RoutingServiceImpl((request, voiceLoad) -> Optional.empty(), mock(QueueService.class),
                mock(CustomerService.class), mock(RabbitTemplate.class), mock(QueueAssignmentService.class),
                mock(UserService.class), mock(WebSocketEventBroadcaster.class), contactService,
                mock(ContactEventService.class), mock(SocialDefaultQueueResolver.class),
                mock(ReleaseExclusionStore.class),
                new RoutingQueueLock(NoOpLockProvider.executor(),
                        new LockSkipMetrics(new SimpleMeterRegistry()), 0, 50, 60_000));
        routing.setRingFirstService(org.mockito.Mockito.mock(com.contactcenter.domain.telephony.ringfirst.RingFirstService.class));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        PostgresTestDatabase.purgeContactsOfTenantsNamed(jdbc, "Tenant BE-231 %");
    }

    private Contact insertQueuelessPhone(Instant queuedAt) {
        Contact contact = Contact.builder().contactId(UUID.randomUUID()).tenantId(tenantId).queueId(null)
                .channel("PHONE").direction("INBOUND").status("QUEUED").remoteAddress("+48500100200")
                .queuedAt(queuedAt).startedAt(queuedAt).createdAt(queuedAt).updatedAt(queuedAt).build();
        repository.insert(contact);
        return contact;
    }

    private String status(UUID contactId) {
        return jdbc.queryForObject("SELECT status FROM contact WHERE contact_id = ?", String.class, contactId);
    }

    private void runRoutingPass() {
        routing.onAgentStatusChanged(AgentStatusChangedEvent.of(
                UUID.randomUUID(), tenantId, UserStatus.BREAK, UserStatus.AVAILABLE, null));
        TenantContext.setTenantId(tenantId); // the pass clears the context in finally
    }

    private UUID insertQueue() {
        UUID queueId = UUID.randomUUID();
        jdbc.update("INSERT INTO queue (queue_id, tenant_id, name, routing_strategy) "
                + "VALUES (?, ?, 'Q BE-231', CAST('FIRST_AVAILABLE' AS routing_strategy))", queueId, tenantId);
        return queueId;
    }

    private Contact insertPhone(UUID queueId, Instant queuedAt) {
        Contact contact = Contact.builder().contactId(UUID.randomUUID()).tenantId(tenantId).queueId(queueId)
                .channel("PHONE").direction("INBOUND").status("QUEUED").remoteAddress("+48500100200")
                .queuedAt(queuedAt).startedAt(queuedAt).createdAt(queuedAt).updatedAt(queuedAt).build();
        repository.insert(contact);
        return contact;
    }

    @Test
    @DisplayName("findQueuedContacts nie zwraca PHONE QUEUED bez queue_id (w SQL), zwraca z kolejka")
    void queuelessPhoneContactIsExcludedFromRoutingPass() {
        Contact queueless = insertQueuelessPhone(Instant.now());
        Contact queued = insertPhone(insertQueue(), Instant.now());

        assertThat(repository.findQueuedContacts(tenantId)).extracting(Contact::getContactId)
                .contains(queued.getContactId()).doesNotContain(queueless.getContactId());
    }

    @Test
    @DisplayName("regresja LIMIT 50: >50 mlodych PHONE bez kolejki nie wypieraja starszego kontaktu z kolejka")
    void queuelessRowsDoNotOccupyLimitSlots() {
        UUID queueId = insertQueue();
        Contact older = insertPhone(queueId, Instant.now().minusSeconds(300));
        // kontakty bez kolejki o WCZESNIEJSZYM queued_at niz kontakt z kolejka zajelyby wszystkie 50 miejsc
        for (int i = 0; i < 60; i++) {
            insertQueuelessPhone(Instant.now().minusSeconds(400));
        }

        List<Contact> pass = repository.findQueuedContacts(tenantId);

        assertThat(pass).extracting(Contact::getContactId).contains(older.getContactId());
        assertThat(pass).allMatch(c -> c.getQueueId() != null);
    }

    private Contact insertAsyncQueueless(String channel, Instant queuedAt) {
        Contact contact = Contact.builder().contactId(UUID.randomUUID()).tenantId(tenantId).queueId(null)
                .channel(channel).direction("INBOUND").status("QUEUED").remoteAddress("x@example.com")
                .queuedAt(queuedAt).startedAt(queuedAt).createdAt(queuedAt).updatedAt(queuedAt).build();
        repository.insert(contact);
        return contact;
    }

    @Test
    @DisplayName("BE-269: widok agenta nie zwraca PHONE QUEUED bez kolejki i one nie zuzywaja LIMIT 50")
    void agentViewExcludesQueuelessPhoneAndTheyDoNotConsumeLimit() {
        UUID queueId = insertQueue();
        Contact queued = insertPhone(queueId, Instant.now().minusSeconds(100));
        for (int i = 0; i < 60; i++) {
            insertQueuelessPhone(Instant.now().minusSeconds(500));
        }

        List<QueuedContactView> view = repository.findQueuedContactsForAgentView(tenantId);

        assertThat(view).extracting(QueuedContactView::contactId).containsExactly(queued.getContactId());
        assertThat(view.get(0).queueName()).isEqualTo("Q BE-231");
    }

    @Test
    @DisplayName("BE-269: kanaly async (EMAIL, SOCIAL_*) bez kolejki pozostaja widoczne w widoku agenta (zachowanie bez zmian)")
    void agentViewKeepsQueuelessAsyncChannels() {
        Contact email = insertAsyncQueueless("EMAIL", Instant.now().minusSeconds(300));
        Contact social = insertAsyncQueueless("SOCIAL_FACEBOOK", Instant.now().minusSeconds(200));
        Contact phone = insertQueuelessPhone(Instant.now().minusSeconds(400));

        assertThat(repository.findQueuedContactsForAgentView(tenantId)).extracting(QueuedContactView::contactId)
                .containsExactly(email.getContactId(), social.getContactId())
                .doesNotContain(phone.getContactId());
    }

    /**
     * Note: {@code contact.channel} is NOT NULL (V007), so the legacy "NULL channel = PHONE" branch of
     * {@code routableQueuedPredicate} cannot be exercised on a real row.
     */
    @Test
    @DisplayName("BE-269 parytet: widok agenta i findQueuedContacts wybieraja ten sam zbior (>50 wierszy, bez innego tenanta i nie-QUEUED)")
    void agentViewAndRoutingSelectSameContacts() {
        UUID queueId = insertQueue();
        Instant base = Instant.now().minusSeconds(10_000);
        // 55 routable rows (> LIMIT 50): with queue, plus async without queue
        for (int i = 0; i < 40; i++) {
            insertPhone(queueId, base.plusSeconds(i));
        }
        for (int i = 0; i < 15; i++) {
            insertAsyncQueueless(i % 2 == 0 ? "EMAIL" : "SOCIAL_WHATSAPP", base.plusSeconds(100 + i));
        }
        // excluded from both queries: PHONE without queue, non-QUEUED status, another tenant
        insertQueuelessPhone(base.minusSeconds(500));
        Contact active = insertAsyncQueueless("EMAIL", base.minusSeconds(400));
        jdbc.update("UPDATE contact SET status = 'ACTIVE' WHERE contact_id = ?", active.getContactId());
        UUID otherTenant = PostgresTestDatabase.insertTenant(jdbc, "Tenant BE-231 other " + UUID.randomUUID());
        Contact foreign = Contact.builder().contactId(UUID.randomUUID()).tenantId(otherTenant).queueId(null)
                .channel("EMAIL").direction("INBOUND").status("QUEUED").remoteAddress("o@example.com")
                .queuedAt(base.minusSeconds(300)).startedAt(base).createdAt(base).updatedAt(base).build();
        TenantContext.setTenantId(otherTenant);
        repository.insert(foreign);
        TenantContext.setTenantId(tenantId);

        List<UUID> routing = repository.findQueuedContacts(tenantId).stream().map(Contact::getContactId).toList();
        List<UUID> view = repository.findQueuedContactsForAgentView(tenantId).stream()
                .map(QueuedContactView::contactId).toList();

        assertThat(routing).hasSize(50);
        assertThat(view).containsExactlyElementsOf(routing);
        assertThat(routing).doesNotContain(active.getContactId(), foreign.getContactId());
    }

    @Test
    @DisplayName("PHONE bez kolejki w KAZDYM wieku (5 s / 10 min / 31 min) nigdy nie konczy sie ERROR w przebiegu routingu")
    void queuelessPhoneContactIsNeverErroredByRoutingPass() {
        List<Contact> contacts = List.of(insertQueuelessPhone(Instant.now().minusSeconds(5)),
                insertQueuelessPhone(Instant.now().minusSeconds(600)),
                insertQueuelessPhone(Instant.now().minusSeconds(31 * 60)));

        runRoutingPass();

        for (Contact c : contacts) {
            assertThat(status(c.getContactId())).isEqualTo("QUEUED");
        }
    }

    @Test
    @DisplayName("kolejka nadana pozniej przez IVR (updateQueueId) -> kontakt staje sie routowalny w nastepnym przebiegu")
    void queueAssignedLaterByIvrMakesContactRoutable() {
        Contact contact = insertQueuelessPhone(Instant.now().minusSeconds(300));
        runRoutingPass();
        assertThat(repository.findQueuedContacts(tenantId)).extracting(Contact::getContactId)
                .doesNotContain(contact.getContactId());

        UUID queueId = insertQueue();
        assertThat(repository.updateQueueId(contact.getContactId(), tenantId, queueId)).isEqualTo(1);
        runRoutingPass();

        assertThat(status(contact.getContactId())).isEqualTo("QUEUED");
        assertThat(repository.findQueuedContacts(tenantId)).filteredOn(c -> c.getContactId().equals(contact.getContactId()))
                .singleElement().satisfies(c -> assertThat(c.getQueueId()).isEqualTo(queueId));
    }

    @Test
    @DisplayName("okno karencji jest krotsze niz 30 min timeout sprzatania - sprzatanie nadal porzuca kontakt bez kolejki")
    void staleCleanupStillAbandonsQueuelessPhoneContact() {
        Contact young = insertQueuelessPhone(Instant.now().minusSeconds(60));
        Contact old = insertQueuelessPhone(Instant.now().minusSeconds(31 * 60));

        List<Contact> stale = repository.findStaleQueuedContacts(tenantId, Instant.now().minusSeconds(30 * 60));

        assertThat(stale).extracting(Contact::getContactId)
                .contains(old.getContactId()).doesNotContain(young.getContactId());
        int abandoned = repository.abandonIfStillQueued(old, Instant.now());
        assertThat(abandoned).isEqualTo(1);
        assertThat(status(old.getContactId())).isEqualTo("ABANDONED");
        assertThat(status(young.getContactId())).isEqualTo("QUEUED");
    }
}
