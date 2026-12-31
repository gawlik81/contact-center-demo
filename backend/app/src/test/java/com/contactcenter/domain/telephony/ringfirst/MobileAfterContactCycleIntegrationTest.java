package com.contactcenter.domain.telephony.ringfirst;

import com.contactcenter.api.user.dto.AgentStatusChangedEvent;
import com.contactcenter.api.user.dto.UpdateStatusRequest;
import com.contactcenter.domain.aftercontact.InMemoryAfterContactReturnQueue;
import com.contactcenter.domain.aftercontact.MobileAfterContactMetrics;
import com.contactcenter.domain.aftercontact.MobileAfterContactService;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.customer.CliLookupService;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddress;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddressResolver;
import com.contactcenter.domain.mobiledevice.AgentVoiceEndpointService;
import com.contactcenter.domain.mobiledevice.MobileDeviceService;
import com.contactcenter.domain.mobiledevice.VoiceEndpoint;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.telephony.MockTelephonyAdapter;
import com.contactcenter.domain.telephony.TelephonyEventPublisher;
import com.contactcenter.domain.telephony.ringfirst.RingFirstService.Decision;
import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.AppUser;
import com.contactcenter.domain.user.AppUser.UserStatus;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.domain.user.UserServiceTestSupport;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.MutableClock;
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
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BE-359: the whole mobile cycle on a REAL PostgreSQL (Testcontainers + Flyway V176) and the real
 * {@link UserService}, {@link RingFirstServiceImpl} and {@link MobileAfterContactService}, on
 * {@link MockTelephonyAdapter}: ring -> answer (BUSY once) -> hangup (AFTER_CONTACT once) -> the tenant's ACW time ->
 * AVAILABLE once. Every {@code agent.status.changed} the service publishes is captured, so "exactly one event per
 * transition" is asserted on the wire, not on a mock.
 */
@DisplayName("Pełny cykl agenta mobilnego: dzwonek -> BUSY -> AFTER_CONTACT -> AVAILABLE (BE-359)")
class MobileAfterContactCycleIntegrationTest {

    private static final String CUSTOMER_NUMBER = "+15550100123";
    private static final String MOBILE_IDENTITY_PREFIX = "agent_";

    private static HikariDataSource pool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static UserService userService;
    private static final List<AgentStatusChangedEvent> published = new ArrayList<>();
    @SuppressWarnings("unchecked")
    private static final ValueOperations<String, Object> redisValueOps = mock(ValueOperations.class);

