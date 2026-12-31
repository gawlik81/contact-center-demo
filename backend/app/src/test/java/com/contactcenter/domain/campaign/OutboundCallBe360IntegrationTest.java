package com.contactcenter.domain.campaign;

import com.contactcenter.api.telephony.AgentCallController;
import com.contactcenter.api.telephony.dto.OutboundCallRequest;
import com.contactcenter.api.telephony.dto.OutboundCallResponse;
import com.contactcenter.domain.aftercontact.InMemoryAfterContactReturnQueue;
import com.contactcenter.domain.aftercontact.MobileAfterContactMetrics;
import com.contactcenter.domain.aftercontact.MobileAfterContactService;
import com.contactcenter.api.dialer.DialerController;
import com.contactcenter.api.dialer.dto.ManualCallRequest;
import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.customer.CliLookupService;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.exception.InvalidOperationException;
import com.contactcenter.domain.exception.ResourceNotFoundException;
import com.contactcenter.domain.idempotency.IdempotencyConflictException;
import com.contactcenter.domain.idempotency.IdempotencyKeyRepository;
import com.contactcenter.domain.idempotency.IdempotencyService;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddress;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddressResolver;
import com.contactcenter.domain.mobiledevice.AgentVoiceEndpointService;
import com.contactcenter.domain.mobiledevice.MobileDeviceService;
import com.contactcenter.domain.mobiledevice.VoiceEndpoint;
import com.contactcenter.domain.telephony.CallAccessGuard;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.telephony.MockTelephonyAdapter;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.telephony.TelephonyEventPublisher;
import com.contactcenter.domain.telephony.outbound.AgentLegFailedException;
import com.contactcenter.domain.telephony.outbound.OutboundCallService;
import com.contactcenter.domain.telephony.ringfirst.AgentLegEndMode;
import com.contactcenter.domain.telephony.ringfirst.AgentLegEndedEvent;
import com.contactcenter.domain.telephony.ringfirst.AgentLegException;
import com.contactcenter.domain.telephony.ringfirst.InMemoryStoreAccess;
import com.contactcenter.domain.telephony.ringfirst.RingFirstService;
import com.contactcenter.domain.telephony.ringfirst.RingFirstProperties;
import com.contactcenter.domain.tenant.TenantTwilioConfigService;
import com.contactcenter.domain.user.AppUser;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.domain.user.UserServiceTestSupport;
import com.contactcenter.infrastructure.config.TwilioProperties;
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
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BE-360: outbound ad hoc calls on a real PostgreSQL (role without BYPASSRLS): agent gate, contact reservation,
 * customerId, Idempotency-Key, the agent leg of a MOBILE agent. Telephony is {@link MockTelephonyAdapter}.
 */
@DisplayName("Polaczenie wychodzace: AgentGate, customerId, Idempotency-Key, noga intent=outbound (BE-360)")
class OutboundCallBe360IntegrationTest {

    private static final String APP_ROLE = "be360_outbound_app";
    private static final String NUMBER = "+48555010123";
    private static final String FROM = "+48555010999";

    private static HikariDataSource seedPool;
    private static HikariDataSource appPool;
    private static JdbcTemplate seed;
    private static AnnotationConfigApplicationContext ctx;
    private static AnnotationConfigApplicationContext userCtx;
    private static CampaignContactRepository gateRepository;
    private static UserService userService;

    @Configuration
    static class NoOpConfig {
    }

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-30T10:00:00Z"));
    private final InMemoryAfterContactReturnQueue queue = new InMemoryAfterContactReturnQueue();
    private final ContactService contactService = mock(ContactService.class);
    private final CustomerService customerService = mock(CustomerService.class);
    private final AgentVoiceAddressResolver resolver = mock(AgentVoiceAddressResolver.class);
    private final MobileDeviceService devices = mock(MobileDeviceService.class);
    private final TelephonyEventPublisher events = mock(TelephonyEventPublisher.class);
    private final RingFirstProperties ringFirstProperties = new RingFirstProperties();

    private UUID tenantId;
    private UUID agentId;
    private MockTelephonyAdapter adapter;
    private RingFirstService ringFirst;
    private MobileAfterContactService afterContact;
    private OutboundCallService service;
    private AgentCallController controller;
    private Runnable duringInsert = () -> { };