    @org.springframework.context.annotation.Configuration
    static class NoOpConfig {
    }

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-28T10:00:00Z"));
    private final InMemoryAfterContactReturnQueue queue = new InMemoryAfterContactReturnQueue();
    private final ContactService contactService = mock(ContactService.class);
    private final AgentVoiceAddressResolver resolver = mock(AgentVoiceAddressResolver.class);
    private final MobileDeviceService devices = mock(MobileDeviceService.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private UUID tenantId;
    private UUID agentId;
    private MockTelephonyAdapter adapter;
    private RingFirstServiceImpl ringFirst;
    private MobileAfterContactService afterContact;
    private CallSession customerCall;
    private UUID contactId;

    @BeforeAll
    @SuppressWarnings("unchecked")
    static void startContext() {
        pool = PostgresTestDatabase.superuserPool(4);
        jdbc = new JdbcTemplate(pool);
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        doAnswer(inv -> {
            if (inv.getArgument(2) instanceof AgentStatusChangedEvent e) {
                published.add(e);
            }
            return null;
        }).when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class));
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        when(redis.opsForValue()).thenReturn(redisValueOps);
        ctx = JpaTestContext.create(pool, new Class<?>[]{AppUser.class}, new Class<?>[]{NoOpConfig.class},
                c -> UserServiceTestSupport.registerUserService(c, rabbit, redis, mock(ContactService.class),
                        e -> { }));
        userService = ctx.getBean(UserService.class);
    }

    @AfterAll
    static void stopContext() {
        JpaTestContext.close(ctx);
        pool.close();
    }

    @BeforeEach
    void setUp() {
        published.clear();
        tenantId = PostgresTestDatabase.insertTenant(jdbc, "Tenant BE-359 " + UUID.randomUUID());
        agentId = UUID.randomUUID();
        insertAgent("AVAILABLE");
        TenantContext.setTenantId(tenantId); // the webhook controller sets it in production

        when(devices.mobileAfterContactSeconds(tenantId)).thenAnswer(inv -> jdbc.queryForObject(
                "SELECT mobile_after_contact_seconds FROM tenant WHERE tenant_id = ?", Integer.class, tenantId));
        afterContact = new MobileAfterContactService(queue, userService, devices,
                new MobileAfterContactMetrics(meters), clock);
        adapter = new MockTelephonyAdapter(mock(TelephonyEventPublisher.class), contactService,
                mock(CustomerService.class), mock(CliLookupService.class));
        ringFirst = new RingFirstServiceImpl(new InMemoryAgentLegStore(), adapter, resolver, devices,
                mock(AgentVoiceEndpointService.class), mock(TenantStatusGate.class), contactService, userService,
                event -> {
                    // the Spring event the coordinator publishes reaches the listener, as @EventListener does
                    if (event instanceof AgentLegEndedEvent ended) {
                        afterContact.onAgentLegEnded(ended);
                    }
                }, new RingFirstProperties(), mock(com.contactcenter.domain.routing.ReleaseExclusionStore.class),
                new RingFirstMetrics(meters), clock);
        ringFirst.setAnswerClaims(mock(com.contactcenter.domain.telephony.AgentAnswerClaims.class));
        adapter.setRingFirstService(ringFirst);
        when(devices.mobileRingTimeoutSeconds(tenantId)).thenReturn(30);
        when(resolver.resolve(tenantId, agentId)).thenReturn(Optional.of(
                new AgentVoiceAddress(agentId, VoiceEndpoint.MOBILE,
                        MOBILE_IDENTITY_PREFIX + agentId.toString().replace("-", "") + "_89abcdef")));
        customerCall = adapter.simulateIncomingCall(tenantId, CUSTOMER_NUMBER, "+15550100999", null);
        contactId = customerCall.getContactId();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private void insertAgent(String status) {
        jdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash, status) "
                        + "VALUES (?, ?, 'AGENT', ?, ?, ?)",
                agentId, tenantId, "be359-" + agentId + "@test.local", "h".repeat(60), status);
    }

    private String dbStatus() {
        return jdbc.queryForObject("SELECT status FROM app_user WHERE user_id = ?", String.class, agentId);
    }

    private void setAcw(int seconds) {
        jdbc.update("UPDATE tenant SET mobile_after_contact_seconds = ? WHERE tenant_id = ?", seconds, tenantId);
    }

    private String legSid() {
        return adapter.startedAgentLegs().get(0).legSid();
    }

    private void agentAnswers() {
        assertThat(ringFirst.onContactAssigned(tenantId, contactId, agentId, "PHONE", "Sprzedaż", CUSTOMER_NUMBER))
                .isEqualTo(Decision.DIALING);
        adapter.simulateAgentLegStatus(legSid(), "initiated", 0L, null);
        adapter.simulateAgentLegStatus(legSid(), "ringing", 1L, null);
        adapter.simulateAgentLegStatus(legSid(), "in-progress", 2L, null);
    }

    /** The customer hangs up: the mock ends the call and asks ring-first to end the leg; the provider confirms. */
    private void customerHangsUpAndLegCompletes() {
        adapter.hangupCall(customerCall.getCallId());
        adapter.simulateAgentLegStatus(legSid(), "completed", 9L, 200);
    }

    private List<String> transitions() {
        return published.stream().map(e -> e.oldStatus() + "->" + e.newStatus()).toList();
    }

    @Test
    @DisplayName("domyślny czas ACW tenanta = 30 s (V176); cały cykl: po jednym evencie na przejście")
    void fullCycleWithTheDefaultAcwTime() {
        agentAnswers();
        assertThat(dbStatus()).isEqualTo("BUSY");
        assertThat(transitions()).containsExactly("AVAILABLE->BUSY");

        customerHangsUpAndLegCompletes();

        assertThat(dbStatus()).isEqualTo("AFTER_CONTACT");
        assertThat(transitions()).containsExactly("AVAILABLE->BUSY", "BUSY->AFTER_CONTACT");
        assertThat(queue.all()).singleElement().satisfies(e ->
                assertThat(e.dueAt()).isEqualTo(e.since().plusSeconds(30)));

        // not yet
        clock.advance(Duration.ofSeconds(29));
        assertThat(afterContact.returnDue(100)).isZero();
        assertThat(dbStatus()).isEqualTo("AFTER_CONTACT");

        // ACW elapsed
        clock.advance(Duration.ofSeconds(2));
        assertThat(afterContact.returnDue(100)).isEqualTo(1);

        assertThat(dbStatus()).isEqualTo("AVAILABLE");
        assertThat(transitions()).containsExactly("AVAILABLE->BUSY", "BUSY->AFTER_CONTACT",
                "AFTER_CONTACT->AVAILABLE");
        // idempotent: a second pass (or another instance) changes nothing and publishes nothing
        assertThat(afterContact.returnDue(100)).isZero();
        assertThat(published).hasSize(3);
        assertThat(TenantContext.getTenantIdOrNull()).as("the job leaves no context behind").isEqualTo(tenantId);
    }

    @Test
    @DisplayName("czas ACW per tenant (120 s) jest respektowany")
    void tenantAcwTimeIsHonoured() {
        setAcw(120);
        agentAnswers();
        customerHangsUpAndLegCompletes();

        clock.advance(Duration.ofSeconds(100));
        assertThat(afterContact.returnDue(100)).isZero();
        clock.advance(Duration.ofSeconds(21));
        assertThat(afterContact.returnDue(100)).isEqualTo(1);
        assertThat(dbStatus()).isEqualTo("AVAILABLE");
    }

    @Test
    @DisplayName("czas ACW 0: BUSY -> AVAILABLE od razu, jeden event, bez AFTER_CONTACT i bez wpisu w kolejce")
    void zeroSecondsSkipsAfterContact() {
        setAcw(0);
        agentAnswers();

        customerHangsUpAndLegCompletes();

        assertThat(dbStatus()).isEqualTo("AVAILABLE");
        assertThat(transitions()).containsExactly("AVAILABLE->BUSY", "BUSY->AVAILABLE");
        assertThat(queue.all()).isEmpty();
    }

    @Test
    @DisplayName("agent kończy rozmowę na telefonie (completed od nogi, bez rozłączenia klienta): też AFTER_CONTACT, raz")
    void agentHangsUpOnThePhone() {
        agentAnswers();

        adapter.simulateAgentLegStatus(legSid(), "completed", 9L, 200);
        adapter.simulateAgentLegStatus(legSid(), "completed", 10L, 200); // a duplicate callback

        assertThat(dbStatus()).isEqualTo("AFTER_CONTACT");
        assertThat(transitions()).containsExactly("AVAILABLE->BUSY", "BUSY->AFTER_CONTACT");
        assertThat(queue.all()).hasSize(1);
    }

    @Test
    @DisplayName("ręczna zmiana w trakcie ACW anuluje powrót: AVAILABLE, potem nowy AFTER_CONTACT nie jest ruszany starym wpisem")
    void manualChangeDuringAcwCancelsTheReturn() {
        agentAnswers();
        customerHangsUpAndLegCompletes();
        AppUser.UserStatus before = UserStatus.AFTER_CONTACT;
        assertThat(dbStatus()).isEqualTo(before.name());

        // the agent comes back by hand, then (later) enters AFTER_CONTACT again by hand
        clock.advance(Duration.ofSeconds(5));
        userService.updateStatus(agentId, new UpdateStatusRequest(UserStatus.AVAILABLE), tenantId);
        jdbc.update("UPDATE app_user SET status = 'AFTER_CONTACT', status_changed_at = status_changed_at + interval '1 second' "
                + "WHERE user_id = ?", agentId);
        int eventsBefore = published.size();

        clock.advance(Duration.ofSeconds(60));
        assertThat(afterContact.returnDue(100)).as("the stale entry must not win").isZero();

        assertThat(dbStatus()).isEqualTo("AFTER_CONTACT");
        assertThat(published).hasSize(eventsBefore);
        assertThat(queue.all()).isEmpty();
    }

    @Test
    @DisplayName("BREAK ustawiony w trakcie ACW (ręcznie lub z planowanej przerwy) zostaje; powrót nie nadpisuje")
    void breakDuringAcwIsKept() {
        agentAnswers();
        customerHangsUpAndLegCompletes();
        userService.updateStatus(agentId, new UpdateStatusRequest(UserStatus.BREAK), tenantId);
        int eventsBefore = published.size();

        clock.advance(Duration.ofSeconds(60));
        assertThat(afterContact.returnDue(100)).isZero();

        assertThat(dbStatus()).isEqualTo("BREAK");
        assertThat(published).hasSize(eventsBefore);
    }

    @Test
    @DisplayName("OFFLINE w trakcie ACW (np. sweeper obecności) zostaje")
    void offlineDuringAcwIsKept() {
        agentAnswers();
        customerHangsUpAndLegCompletes();
        userService.markOfflineOnPresenceTimeout(agentId, tenantId, UserStatus.AFTER_CONTACT);

        clock.advance(Duration.ofSeconds(60));
        assertThat(afterContact.returnDue(100)).isZero();

        assertThat(dbStatus()).isEqualTo("OFFLINE");
    }

    @Test
    @DisplayName("BREAK ustawiony w trakcie rozmowy (planowana przerwa): koniec rozmowy go nie nadpisuje, bez eventu i wpisu")
    void breakDuringTheCallIsNotOverriddenAtTheEnd() {
        agentAnswers();
        userService.updateStatus(agentId, new UpdateStatusRequest(UserStatus.BREAK), tenantId);
        int eventsBefore = published.size();

        customerHangsUpAndLegCompletes();

        assertThat(dbStatus()).isEqualTo("BREAK");
        assertThat(published).hasSize(eventsBefore);
        assertThat(queue.all()).isEmpty();
    }

    @Test
    @DisplayName("agent WEB bez zmian: brak nogi, brak statusów od serwera, brak wpisów (przeglądarka ustawia statusy sama)")
    void webAgentIsUnchanged() {
        when(resolver.resolve(tenantId, agentId)).thenReturn(Optional.of(AgentVoiceAddressResolver.webAddress(agentId)));

        assertThat(ringFirst.onContactAssigned(tenantId, contactId, agentId, "PHONE", "Sprzedaż", CUSTOMER_NUMBER))
                .isEqualTo(Decision.NOT_APPLICABLE);
        adapter.hangupCall(customerCall.getCallId());

        assertThat(adapter.startedAgentLegs()).isEmpty();
        assertThat(dbStatus()).isEqualTo("AVAILABLE");
        assertThat(published).isEmpty();
        assertThat(queue.all()).isEmpty();

        // a campaign call dialled to the browser leaves no phone mark either
        afterContact.recordCallLeg(tenantId, agentId, "CA-web", false);
        afterContact.onAfterContactStarted(tenantId, agentId, "CA-web", clock.instant());
        assertThat(queue.all()).isEmpty();
    }

    @Test
    @DisplayName("połączenie wychodzące (kampania) na telefon agenta: AFTER_CONTACT od dialera dostaje automatyczny powrót")
    void outboundCallOnThePhoneGetsTheAutomaticReturn() {
        jdbc.update("UPDATE app_user SET status = 'BUSY', status_changed_at = now() WHERE user_id = ?", agentId);
        // what DialerCallbackHandlerImpl.cleanupRedisKeys does at the end of a campaign call (native UPDATE)
        afterContact.recordCallLeg(tenantId, agentId, "CA-campaign", true);
        Instant since = jdbc.queryForObject("""
                UPDATE app_user SET status = 'AFTER_CONTACT', status_changed_at = date_trunc('milliseconds', now())
                WHERE user_id = ? RETURNING status_changed_at""", java.sql.Timestamp.class, agentId).toInstant();
        afterContact.onAfterContactStarted(tenantId, agentId, "CA-campaign", since);

        assertThat(queue.all()).singleElement().satisfies(e -> assertThat(e.since()).isEqualTo(since));
        // `since` is the database's real time, not the test clock's: anchor the clock on it, past the 30 s ACW
        clock.set(since.plusSeconds(31));
        assertThat(afterContact.returnDue(100)).isEqualTo(1);

        assertThat(dbStatus()).isEqualTo("AVAILABLE");
        assertThat(transitions()).containsExactly("AFTER_CONTACT->AVAILABLE");
    }

    @Test
    @DisplayName("po odebraniu BUSY jest ustawiany dokładnie raz (ring-first); odtworzony callback in-progress nie dubluje eventu")
    void busyOnAnswerIsPublishedOnce() {
        agentAnswers();
        adapter.simulateAgentLegStatus(legSid(), "in-progress", 5L, null); // a late duplicate

        assertThat(transitions()).containsExactly("AVAILABLE->BUSY");
    }

    @Test
    @DisplayName("domniemane odebranie na już zakończonej nodze (completed 200 bez in-progress): bez BUSY, więc bez AFTER_CONTACT")
    void impliedAnswerOnAnEndedLegNeverBecomesBusyAndSoNeverAfterContact() {
        assertThat(ringFirst.onContactAssigned(tenantId, contactId, agentId, "PHONE", "Sprzedaż", CUSTOMER_NUMBER))
                .isEqualTo(Decision.DIALING);
        adapter.simulateAgentLegStatus(legSid(), "initiated", 0L, null);
        adapter.simulateAgentLegStatus(legSid(), "completed", 3L, 200);

        assertThat(dbStatus()).isEqualTo("AVAILABLE");
        assertThat(published).isEmpty();
        assertThat(queue.all()).isEmpty();
    }
}