    @BeforeAll
    @SuppressWarnings("unchecked")
    static void start() throws ClassNotFoundException {
        seedPool = PostgresTestDatabase.superuserPool(3);
        seed = new JdbcTemplate(seedPool);
        String password = PostgresTestDatabase.createRestrictedLoginRole(seed, APP_ROLE);
        appPool = PostgresTestDatabase.pool(APP_ROLE, password, 6);
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        when(redis.opsForValue()).thenReturn(mock(ValueOperations.class));
        // the status transitions run as in MobileAfterContactCycleIntegrationTest (UserService relies on the role of the
        // deployment, which bypasses RLS); the outbound writes under test use the restricted role
        userCtx = JpaTestContext.create(seedPool, new Class<?>[]{AppUser.class}, new Class<?>[]{NoOpConfig.class},
                c -> UserServiceTestSupport.registerUserService(c, mock(RabbitTemplate.class), redis,
                        mock(ContactService.class), e -> { }));
        ctx = JpaTestContext.create(appPool, new Class<?>[]{Contact.class},
                new Class<?>[]{NoOpConfig.class, CampaignContactRepository.class, IdempotencyKeyRepository.class,
                        Class.forName("com.contactcenter.domain.contact.ContactRepository"),
                        Class.forName("com.contactcenter.domain.customer.CustomerRepository")},
                c -> {
                    c.registerBean(JdbcTemplate.class, () -> new JdbcTemplate(appPool));
                    c.registerBean(tools.jackson.databind.ObjectMapper.class,
                            () -> tools.jackson.databind.json.JsonMapper.builder().build());
                });
        gateRepository = ctx.getBean(CampaignContactRepository.class);
        ReflectionTestUtils.setField((Object) AopTestUtils.getUltimateTargetObject(gateRepository),
                "agentLockTimeoutMs", 20_000L);
        userService = userCtx.getBean(UserService.class);
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        JpaTestContext.close(userCtx);
        appPool.close();
        seedPool.close();
    }

    private static Object repo(String className) {
        try {
            return ctx.getBean(Class.forName(className));
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeEach
    void setUp() {
        tenantId = PostgresTestDatabase.insertTenant(seed, "BE-360 " + UUID.randomUUID());
        agentId = insertAgent();
        TenantContext.setTenantId(tenantId);
        TenantContext.setUserId(agentId);

        Object contacts = repo("com.contactcenter.domain.contact.ContactRepository");
        when(contactService.insertContact(any())).thenAnswer(inv -> {
            duringInsert.run();
            return tx().execute(s -> (Contact) ReflectionTestUtils.invokeMethod(contacts, "insert",
                    (Object) inv.getArgument(0)));
        });
        // no transaction and no RLS variable here: the repository method brings its own (restricted role)
        when(contactService.updateContactStatusIfNotTerminal(any(), any(), any(), any())).thenAnswer(inv ->
                (Boolean) ReflectionTestUtils.invokeMethod(contacts, "updateContactStatusIfNotTerminal",
                        inv.getArguments()));
        when(contactService.failOrphanedDialReservations(any(), any())).thenAnswer(inv ->
                tx().execute(s -> (Integer) ReflectionTestUtils.invokeMethod(contacts, "failOrphanedDialReservations",
                        inv.getArguments())));
        Object customers = repo("com.contactcenter.domain.customer.CustomerRepository");
        when(customerService.lockActiveForShare(any(), any())).thenAnswer(inv ->
                ReflectionTestUtils.invokeMethod(customers, "lockActiveForShare", inv.getArguments()));

        ProgressiveDialerService dialer = mock(ProgressiveDialerService.class);
        when(dialer.checkAgentVoiceFree(any(), any())).thenAnswer(inv ->
                gateRepository.checkAgentVoiceFree(inv.getArgument(0), inv.getArgument(1)));

        webAgent();
        when(devices.mobileRingTimeoutSeconds(tenantId)).thenReturn(25);
        when(devices.mobileAfterContactSeconds(tenantId)).thenReturn(30);
        afterContact = new MobileAfterContactService(queue, userService, devices,
                new MobileAfterContactMetrics(new SimpleMeterRegistry()), clock);
        adapter = spy(new MockTelephonyAdapter(events, contactService, customerService, mock(CliLookupService.class)));
        ringFirst = InMemoryStoreAccess.coordinator(adapter, resolver, devices, contactService, userService, event -> {
            if (event instanceof AgentLegEndedEvent ended) {
                afterContact.onAgentLegEnded(ended);
            }
        }, ringFirstProperties, clock);
        adapter.setRingFirstService(ringFirst);
        service = new OutboundCallService(adapter, ringFirst, resolver, mock(AgentVoiceEndpointService.class),
                afterContact, dialer, customerService, contactService, tx().getTransactionManager());

        IdempotencyService idempotency = new IdempotencyService(ctx.getBean(IdempotencyKeyRepository.class),
                Duration.ofHours(1), Duration.ofSeconds(5), Duration.ofMinutes(5), Duration.ofMillis(20));
        controller = new AgentCallController(adapter, contactService, mock(TenantTwilioConfigService.class),
                new TwilioProperties(), mock(CallAccessGuard.class), service, idempotency,
                mock(com.contactcenter.domain.telephony.AgentAnswerClaims.class), ringFirst);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "agent", "n/a", List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
        duringInsert = () -> { };
        seed.update("DELETE FROM contact WHERE tenant_id = ?", tenantId);
        seed.update("DELETE FROM idempotency_key WHERE tenant_id = ?", tenantId);
    }

    private static org.springframework.transaction.support.TransactionTemplate tx() {
        return new org.springframework.transaction.support.TransactionTemplate(
                ctx.getBean(PlatformTransactionManager.class));
    }

    private UUID insertAgent() {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash, status) "
                + "VALUES (?, ?, 'AGENT', ?, ?, 'AVAILABLE')", id, tenantId, id + "@be360.test", "x".repeat(60));
        return id;
    }

    private void webAgent() {
        when(resolver.resolve(tenantId, agentId)).thenReturn(Optional.of(AgentVoiceAddressResolver.webAddress(agentId)));
    }

    private void mobileAgent() {
        when(resolver.resolve(tenantId, agentId)).thenReturn(Optional.of(new AgentVoiceAddress(agentId,
                VoiceEndpoint.MOBILE, "agent_" + agentId.toString().replace("-", "") + "_89abcdef")));
    }

    private CallSession place(UUID customerId) {
        return service.placeAdHocCall(tenantId, agentId, FROM, NUMBER, customerId);
    }

    private List<String> contactStatuses() {
        return seed.queryForList("SELECT status FROM contact WHERE tenant_id = ? ORDER BY created_at", String.class,
                tenantId);
    }

    private String agentStatus() {
        return seed.queryForObject("SELECT status FROM app_user WHERE user_id = ?", String.class, agentId);
    }

    private String legSid() {
        return adapter.startedAgentLegs().get(0).legSid();
    }

    private void verifyProviderCalls(int times) {
        verify(adapter, times(times)).initiateCallForContact(any(), any(), any(), any(), any());
    }

    // =========================================================================
    // Gate
    // =========================================================================

    @Test
    @DisplayName("drugie polaczenie tego samego agenta -> AGENT_BUSY, jedno wywolanie dostawcy")
    void secondCallIsRefused() {
        place(null);

        assertThatThrownBy(() -> place(null)).isInstanceOfSatisfying(InvalidOperationException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo("AGENT_BUSY"));

        assertThat(contactStatuses()).containsExactly("QUEUED");
        verifyProviderCalls(1);
    }

    @Test
    @DisplayName("wyscig dwoch zadan: drugie czeka na lock agenta trzymany przez pierwsze i dostaje AGENT_BUSY")
    void racingRequestsPlaceOneCall() throws Exception {
        CountDownLatch firstHoldsTheGate = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        duringInsert = () -> {
            if (first.getAndSet(false)) {
                firstHoldsTheGate.countDown(); // gate passed, nothing committed yet
                await(release);
            }
        };
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<CallSession> a = pool.submit(() -> inRequest(() -> place(null)));
            await(firstHoldsTheGate);
            Future<CallSession> b = pool.submit(() -> inRequest(() -> place(null)));
            awaitAdvisoryLockWaiter();
            release.countDown();

            assertThat(a.get(20, TimeUnit.SECONDS)).isNotNull();
            assertThatThrownBy(() -> b.get(20, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .cause().isInstanceOfSatisfying(InvalidOperationException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo("AGENT_BUSY"));
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        assertThat(contactStatuses()).containsExactly("QUEUED");
        verifyProviderCalls(1);
    }

    @Test
    @DisplayName("blad dostawcy zamyka zarezerwowany kontakt (ERROR) i nie blokuje agenta")
    void providerFailureReleasesTheAgent() {
        org.mockito.Mockito.doThrow(new TelephonyAdapter.TelephonyException("odrzucone"))
                .doCallRealMethod().when(adapter).initiateCallForContact(any(), any(), any(), any(), any());

        assertThatThrownBy(() -> place(null)).isInstanceOf(TelephonyAdapter.TelephonyException.class);
        place(null);

        assertThat(contactStatuses()).containsExactly("ERROR", "QUEUED");
    }

    @Test
    @DisplayName("BE-311: brak odpowiedzi dostawcy -> CallOutcomeUnknownException, kontakt ERROR, klucz niezwolniony")
    void lostResponseIsAnUnknownOutcome() {
        org.mockito.Mockito.doThrow(new com.twilio.exception.ApiConnectionException("timeout"))
                .when(adapter).initiateCallForContact(any(), any(), any(), any(), any());

        assertThatThrownBy(() -> post("key-4", NUMBER))
                .isInstanceOf(com.contactcenter.domain.exception.CallOutcomeUnknownException.class);
        assertThatThrownBy(() -> post("key-4", NUMBER)).isInstanceOfSatisfying(IdempotencyConflictException.class,
                e -> assertThat(e.getCode()).isEqualTo(IdempotencyConflictException.Code.OUTCOME_UNKNOWN));

        assertThat(contactStatuses()).containsExactly("ERROR");
        verifyProviderCalls(1);
    }

    // =========================================================================
    // customerId
    // =========================================================================

    private UUID insertCustomer(UUID tenant) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO customer (customer_id, tenant_id) VALUES (?, ?)", id, tenant);
        return id;
    }

    @Test
    @DisplayName("customerId z tego tenanta trafia na kontakt")
    void customerIsStoredOnTheContact() {
        UUID customerId = insertCustomer(tenantId);

        place(customerId);

        assertThat(seed.queryForObject("SELECT customer_id FROM contact WHERE tenant_id = ?", UUID.class, tenantId))
                .isEqualTo(customerId);
    }

    @Test
    @DisplayName("customerId z innego tenanta -> 404, bez kontaktu i bez polaczenia")
    void foreignCustomerIsNotFound() {
        UUID other = PostgresTestDatabase.insertTenant(seed, "BE-360 other " + UUID.randomUUID());
        UUID foreign = insertCustomer(other);

        assertThatThrownBy(() -> place(foreign)).isInstanceOf(ResourceNotFoundException.class);

        assertThat(contactStatuses()).isEmpty();
        verifyProviderCalls(0);
    }

    // =========================================================================
    // Idempotency-Key
    // =========================================================================

    private ResponseEntity<OutboundCallResponse> post(String key, String number) {
        return controller.initiateOutboundCall(key, new OutboundCallRequest(number, null));
    }

    @Test
    @DisplayName("powtorzone zadanie z tym samym kluczem: ten sam wynik, jedno polaczenie")
    void repeatedKeyDoesNotDialTwice() {
        ResponseEntity<OutboundCallResponse> first = post("key-1", NUMBER);
        ResponseEntity<OutboundCallResponse> second = post("key-1", NUMBER);

        assertThat(second.getBody()).isEqualTo(first.getBody());
        assertThat(second.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(first.getHeaders().getFirst("Idempotent-Replayed")).isNull();
        verifyProviderCalls(1);
        assertThatThrownBy(() -> post("key-1", "+48555010124")).isInstanceOf(IdempotencyConflictException.class);
    }

    @Test
    @DisplayName("odmowa bramki zwalnia klucz; bez naglowka zachowanie jak dotad")
    void refusedRequestReleasesTheKey() {
        post(null, NUMBER);
        assertThatThrownBy(() -> post("key-2", NUMBER)).isInstanceOf(InvalidOperationException.class);
        seed.update("UPDATE contact SET status = 'COMPLETED' WHERE tenant_id = ?", tenantId);

        assertThat(post("key-2", NUMBER).getHeaders().getFirst("Idempotent-Replayed")).isNull();

        verifyProviderCalls(2);
    }

    // =========================================================================
    // MOBILE
    // =========================================================================

    @Test
    @DisplayName("MOBILE: noga intent=outbound rownolegle, etykieta = zamaskowany numer; web agent bez nogi")
    void mobileAgentGetsAParallelLeg() {
        mobileAgent();

        CallSession session = place(null);

        assertThat(adapter.startedAgentLegs()).singleElement().satisfies(leg -> {
            assertThat(leg.request().outbound()).isTrue();
            assertThat(leg.request().contactId()).isEqualTo(session.getContactId());
            assertThat(leg.request().label()).endsWith("123").doesNotContain("555");
            assertThat(leg.request().ringTimeoutSeconds()).as("unset: the tenant's ring time").isEqualTo(25);
        });
    }

    @Test
    @DisplayName("MOBILE: telephony.ring-first.outbound-answer-timeout-seconds trafia do nogi")
    void configuredAnswerTimeoutIsUsed() {
        ringFirstProperties.setOutboundAnswerTimeoutSeconds(8);
        mobileAgent();

        place(null);

        assertThat(adapter.startedAgentLegs().get(0).request().ringTimeoutSeconds()).isEqualTo(8);
    }

    @Test
    @DisplayName("MOBILE: noga nieodebrana -> polaczenie przerwane, kontakt ERROR, agent dostaje CALL_HANGUP z powodem, bez requeue i BREAK")
    void unansweredAgentLegGivesTheCallUp() {
        mobileAgent();
        CallSession session = place(null);
        adapter.simulateAgentLegStatus(legSid(), "ringing", 1L, null);

        adapter.simulateAgentLegStatus(legSid(), "no-answer", 2L, 487);

        assertThat(contactStatuses()).containsExactly("ERROR");
        assertThat(adapter.getCallSession(session.getCallId()).getStatus()).isEqualTo(CallSession.CallStatus.ENDED);
        verify(events).publishHangup(org.mockito.ArgumentMatchers.eq(session.getCallId()),
                org.mockito.ArgumentMatchers.eq(session.getContactId()), org.mockito.ArgumentMatchers.eq(tenantId),
                org.mockito.ArgumentMatchers.eq(agentId), any(), any(),
                org.mockito.ArgumentMatchers.eq(TelephonyAdapter.OUTCOME_AGENT_LEG_FAILED));
        assertThat(agentStatus()).isEqualTo("AVAILABLE");
        verify(contactService, times(0)).returnUnansweredPhoneContactToQueue(any(), any(), any());
    }

    @Test
    @DisplayName("MOBILE: klient nie odbiera -> noga agenta anulowana, kontakt zamkniety")
    void customerNoAnswerCancelsTheAgentLeg() {
        mobileAgent();
        CallSession session = place(null);
        adapter.simulateAgentLegStatus(legSid(), "ringing", 1L, null);

        adapter.hangupCall(session.getCallId());

        assertThat(adapter.agentLegEndRequests()).singleElement()
                .satisfies(end -> assertThat(end.mode()).isEqualTo(AgentLegEndMode.CANCEL));
        verify(contactService).updateContactStatusOnTelephonyEvent(
                org.mockito.ArgumentMatchers.eq(session.getContactId()), org.mockito.ArgumentMatchers.eq(tenantId),
                org.mockito.ArgumentMatchers.eq("NOT_REACHED"), any());
    }

    @Test
    @DisplayName("MOBILE: odrzucona przez dostawce noga -> AGENT_LEG_FAILED, kontakt ERROR, klucz nie jest zwalniany")
    void legCreationRefused() {
        mobileAgent();
        adapter.failNextAgentLegCreate(new AgentLegException.NotCreated("refused", null));

        assertThatThrownBy(() -> post("key-3", NUMBER)).isInstanceOf(AgentLegFailedException.class);
        assertThatThrownBy(() -> post("key-3", NUMBER)).isInstanceOfSatisfying(IdempotencyConflictException.class,
                e -> assertThat(e.getCode()).isEqualTo(IdempotencyConflictException.Code.OUTCOME_UNKNOWN));

        assertThat(contactStatuses()).containsExactly("ERROR");
        verifyProviderCalls(1);
    }

    @Test
    @DisplayName("MOBILE bez osiagalnego urzadzenia -> NO_DIAL_TARGET, nic nie zapisane ani wydzwonione")
    void mobileWithoutDeviceIsRefused() {
        when(resolver.resolve(tenantId, agentId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> place(null)).isInstanceOf(TelephonyAdapter.NoDialTargetException.class);

        assertThat(contactStatuses()).isEmpty();
        verifyProviderCalls(0);
    }

    @Test
    @DisplayName("MOBILE: odebrane -> BUSY bez assignAgent; koniec -> AFTER_CONTACT -> AVAILABLE po czasie tenanta")
    void answeredOutboundCallEndsInAfterContact() {
        mobileAgent();
        CallSession session = place(null);
        adapter.simulateAgentLegStatus(legSid(), "ringing", 1L, null);

        adapter.simulateAgentLegStatus(legSid(), "in-progress", 2L, null);

        assertThat(agentStatus()).isEqualTo("BUSY");
        verify(contactService, times(0)).assignAgent(any(), any(), any());

        adapter.hangupCall(session.getCallId());
        adapter.simulateAgentLegStatus(legSid(), "completed", 3L, 200);
        assertThat(agentStatus()).isEqualTo("AFTER_CONTACT");

        clock.advance(Duration.ofSeconds(31));
        assertThat(afterContact.returnDue(100)).isEqualTo(1);
        assertThat(agentStatus()).isEqualTo("AVAILABLE");
    }

    // =========================================================================
    // Abandoned reservation (crash between the contact INSERT and the provider request)
    // =========================================================================

    /** A QUEUED outbound PHONE contact of the agent, as a crashed instance leaves it. */
    private UUID leftover(int ageSeconds, String metadata) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO contact (contact_id, tenant_id, agent_id, channel, direction, status, "
                + "remote_address, queued_at, started_at, channel_metadata) VALUES (?, ?, ?, 'PHONE', 'OUTBOUND', "
                + "'QUEUED', ?, NOW() - make_interval(secs => ?), NOW() - make_interval(secs => ?), ?::jsonb)",
                id, tenantId, agentId, NUMBER, ageSeconds, ageSeconds, metadata);
        return id;
    }

    private String statusOf(UUID contactId) {
        return seed.queryForObject("SELECT status FROM contact WHERE contact_id = ?", String.class, contactId);
    }

    private boolean agentHasVoiceLoad() {
        return !((java.util.Set<?>) tx().execute(s -> ReflectionTestUtils.invokeMethod(
                repo("com.contactcenter.domain.contact.ContactRepository"), "findAgentIdsWithVoiceLoad",
                tenantId, List.of(agentId)))).isEmpty();
    }

    @Test
    @DisplayName("porzucona rezerwacja starsza niz 120 s nie blokuje agenta i jest zamykana jako ERROR")
    void abandonedReservationDoesNotBlock() {
        UUID orphan = leftover(121, "{\"dial_reservation\":\"AD_HOC\"}");
        assertThat(agentHasVoiceLoad()).as("routing batch probe ignores it too").isFalse();

        place(null);

        assertThat(statusOf(orphan)).isEqualTo("ERROR");
        verifyProviderCalls(1);
    }

    @Test
    @DisplayName("mloda rezerwacja bez CallSid nadal blokuje")
    void youngReservationStillBlocks() {
        UUID young = leftover(60, "{\"dial_reservation\":\"AD_HOC\"}");

        assertThat(agentHasVoiceLoad()).isTrue();
        assertThatThrownBy(() -> place(null)).isInstanceOfSatisfying(InvalidOperationException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo("AGENT_BUSY"));
        assertThat(statusOf(young)).isEqualTo("QUEUED");
    }

    @Test
    @DisplayName("kontakt z CallSid albo bez znacznika rezerwacji nigdy nie jest zwalniany, niezaleznie od wieku")
    void aCallIsNeverReleasedByAge() {
        UUID dialled = leftover(864_000, "{\"dial_reservation\":\"AD_HOC\",\"sip_call_id\":\"CA_live\"}");
        UUID other = leftover(864_000, "{}");

        assertThat(agentHasVoiceLoad()).isTrue();
        assertThatThrownBy(() -> place(null)).isInstanceOf(InvalidOperationException.class);

        assertThat(statusOf(dialled)).isEqualTo("QUEUED");
        assertThat(statusOf(other)).isEqualTo("QUEUED");
        verifyProviderCalls(0);
    }

    @Test
    @DisplayName("nowy kontakt ad hoc dostaje znacznik rezerwacji")
    void adHocContactIsMarkedAsReservation() {
        place(null);

        assertThat(seed.queryForObject("SELECT channel_metadata->>'dial_reservation' FROM contact "
                + "WHERE tenant_id = ?", String.class, tenantId)).isEqualTo("AD_HOC");
    }

    // =========================================================================
    // M1: an outbound leg that no callback settles
    // =========================================================================

    private void verifyAgentLegFailedHangups(int count) {
        verify(events, times(count)).publishHangup(any(), any(), any(), any(), any(), any(),
                org.mockito.ArgumentMatchers.eq(TelephonyAdapter.OUTCOME_AGENT_LEG_FAILED));
    }

    /** Past the tenant's ring time (25 s) and the monitor grace (15 s); as on the scheduler thread. */
    private void reconcileAfterTheRingTime() {
        clock.advance(Duration.ofSeconds(41));
        TenantContext.clear();
        ringFirst.reconcileOutboundLegs();
        ringFirst.reconcileOutboundLegs();
    }

    @Test
    @DisplayName("nieznany wynik utworzenia nogi: po czasie dzwonienia kontakt ERROR i dokladnie jeden CALL_HANGUP")
    void unknownLegOutcomeIsGivenUpAfterTheRingTime() {
        mobileAgent();
        adapter.failNextAgentLegCreate(new AgentLegException.OutcomeUnknown("lost response", null));
        place(null);

        clock.advance(Duration.ofSeconds(39));
        ringFirst.reconcileOutboundLegs();
        assertThat(contactStatuses()).containsExactly("QUEUED");

        reconcileAfterTheRingTime();

        assertThat(contactStatuses()).containsExactly("ERROR");
        verifyAgentLegFailedHangups(1);
    }

    @Test
    @DisplayName("zgubiony callback no-answer: rekoncyliacja z dostawca konczy polaczenie")
    void lostNoAnswerCallbackIsReconciled() {
        mobileAgent();
        place(null);
        adapter.simulateAgentLegStatus(legSid(), "ringing", 1L, null);
        adapter.setAgentLegProviderStatus(legSid(), "no-answer");

        reconcileAfterTheRingTime();

        assertThat(contactStatuses()).containsExactly("ERROR");
        verifyAgentLegFailedHangups(1);
    }

    @Test
    @DisplayName("klient i agent odebrali: rekoncyliacja niczego nie rusza")
    void anAnsweredCallIsNotTouched() {
        mobileAgent();
        CallSession session = place(null);
        adapter.simulateAgentLegStatus(legSid(), "ringing", 1L, null);
        adapter.simulateAgentLegStatus(legSid(), "in-progress", 2L, null);
        seed.update("UPDATE contact SET status = 'ACTIVE' WHERE contact_id = ?", session.getContactId());

        reconcileAfterTheRingTime();

        assertThat(contactStatuses()).containsExactly("ACTIVE");
        assertThat(adapter.agentLegEndRequests()).isEmpty();
        verifyAgentLegFailedHangups(0);
    }

    @Test
    @DisplayName("zgubiony callback odebrania: dostawca mowi in-progress, polaczenie zostaje")
    void lostAnswerCallbackKeepsTheCall() {
        mobileAgent();
        place(null);
        adapter.simulateAgentLegStatus(legSid(), "ringing", 1L, null);
        adapter.setAgentLegProviderStatus(legSid(), "in-progress");

        reconcileAfterTheRingTime();

        assertThat(agentStatus()).isEqualTo("BUSY");
        verifyAgentLegFailedHangups(0);
    }

    @Test
    @DisplayName("klient rozlaczyl sie przed utworzeniem nogi: zwykle zakonczenie, bez AGENT_LEG_FAILED i dzwonienia")
    void customerGoneBeforeTheLegIsAnOrdinaryEnd() {
        mobileAgent();
        org.mockito.Mockito.doAnswer(inv -> {
            CallSession session = (CallSession) inv.callRealMethod();
            adapter.hangupCall(session.getCallId());
            return session;
        }).when(adapter).initiateCallForContact(any(), any(), any(), any(), any());

        CallSession session = place(null);

        assertThat(session.getCallId()).isNotNull();
        assertThat(adapter.startedAgentLegs()).isEmpty();
        verifyAgentLegFailedHangups(0);
    }

    @Test
    @DisplayName("klient rozlaczyl sie w trakcie tworzenia nogi: zwykle zakonczenie, bez AGENT_LEG_FAILED")
    void customerGoneWhileTheLegIsCreated() {
        mobileAgent();
        org.mockito.Mockito.doAnswer(inv -> {
            com.contactcenter.domain.telephony.ringfirst.AgentLegRequest request = inv.getArgument(0);
            adapter.hangupCall(adapter.getCallSession(request.contactId().toString()).getCallId());
            return inv.callRealMethod(); // the provider refuses a leg for a call that is over
        }).when(adapter).startAgentLeg(any());

        place(null);

        verifyAgentLegFailedHangups(0);
    }

    @Test
    @DisplayName("brak kontaktu i nieudane rozlaczenie: AGENT_LEG_FAILED, klucz idempotencji nie jest zwalniany")
    void failedHangupOfAnExistingCallKeepsTheKey() {
        assertThatThrownBy(() -> service.ringAgentPhone(tenantId, agentId, null, "CA_missing", NUMBER))
                .isInstanceOfSatisfying(AgentLegFailedException.class,
                        e -> assertThat(OutboundCallService.certainlyNoCall(e)).isFalse());
    }

    @Test
    @DisplayName("dialer manualny: powtorka z tym samym Idempotency-Key = jedno polaczenie i Idempotent-Replayed")
    void repeatedManualCallDoesNotDialTwice() {
        UUID campaignId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        ProgressiveDialerService dialer = mock(ProgressiveDialerService.class);
        CampaignService campaigns = mock(CampaignService.class);
        TelephonyAdapter telephony = mock(TelephonyAdapter.class);
        when(campaigns.findCampaignEntity(campaignId, tenantId)).thenReturn(Optional.of(Campaign.builder()
                .campaignId(campaignId).tenantId(tenantId).name("m").status("RUNNING").dialerType("MANUAL").build()));
        when(dialer.findRecordForManualDial(recordId, campaignId, tenantId))
                .thenReturn(Optional.of(java.util.Map.of("status", "PENDING", "phone", NUMBER)));
        when(dialer.markRecordAsDialingForAgent(recordId, campaignId, tenantId, agentId)).thenReturn(AgentGate.FREE);
        when(telephony.initiateCall(any(), any(), any(), any(), any(), any()))
                .thenReturn(CallSession.builder().callId("CA_manual").build());
        IdempotencyService idempotency = new IdempotencyService(ctx.getBean(IdempotencyKeyRepository.class),
                Duration.ofHours(1), Duration.ofSeconds(5), Duration.ofMinutes(5), Duration.ofMillis(20));
        DialerController manual = new DialerController(dialer, mock(DialerCallbackHandler.class), campaigns,
                mock(CampaignAssignmentService.class), mock(ScheduledCallbackService.class), telephony,
                contactService, userService, service, idempotency);
        ManualCallRequest request = new ManualCallRequest(campaignId, recordId);

        var first = manual.initiateManualCall("manual-1", request);
        var second = manual.initiateManualCall("manual-1", request);

        assertThat(second.getBody()).isEqualTo(first.getBody());
        assertThat(first.getHeaders().getFirst("Idempotent-Replayed")).isNull();
        assertThat(second.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        verify(telephony, times(1)).initiateCall(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("odpowiedz przychodzi w trakcie trzeciego nieudanego fetch: zywa noga nie jest rozlaczana")
    void answerDuringTheLastFailingFetchKeepsTheCall() {
        mobileAgent();
        place(null);
        adapter.simulateAgentLegStatus(legSid(), "ringing", 1L, null);
        String sid = legSid();
        java.util.concurrent.atomic.AtomicInteger fetches = new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.doAnswer(inv -> {
            if (fetches.incrementAndGet() == ringFirstProperties.getReconcileMaxAttempts()) {
                adapter.simulateAgentLegStatus(sid, "in-progress", 2L, null);
            }
            throw new IllegalStateException("provider down");
        }).when(adapter).fetchAgentLeg(any(), any());

        clock.advance(Duration.ofSeconds(41));
        for (int i = 0; i < ringFirstProperties.getReconcileMaxAttempts(); i++) {
            ringFirst.reconcileOutboundLegs();
            clock.advance(Duration.ofSeconds(11));
        }

        assertThat(fetches.get()).isEqualTo(ringFirstProperties.getReconcileMaxAttempts());
        assertThat(agentStatus()).isEqualTo("BUSY");
        assertThat(adapter.agentLegEndRequests()).isEmpty();
        verifyAgentLegFailedHangups(0);
    }

    @Test
    @DisplayName("trwaly blad przerwania: ponowienia coraz rzadziej (10 s -> 5 min), az sie uda")
    void persistentAbortFailureBacksOff() {
        mobileAgent();
        adapter.failNextAgentLegCreate(new AgentLegException.OutcomeUnknown("lost response", null));
        place(null);
        java.util.concurrent.atomic.AtomicInteger aborts = new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.doAnswer(inv -> {
            aborts.incrementAndGet();
            throw new IllegalStateException("no session");
        }).when(adapter).abortOutboundCall(any(), any(), org.mockito.ArgumentMatchers.anyBoolean());

        clock.advance(Duration.ofSeconds(41));
        for (int i = 0; i < 360; i++) { // one hour of monitor passes
            ringFirst.reconcileOutboundLegs();
            clock.advance(Duration.ofSeconds(10));
        }

        // 10, 20, 40, 80, 160 s and then every 5 minutes
        assertThat(aborts.get()).isBetween(10, 20);
    }

    @Test
    @DisplayName("pozny callback dla proby zamknietej bez SID: dzwoniacy telefon jest anulowany")
    void lateCallbackEndsTheOrphanedLeg() {
        mobileAgent();
        adapter.failNextAgentLegCreate(new AgentLegException.OutcomeUnknown("lost response", null));
        CallSession session = place(null);
        java.util.UUID attemptId = ringFirst.findCurrentAttempt(tenantId, session.getContactId())
                .orElseThrow().attemptId();
        reconcileAfterTheRingTime();

        ringFirst.onAgentLegStatus(new com.contactcenter.domain.telephony.ringfirst.AgentLegCallback(tenantId,
                attemptId, "CA_late_leg", "ringing", 1L, null));

        assertThat(adapter.agentLegEndRequests()).singleElement().satisfies(end -> {
            assertThat(end.legSid()).isEqualTo("CA_late_leg");
            assertThat(end.mode()).isEqualTo(AgentLegEndMode.CANCEL);
        });
    }

    @Test
    @DisplayName("dostawca odmawia zakonczenia osieroconej nogi: rekoncyliacja ponawia az do skutku")
    void refusedEndOfAnOrphanedLegIsRetried() {
        mobileAgent();
        adapter.failNextAgentLegCreate(new AgentLegException.OutcomeUnknown("lost response", null));
        CallSession session = place(null);
        java.util.UUID attemptId = ringFirst.findCurrentAttempt(tenantId, session.getContactId())
                .orElseThrow().attemptId();
        reconcileAfterTheRingTime();
        var accept = new java.util.concurrent.atomic.AtomicBoolean();
        var requests = new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.doAnswer(inv -> {
            requests.incrementAndGet();
            return accept.get();
        }).when(adapter).endAgentLeg(any(), any(), any());

        ringFirst.onAgentLegStatus(new com.contactcenter.domain.telephony.ringfirst.AgentLegCallback(tenantId,
                attemptId, "CA_late_leg", "ringing", 1L, null));
        clock.advance(Duration.ofSeconds(11));
        ringFirst.reconcileOutboundLegs(); // still refused (both modes)
        assertThat(requests.get()).isEqualTo(3);

        accept.set(true);
        clock.advance(Duration.ofSeconds(30));
        ringFirst.reconcileOutboundLegs();
        assertThat(requests.get()).isEqualTo(4);

        clock.advance(Duration.ofMinutes(10));
        ringFirst.reconcileOutboundLegs();
        assertThat(requests.get()).as("no longer watched").isEqualTo(4);
    }

    // =========================================================================

    private <T> T inRequest(java.util.function.Supplier<T> work) {
        TenantContext.setTenantId(tenantId);
        TenantContext.setUserId(agentId);
        try {
            return work.get();
        } finally {
            TenantContext.clear();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(20, TimeUnit.SECONDS)) {
                throw new AssertionError("latch timeout");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    /** Blocks until a backend is parked on an advisory lock, i.e. the second request really waits at the gate. */
    private static void awaitAdvisoryLockWaiter() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            Integer waiting = seed.queryForObject("SELECT count(*)::int FROM pg_locks "
                    + "WHERE locktype = 'advisory' AND NOT granted", Integer.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.onSpinWait();
        }
        throw new AssertionError("no backend is waiting on an advisory lock within 10 s");
    }
}
