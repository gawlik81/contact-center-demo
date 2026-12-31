package com.contactcenter.domain.campaign;

import com.contactcenter.domain.websocket.WebSocketEvent;
import com.contactcenter.domain.telephony.WebOffer;
import com.contactcenter.domain.aftercontact.InMemoryAfterContactReturnQueue;
import com.contactcenter.domain.aftercontact.MobileAfterContactMetrics;
import com.contactcenter.domain.aftercontact.MobileAfterContactService;
import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.customer.CliLookupService;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddress;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddressResolver;
import com.contactcenter.domain.mobiledevice.MobileAgentState;
import com.contactcenter.domain.mobiledevice.MobileDeviceService;
import com.contactcenter.domain.mobiledevice.VoiceEndpoint;
import com.contactcenter.domain.routing.AgentChannelEligibility;
import com.contactcenter.domain.telephony.AgentAnswerClaims;
import com.contactcenter.domain.telephony.CallEvent;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.telephony.MockTelephonyAdapter;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.telephony.TelephonyEventPublisher;
import com.contactcenter.domain.telephony.ringfirst.AgentLegEndMode;
import com.contactcenter.domain.telephony.ringfirst.AgentLegEndedEvent;
import com.contactcenter.domain.telephony.ringfirst.InMemoryStoreAccess;
import com.contactcenter.domain.telephony.ringfirst.RingFirstServiceImpl;
import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.domain.tenant.TenantTwilioConfigService;
import com.contactcenter.api.user.dto.AgentStatusChangedEvent;
import com.contactcenter.domain.user.AppUser;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.domain.user.UserServiceTestSupport;
import com.contactcenter.domain.websocket.WebSocketEventBroadcaster;
import com.contactcenter.infrastructure.lock.LockSkipMetrics;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.support.MutableClock;
import com.contactcenter.support.PostgresTestDatabase;
import com.contactcenter.support.RedisTestContainer;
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
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BE-433: the progressive dialer and scheduled callbacks ring a MOBILE agent through ring-first. Real PostgreSQL (the
 * dialer, the takeover and the release run under a role without BYPASSRLS), real Redis, {@link MockTelephonyAdapter}.
 */
@DisplayName("Dialer i oddzwonienia: ring-first agenta mobilnego, przejecie, brak agenta (BE-433)")
class DialerRingFirstIntegrationTest {

    private static final String ROLE = "be433_dialer_app";
    private static final String PHONE = "+48555043301";

    private static HikariDataSource seedPool;
    private static HikariDataSource appPool;
    private static JdbcTemplate seed;
    private static JdbcTemplate appJdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static AnnotationConfigApplicationContext userCtx;
    private static UserService userService;
    private static CampaignContactRepository campaignContacts;
    private static ScheduledCallbackRepository callbackRepository;
    private static final List<AgentStatusChangedEvent> published = new ArrayList<>();

    @Configuration
    static class NoOpConfig {
    }

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-31T10:00:00Z"));
    private final InMemoryAfterContactReturnQueue queue = new InMemoryAfterContactReturnQueue();
    private final ContactService contactService = mock(ContactService.class);
    private final com.contactcenter.domain.contact.ContactEventService contactEvents =
            mock(com.contactcenter.domain.contact.ContactEventService.class);
    private final AgentVoiceAddressResolver resolver = mock(AgentVoiceAddressResolver.class);
    private final MobileDeviceService devices = mock(MobileDeviceService.class);
    private final TelephonyEventPublisher events = mock(TelephonyEventPublisher.class);
    private final CampaignRepository campaignRepository = mock(CampaignRepository.class);
    private final Set<UUID> mobile = new HashSet<>();
    private final Set<UUID> unreachable = new HashSet<>();
    private final StringRedisTemplate redis = RedisTestContainer.stringTemplate();
    private final Map<UUID, Boolean> webOffers = new java.util.HashMap<>();
    private WebSocketEventBroadcaster broadcaster;
    private DialerAgentLegs legs;

    private UUID tenantId;
    private UUID campaignId;
    private MockTelephonyAdapter adapter;
    private RingFirstServiceImpl ringFirst;
    private AgentAnswerClaims claims;
    private ProgressiveDialerServiceImpl dialer;
    private ScheduledCallbackExecutor executor;
    private DialerCallbackHandlerImpl hangupHandler;
    private int recordSeq;

    @BeforeAll
    @SuppressWarnings("unchecked")
    static void start() throws ClassNotFoundException {
        seedPool = PostgresTestDatabase.superuserPool(4);
        seed = new JdbcTemplate(seedPool);
        String password = PostgresTestDatabase.createRestrictedLoginRole(seed, ROLE);
        appPool = PostgresTestDatabase.pool(ROLE, password, 6);
        appJdbc = new JdbcTemplate(appPool);
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        doAnswer(inv -> {
            if (inv.getArgument(2) instanceof AgentStatusChangedEvent e) {
                published.add(e);
            }
            return null;
        }).when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class));
        RedisTemplate<String, Object> sessionRedis = mock(RedisTemplate.class);
        when(sessionRedis.opsForValue()).thenReturn(mock(ValueOperations.class));
        userCtx = JpaTestContext.create(seedPool, new Class<?>[]{AppUser.class}, new Class<?>[]{NoOpConfig.class},
                c -> UserServiceTestSupport.registerUserService(c, rabbit, sessionRedis, mock(ContactService.class),
                        e -> { }));
        userService = userCtx.getBean(UserService.class);
        ctx = JpaTestContext.create(appPool, new Class<?>[]{Contact.class, ScheduledCallback.class},
                new Class<?>[]{NoOpConfig.class, CampaignContactRepository.class, ScheduledCallbackRepository.class,
                        Class.forName("com.contactcenter.domain.contact.ContactRepository")},
                c -> {
                    c.getBeanFactory().registerSingleton("jdbcTemplate", appJdbc);
                    c.getBeanFactory().registerSingleton("objectMapper", JsonMappers.legacy());
                });
        campaignContacts = ctx.getBean(CampaignContactRepository.class);
        callbackRepository = ctx.getBean(ScheduledCallbackRepository.class);
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        JpaTestContext.close(userCtx);
        appPool.close();
        seedPool.close();
    }

    @BeforeEach
    void setUp() throws ClassNotFoundException {
        published.clear();
        tenantId = PostgresTestDatabase.insertTenant(seed, "BE-433 " + UUID.randomUUID());
        UUID queueId = UUID.randomUUID();
        seed.update("INSERT INTO queue (queue_id, tenant_id, name, routing_strategy) "
                + "VALUES (?, ?, 'Sprzedaz', CAST('FIRST_AVAILABLE' AS routing_strategy))", queueId, tenantId);
        campaignId = UUID.randomUUID();
        seed.update("INSERT INTO campaign (campaign_id, tenant_id, name, queue_id, max_attempts, retry_delay_minutes) "
                + "VALUES (?, ?, 'BE-433', ?, 3, 15)", campaignId, tenantId, queueId);
        Campaign campaign = Campaign.builder().campaignId(campaignId).tenantId(tenantId).name("BE-433")
                .queueId(queueId).allAgents(true).maxAttempts(3).retryDelayMinutes(15).ringTimeoutSeconds(30).build();
        when(campaignRepository.findRunningProgressiveByTenantId(tenantId)).thenReturn(List.of(campaign));
        when(campaignRepository.findById(campaignId, tenantId)).thenReturn(Optional.of(campaign));

        wireContactService();
        wireDevices();
        MobileAfterContactService afterContact = new MobileAfterContactService(queue, userService, devices,
                new MobileAfterContactMetrics(new SimpleMeterRegistry()), clock);
        adapter = new MockTelephonyAdapter(events, contactService, mock(CustomerService.class),
                mock(CliLookupService.class));
        claims = new AgentAnswerClaims(redis, mock(WebSocketEventBroadcaster.class));
        ringFirst = InMemoryStoreAccess.dialerCoordinator(adapter, resolver, devices, contactService, userService,
                event -> {
                    if (event instanceof AgentLegEndedEvent ended) {
                        afterContact.onAgentLegEnded(ended);
                    }
                }, claims, clock);
        adapter.setRingFirstService(ringFirst);

        TelephonyAdapter telephony = adapter;
        hangupHandler = handler(seed, telephony, afterContact);
        DialerCallbackHandlerImpl restricted = handler(appJdbc, telephony, afterContact);
        DialerCallbackHandler release = mock(DialerCallbackHandler.class);
        when(release.releaseCallAbortedWithoutAgentTarget(any())).thenAnswer(inv ->
                new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class)).execute(
                        s -> restricted.releaseCallAbortedWithoutAgentTarget(inv.getArgument(0))));
        adapter.setCampaignCallRelease(release);

        AgentChannelEligibility eligibility = new AgentChannelEligibility(devices, new SimpleMeterRegistry());
        broadcaster = mock(WebSocketEventBroadcaster.class);
        legs = new DialerAgentLegs(ringFirst, adapter, events, resolver, eligibility, broadcaster, claims, userService, contactEvents, afterContact,
                campaignRepository, mock(CampaignAssignmentRepository.class), redis, appJdbc,
                new DataSourceTransactionManager(appPool));
        ringFirst.setDialerTakeover(legs);
        // the publisher sees whether the call being placed may ring in the agent's browser
        doAnswer(inv -> {
            webOffers.put(inv.getArgument(3), !WebOffer.isSuppressed());
            return null;
        }).when(events).publishOutbound(any(), any(), any(), any(), any(), any());

        dialer = new ProgressiveDialerServiceImpl(campaignRepository, mock(CampaignAssignmentRepository.class),
                campaignContacts, contactService, userService, adapter, redis, appJdbc,
                mock(TenantTwilioConfigService.class), new DataSourceTransactionManager(appPool),
                new LockSkipMetrics(new SimpleMeterRegistry()));
        ReflectionTestUtils.setField(dialer, "self", dialer);
        ReflectionTestUtils.setField(dialer, "defaultOutboundNumber", "+48000000000");
        dialer.setMobileSupport(eligibility, legs);

        TenantService tenantService = mock(TenantService.class);
        Tenant tenant = mock(Tenant.class);
        when(tenant.getId()).thenReturn(tenantId);
        when(tenantService.getActiveTenants()).thenReturn(List.of(tenant));
        executor = new ScheduledCallbackExecutor(tenantService, callbackRepository, adapter, userService,
                mock(TenantTwilioConfigService.class), campaignContacts, redis,
                new LockSkipMetrics(new SimpleMeterRegistry()), dialer);
        ReflectionTestUtils.setField(executor, "batchSize", 10);
        ReflectionTestUtils.setField(executor, "defaultOutboundNumber", "+48000000000");
        executor.setMobileSupport(eligibility, legs);
    }

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
        // the mock adapter restarts its call ids at mock-1: keys of one test would describe the next one's call
        Set<String> keys = redis.keys("dialer:*");
        redis.delete(redis.keys("call-offer-missed:*"));
        if (keys != null) {
            redis.delete(keys);
        }
        for (String table : List.of("contact", "scheduled_callback", "campaign_contact", "campaign", "queue")) {
            seed.update("DELETE FROM " + table + " WHERE tenant_id = ?", tenantId);
        }
    }

    private DialerCallbackHandlerImpl handler(JdbcTemplate jdbc, TelephonyAdapter telephony,
                                              MobileAfterContactService afterContact) {
        return new DialerCallbackHandlerImpl(callbackRepository, campaignRepository, redis, jdbc, telephony,
                userService, afterContact);
    }

    private void wireContactService() throws ClassNotFoundException {
        Object contacts = ctx.getBean(Class.forName("com.contactcenter.domain.contact.ContactRepository"));
        when(contactService.insertContact(any())).thenAnswer(inv ->
                new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class)).execute(s ->
                        (Contact) ReflectionTestUtils.invokeMethod(contacts, "insert", (Object) inv.getArgument(0))));
        when(contactService.findContactEntity(any(), any())).thenAnswer(inv -> seed.query(
                "SELECT contact_id, agent_id, status FROM contact WHERE contact_id = ?",
                (rs, i) -> Contact.builder().contactId(rs.getObject(1, UUID.class))
                        .agentId(rs.getObject(2, UUID.class)).status(rs.getString(3)).build(),
                inv.<UUID>getArgument(0)).stream().findFirst());
        when(contactService.updateContactStatusIfNotTerminal(any(), any(), any(), any())).thenAnswer(inv ->
                seed.update("UPDATE contact SET status = ? WHERE contact_id = ? "
                                + "AND status IN ('QUEUED', 'ASSIGNED', 'ACTIVE', 'ON_HOLD')",
                        inv.<String>getArgument(2), inv.<UUID>getArgument(0)) > 0);
        doAnswer(inv -> seed.update("UPDATE contact SET status = ? WHERE contact_id = ?", inv.<String>getArgument(2),
                inv.<UUID>getArgument(0))).when(contactService)
                .updateContactStatusOnTelephonyEvent(any(), any(), any(), any());
    }

    private void wireDevices() {
        when(devices.isMobileAppEnabled(tenantId)).thenReturn(true);
        when(devices.mobileRingTimeoutSeconds(tenantId)).thenReturn(30);
        when(devices.mobileAfterContactSeconds(tenantId)).thenReturn(30);
        when(devices.findMobileAgentStates(eq(tenantId), any())).thenAnswer(inv ->
                inv.<java.util.Collection<UUID>>getArgument(1).stream().filter(mobile::contains)
                        .collect(Collectors.toMap(id -> id,
                                id -> new MobileAgentState(id, !unreachable.contains(id), true))));
        when(resolver.resolve(eq(tenantId), any())).thenAnswer(inv -> {
            UUID id = inv.getArgument(1);
            if (!mobile.contains(id)) {
                return Optional.of(AgentVoiceAddressResolver.webAddress(id));
            }
            return unreachable.contains(id) ? Optional.empty() : Optional.of(new AgentVoiceAddress(id,
                    VoiceEndpoint.MOBILE, "agent_" + id.toString().replace("-", "") + "_89abcdef"));
        });
    }

    // ---------------------------------------------------------------------------------------------------------

    /** Agents are tried longest idle first: the order of creation. */
    private int agentSeq;

    private UUID agent(boolean onPhone) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash, status, status_changed_at) "
                        + "VALUES (?, ?, 'AGENT', ?, ?, 'AVAILABLE', now() - interval '1 hour' + ? * interval '1 second')",
                id, tenantId, id + "@be433.test", "x".repeat(60), agentSeq++);
        if (onPhone) {
            mobile.add(id);
        }
        return id;
    }

    private UUID record() {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO campaign_contact (record_id, campaign_id, tenant_id, phone) VALUES (?, ?, ?, ?)",
                id, campaignId, tenantId, "+4855504" + String.format("%04d", 3300 + recordSeq++));
        return id;
    }

    private Map<String, Object> recordRow(UUID id) {
        return seed.queryForMap("SELECT status, attempt_count, dialing_agent_id, next_attempt_at "
                + "FROM campaign_contact WHERE record_id = ?", id);
    }

    private String status(UUID agent) {
        return seed.queryForObject("SELECT status FROM app_user WHERE user_id = ?", String.class, agent);
    }

    private String reason(UUID agent) {
        return seed.queryForObject("SELECT status_reason FROM app_user WHERE user_id = ?", String.class, agent);
    }

    private Map<String, Object> contact() {
        return seed.queryForMap("SELECT contact_id, agent_id, status FROM contact WHERE tenant_id = ?", tenantId);
    }

    private UUID contactId() {
        return (UUID) contact().get("contact_id");
    }

    private CallSession call() {
        return adapter.getCallSession(callSid());
    }

    private String callSid() {
        return seed.queryForObject("SELECT channel_metadata->>'sip_call_id' FROM contact WHERE tenant_id = ?",
                String.class, tenantId);
    }

    private List<UUID> rung() {
        return adapter.startedAgentLegs().stream().map(l -> l.request().agentId()).toList();
    }

    private String lastLeg() {
        return adapter.startedAgentLegs().get(adapter.startedAgentLegs().size() - 1).legSid();
    }

    /** As {@code TwilioAgentLegWebhookController}: the tenant of the URL for the duration of the callback. */
    private void legStatus(String legSid, String status, long sequence, Integer sip) {
        onThreadOfTenant(() -> adapter.simulateAgentLegStatus(legSid, status, sequence, sip));
    }

    private void onThreadOfTenant(Runnable work) {
        TenantContext.setTenantId(tenantId);
        try {
            work.run();
        } finally {
            TenantContext.clear();
        }
    }

    private void noAnswer() {
        String leg = lastLeg();
        legStatus(leg, "ringing", 1, null);
        legStatus(leg, "no-answer", 2, 487);
    }

    private void reject() {
        String leg = lastLeg();
        legStatus(leg, "ringing", 1, null);
        legStatus(leg, "busy", 2, 600);
    }

    private long transitionsTo(AppUser.UserStatus target) {
        return published.stream().filter(e -> e.newStatus() == target).count();
    }

    private void hangupEvent(UUID agentId) {
        hangupHandler.onCallHangup(CallEvent.builder().eventType(CallEvent.EventType.CALL_HANGUP).callId(callSid())
                .contactId(contactId()).tenantId(tenantId).agentId(agentId).callOutcome("completed").build());
    }

    private void dial(UUID agent) {
        onThreadOfTenant(() -> dialer.initiateDialForAgent(agent, tenantId)); // as the RabbitMQ listener
    }

    // =========================================================================
    // Progressive dialer
    // =========================================================================

    @Test
    @DisplayName("odebranie: noga bez intent=outbound, BUSY, klient -> ACTIVE, po rozmowie jedno AFTER_CONTACT i jeden powrot")
    void answeredCallGivesExactlyOneAfterContactAndOneReturn() {
        UUID a = agent(true);
        UUID record = record();

        dial(a);

        assertThat(rung()).containsExactly(a);
        assertThat(adapter.startedAgentLegs().get(0).request().outbound()).as("never auto-accepted").isFalse();
        assertThat(adapter.startedAgentLegs().get(0).request().label()).startsWith("Sprzedaz")
                .doesNotContain("+4855504");
        assertThat(status(a)).isEqualTo("AVAILABLE");

        legStatus(lastLeg(), "ringing", 1, null);
        legStatus(lastLeg(), "in-progress", 2, null);
        assertThat(status(a)).isEqualTo("BUSY");
        adapter.simulateCustomerAnswered(callSid());
        assertThat(contact().get("status")).isEqualTo("ACTIVE");

        adapter.hangupCall(callSid());
        hangupEvent(a); // the dialer handler and the leg callback in either order
        legStatus(lastLeg(), "completed", 3, 200);
        hangupEvent(a);

        assertThat(status(a)).isEqualTo("AFTER_CONTACT");
        assertThat(transitionsTo(AppUser.UserStatus.AFTER_CONTACT)).isEqualTo(1);
        assertThat(queue.all()).hasSize(1);
        assertThat(recordRow(record).get("status")).isEqualTo("COMPLETED");
        assertThat(contact().get("status")).isEqualTo("COMPLETED");
        clock.advance(Duration.ofSeconds(31));
        MobileAfterContactService again = new MobileAfterContactService(queue, userService, devices,
                new MobileAfterContactMetrics(new SimpleMeterRegistry()), clock);
        assertThat(again.returnDue(10)).isEqualTo(1);
        assertThat(status(a)).isEqualTo("AVAILABLE");
    }

    @Test
    @DisplayName("odrzucenie -> BREAK REJECTED i ten sam kontakt przejmuje inny wolny agent na telefonie")
    void rejectionPassesTheCallOn() {
        UUID a = agent(true);
        UUID noPhone = agent(true);
        unreachable.add(noPhone);
        UUID b = agent(true);
        UUID record = record();
        dial(a);
        UUID contactId = contactId();

        reject();

        assertThat(status(a)).isEqualTo("BREAK");
        assertThat(reason(a)).isEqualTo("REJECTED");
        assertThat(rung()).as("unreachable agents are skipped").containsExactly(a, b);
        assertThat(webOffers.get(a)).as("a MOBILE agent gets no ringing card in the browser").isFalse();
        assertThat(webOffers).doesNotContainKey(b);
        assertThat(contactId()).isEqualTo(contactId);
        assertThat(contact().get("agent_id")).isEqualTo(b);
        assertThat(recordRow(record).get("dialing_agent_id")).isEqualTo(b);
        assertThat(recordRow(record).get("status")).isEqualTo("DIALING");
        assertThat(redis.opsForValue().get("dialer:call:" + callSid())).contains(b.toString());
        assertThat(call().getAgentId()).isEqualTo(b);
        assertThat(call().getStatus()).isNotEqualTo(CallSession.CallStatus.ENDED);
        assertThat(adapter.startedAgentLegs().get(1).request().outbound()).isFalse();

        legStatus(lastLeg(), "in-progress", 1, null);
        assertThat(status(b)).isEqualTo("BUSY");
        verify(contactEvents).openAgent(eq(contactId), eq(tenantId), eq(b), any());
    }

    @Test
    @DisplayName("brak odpowiedzi u kazdego: kazdy agent raz, BREAK, klient rozlaczony, proba niepoliczona")
    void nobodyLeftGivesTheCallUpWithoutCountingTheAttempt() {
        UUID a = agent(true);
        UUID b = agent(true);
        UUID c = agent(true);
        UUID record = record();
        dial(a);
        adapter.simulateCustomerAnswered(callSid());
        String sid = callSid();

        noAnswer();
        noAnswer();
        noAnswer();

        assertThat(rung()).containsExactly(a, b, c);
        for (UUID agent : List.of(a, b, c)) {
            assertThat(status(agent)).isEqualTo("BREAK");
            assertThat(reason(agent)).isEqualTo("NO_ANSWER");
        }
        assertThat(adapter.getCallSession(sid).getStatus()).isEqualTo(CallSession.CallStatus.ENDED);
        assertThat(contact().get("status")).isEqualTo("ERROR");
        assertThat(recordRow(record).get("status")).isEqualTo("NO_ANSWER");
        assertThat(recordRow(record).get("attempt_count")).isEqualTo(0);
        assertThat(recordRow(record).get("dialing_agent_id")).isNull();
        assertThat(recordRow(record).get("next_attempt_at")).isNotNull();
        verify(events, times(1)).publishHangup(eq(sid), any(), eq(tenantId), eq(c), any(), any(),
                eq(TelephonyAdapter.OUTCOME_AGENT_LEG_FAILED));
    }

    @Test
    @DisplayName("klient rozlacza sie, gdy dzwoni telefon: bez BREAK, noga anulowana, proba niepoliczona")
    void customerHangupWhileThePhoneRings() {
        UUID a = agent(true);
        UUID b = agent(true);
        UUID record = record();
        dial(a);
        adapter.simulateCustomerAnswered(callSid());
        String leg = lastLeg();
        legStatus(leg, "ringing", 1, null);

        adapter.hangupCall(callSid());
        legStatus(leg, "canceled", 2, null);
        hangupEvent(a);

        assertThat(adapter.agentLegEndRequests()).anySatisfy(end -> {
            assertThat(end.legSid()).isEqualTo(leg);
            assertThat(end.mode()).isEqualTo(AgentLegEndMode.CANCEL);
        });
        assertThat(rung()).containsExactly(a);
        assertThat(status(a)).as("not penalised, not parked in AFTER_CONTACT").isEqualTo("AVAILABLE");
        assertThat(status(b)).isEqualTo("AVAILABLE");
        assertThat(recordRow(record).get("status")).isEqualTo("NO_ANSWER");
        assertThat(recordRow(record).get("attempt_count")).isEqualTo(0);
        assertThat(contact().get("status")).isEqualTo("ABANDONED");
        assertThat(queue.all()).isEmpty();
    }

    @Test
    @DisplayName("klient nie odebral: zwykly wynik (proba policzona), telefon anulowany, agent bez zmian")
    void customerNeverAnsweredCountsTheAttempt() {
        UUID a = agent(true);
        UUID record = record();
        dial(a);
        String leg = lastLeg();

        adapter.hangupCall(callSid());
        legStatus(leg, "canceled", 1, null);
        hangupEvent(a);

        assertThat(status(a)).isEqualTo("AVAILABLE");
        assertThat(recordRow(record).get("attempt_count")).isEqualTo(1);
        assertThat(contact().get("status")).isEqualTo("NOT_REACHED");
    }

    @Test
    @DisplayName("agent WEB: bez nogi ring-first i bez znacznika (zachowanie jak dotad)")
    void webAgentIsUnchanged() {
        UUID a = agent(false);
        record();

        dial(a);

        assertThat(adapter.startedAgentLegs()).isEmpty();
        assertThat(redis.hasKey("dialer:ring-first:" + callSid())).isFalse();
        hangupEvent(a);
        assertThat(status(a)).isEqualTo("AFTER_CONTACT");
    }

    @Test
    @DisplayName("agent MOBILE bez osiagalnego urzadzenia: dialer nie dzwoni i nie bierze rekordu")
    void unreachableAgentGetsNoDial() {
        UUID a = agent(true);
        unreachable.add(a);
        UUID record = record();

        dial(a);

        assertThat(recordRow(record).get("status")).isEqualTo("PENDING");
        verify(events, never()).publishOutbound(any(), any(), any(), any(), any(), any());
    }

    // =========================================================================
    // Takeover by a browser agent
    // =========================================================================

    private List<WebSocketEvent> sentTo(UUID agentId) {
        var events = org.mockito.ArgumentCaptor.forClass(WebSocketEvent.class);
        verify(broadcaster, org.mockito.Mockito.atLeast(0)).sendToUser(eq(agentId), events.capture());
        return events.getAllValues();
    }

    @Test
    @DisplayName("przejecie przez agenta WEB: karta w przegladarce, noga client:, po odebraniu zwykle ACW dialera")
    void webAgentTakesTheCallOver() {
        UUID a = agent(true);
        UUID web = agent(false);
        record();
        dial(a);

        reject();

        assertThat(rung()).containsExactly(a, web);
        assertThat(webOffers.get(web)).isTrue();
        var request = adapter.startedAgentLegs().get(1).request();
        assertThat(request.address().dialTarget()).isEqualTo("client:agent-" + web);
        assertThat(request.outbound()).isFalse();
        assertThat(redis.hasKey("dialer:ring-first:" + callSid())).as("still unanswered").isTrue();

        legStatus(lastLeg(), "ringing", 1, null);
        legStatus(lastLeg(), "in-progress", 2, null);
        assertThat(status(web)).isEqualTo("BUSY");
        assertThat(redis.hasKey("dialer:ring-first:" + callSid())).isFalse();
        verify(contactEvents).openAgent(eq(contactId()), eq(tenantId), eq(web), any());
        adapter.simulateCustomerAnswered(callSid());
        adapter.hangupCall(callSid());
        legStatus(lastLeg(), "completed", 3, 200);
        hangupEvent(web);

        assertThat(status(web)).isEqualTo("AFTER_CONTACT");
        assertThat(queue.all()).as("no mobile auto-return for a browser agent").isEmpty();
        assertThat(contact().get("status")).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("/reject: zadanie przekazania przepadlo - rekoncyliacja przejmuje po 10 s, przed limitem 60 s")
    void aLostTakeoverTaskIsPickedUpByTheReconciliation() {
        UUID a = agent(true);
        UUID web = agent(false);
        UUID c = agent(true);
        record();
        dial(a);
        reject();
        ringFirst.setTakeoverExecutor(task -> { }); // the instance dies with the task
        onThreadOfTenant(() -> assertThat(ringFirst.declineWebOffer(tenantId, contactId(), web)).isTrue());

        clock.advance(Duration.ofSeconds(11));
        ringFirst.reconcileOutboundLegs();

        assertThat(rung()).containsExactly(a, web, c);
        assertThat(call().getStatus()).isNotEqualTo(CallSession.CallStatus.ENDED);
    }

    @Test
    @DisplayName("domniemane odebranie nogi przejmowalnej: etap AGENT otwarty i zamkniety")
    void anImpliedAnswerRecordsTheAgentStage() {
        UUID a = agent(true);
        record();
        dial(a);
        UUID contactId = contactId();

        legStatus(lastLeg(), "completed", 1, 200);

        verify(contactEvents).openAgent(eq(contactId), eq(tenantId), eq(a), any());
        verify(contactEvents).closeAgent(contactId, tenantId);
    }

    @Test
    @DisplayName("/reject: BREAK przed odpowiedzia, przekazanie dalej poza watkiem requestu")
    void theTakeoverOfARejectedOfferLeavesTheRequestThread() {
        UUID a = agent(true);
        UUID web = agent(false);
        UUID c = agent(true);
        record();
        dial(a);
        reject();
        List<Runnable> handedOff = new ArrayList<>();
        ringFirst.setTakeoverExecutor(handedOff::add);

        onThreadOfTenant(() -> assertThat(ringFirst.declineWebOffer(tenantId, contactId(), web)).isTrue());

        assertThat(status(web)).isEqualTo("BREAK");
        assertThat(rung()).containsExactly(a, web);

        handedOff.forEach(Runnable::run); // a pool thread: no tenant of its own

        assertThat(rung()).containsExactly(a, web, c);
        assertThat(TenantContext.getTenantIdOrNull()).isNull();
    }

    @Test
    @DisplayName("odrzucenie oferty WEB: BREAK REJECTED, karta wycofana, klient zostaje, przejmuje nastepny")
    void decliningTheBrowserOfferPassesItOn() {
        UUID a = agent(true);
        UUID web = agent(false);
        UUID c = agent(true);
        record();
        dial(a);
        reject();
        adapter.simulateCustomerAnswered(callSid());

        onThreadOfTenant(() -> assertThat(ringFirst.declineWebOffer(tenantId, contactId(), web)).isTrue()); // HTTP /reject

        assertThat(status(web)).isEqualTo("BREAK");
        assertThat(reason(web)).isEqualTo("REJECTED");
        assertThat(rung()).containsExactly(a, web, c);
        assertThat(sentTo(web)).extracting(WebSocketEvent::eventType).contains("CALL_OFFER_WITHDRAWN")
                .doesNotContain("CALL_ANSWERED_BY_AGENT");
        assertThat(call().getStatus()).isNotEqualTo(CallSession.CallStatus.ENDED);
        assertThat(ringFirst.declineWebOffer(tenantId, contactId(), web)).isFalse();
    }

    @Test
    @DisplayName("agent WEB kliknal Odbierz (BUSY), ale noga sie nie polaczyla: BREAK")
    void unconnectedWebAnswerStillEndsInBreak() {
        UUID a = agent(true);
        UUID web = agent(false);
        record();
        dial(a);
        reject();
        claims.recordAnswered(tenantId, web, contactId().toString());
        seed.update("UPDATE app_user SET status = 'BUSY' WHERE user_id = ?", web);

        noAnswer();

        assertThat(status(web)).isEqualTo("BREAK");
        assertThat(reason(web)).isEqualTo("NO_ANSWER");
        assertThat(claims.isOfferMissed(tenantId, web)).as("a late BUSY of the client is refused").isTrue();
    }

    @Test
    @DisplayName("klient rozlacza sie po 'Odbierz' w przegladarce, przed polaczeniem nogi: CANCELED, agent AVAILABLE")
    void customerHangupAfterTheBrowserAnswered() {
        UUID a = agent(true);
        UUID web = agent(false);
        record();
        dial(a);
        reject();
        adapter.simulateCustomerAnswered(callSid());
        claims.recordAnswered(tenantId, web, contactId().toString());
        seed.update("UPDATE app_user SET status = 'BUSY' WHERE user_id = ?", web);

        adapter.hangupCall(callSid());
        hangupEvent(web);

        var withdrawn = sentTo(web);
        assertThat(withdrawn).extracting(WebSocketEvent::eventType).containsOnlyOnce("CALL_OFFER_WITHDRAWN");
        assertThat(((WebSocketEvent.CallOfferWithdrawnPayload) withdrawn.get(0).payload()).reason())
                .isEqualTo("CANCELED");
        assertThat(status(web)).isEqualTo("AVAILABLE");
        assertThat(claims.isOfferMissed(tenantId, web)).isTrue();
        assertThat(contact().get("status")).isEqualTo("ABANDONED");
    }

    @Test
    @DisplayName("przekazanie, ktore nie udaje sie zbyt dlugo: klient rozlaczony, nie czeka bez konca")
    void aFailingTakeoverIsBounded() {
        UUID a = agent(true);
        agent(true);
        record();
        dial(a);
        String sid = callSid();
        redis.opsForValue().set("dialer:ring-first-takeover:" + tenantId + ":" + contactId(), "1");

        reject();
        assertThat(adapter.getCallSession(sid).getStatus()).isNotEqualTo(CallSession.CallStatus.ENDED);
        clock.advance(Duration.ofSeconds(61));
        ringFirst.reconcileOutboundLegs();

        assertThat(adapter.getCallSession(sid).getStatus()).isEqualTo(CallSession.CallStatus.ENDED);
        assertThat(rung()).containsExactly(a);
    }

    // =========================================================================
    // Scheduled callbacks
    // =========================================================================

    private UUID callback(UUID agentId) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO scheduled_callback (callback_id, tenant_id, agent_id, phone, scheduled_at, status) "
                        + "VALUES (?, ?, ?, ?, NOW() - INTERVAL '1 minute', 'PENDING')", id, tenantId, agentId, PHONE);
        return id;
    }

    private Map<String, Object> callbackRow(UUID id) {
        return seed.queryForMap("SELECT status, scheduled_at > NOW() AS later FROM scheduled_callback "
                + "WHERE callback_id = ?", id);
    }

    private void runExecutor() {
        executor.executeScheduledCallbacks();
    }

    @Test
    @DisplayName("oddzwonienie odebrane: jedno AFTER_CONTACT i jeden powrot")
    void answeredCallbackGivesExactlyOneAfterContact() {
        UUID a = agent(true);
        UUID id = callback(a);

        runExecutor();
        assertThat(rung()).containsExactly(a);
        assertThat(adapter.startedAgentLegs().get(0).request().outbound()).isFalse();
        legStatus(lastLeg(), "in-progress", 1, null);
        adapter.simulateCustomerAnswered(callSid());
        adapter.hangupCall(callSid());
        legStatus(lastLeg(), "completed", 2, 200);
        hangupEvent(a);

        assertThat(callbackRow(id).get("status")).isEqualTo("COMPLETED");
        assertThat(transitionsTo(AppUser.UserStatus.AFTER_CONTACT)).isEqualTo(1);
        assertThat(queue.all()).hasSize(1);
    }

    @Test
    @DisplayName("oddzwonienie bez agenta: wraca na liste z opoznieniem, a po limicie ma status FAILED")
    void callbackReturnsToTheListWithALimit() {
        UUID a = agent(true);
        UUID id = callback(a);

        for (int round = 1; round <= 4; round++) {
            seed.update("UPDATE app_user SET status = 'AVAILABLE', status_reason = NULL WHERE user_id = ?", a);
            seed.update("UPDATE scheduled_callback SET scheduled_at = NOW() - INTERVAL '1 minute' "
                    + "WHERE callback_id = ?", id);
            seed.update("UPDATE contact SET status = 'ERROR' WHERE tenant_id = ?", tenantId);
            int legsBefore = adapter.startedAgentLegs().size();
            runExecutor();
            assertThat(adapter.startedAgentLegs()).hasSize(legsBefore + 1);
            reject();
            assertThat(callbackRow(id).get("status")).as("round " + round).isEqualTo(round <= 3 ? "PENDING" : "FAILED");
            if (round <= 3) {
                assertThat(callbackRow(id).get("later")).isEqualTo(true);
            }
        }
        verify(events, atLeastOnce()).publishHangup(any(), any(), eq(tenantId), eq(a), any(), any(),
                eq(TelephonyAdapter.OUTCOME_AGENT_LEG_FAILED));
    }

    @Test
    @DisplayName("oddzwonienie kampanii bez agenta: rekord wraca do CALLBACK, proby bez zmian")
    void campaignCallbackRecordWaitsForTheCallback() {
        UUID a = agent(true);
        UUID record = record();
        seed.update("UPDATE campaign_contact SET status = 'CALLBACK', attempt_count = 2 WHERE record_id = ?", record);
        UUID id = callback(a);
        seed.update("UPDATE scheduled_callback SET campaign_id = ?, campaign_contact_record_id = ? "
                + "WHERE callback_id = ?", campaignId, record, id);

        runExecutor();
        reject();

        assertThat(callbackRow(id).get("status")).isEqualTo("PENDING");
        assertThat(recordRow(record).get("status")).isEqualTo("CALLBACK");
        assertThat(recordRow(record).get("attempt_count")).isEqualTo(2);
    }

    @Test
    @DisplayName("agent MOBILE bez urzadzenia: oddzwonienie czeka w PENDING")
    void callbackWaitsForAReachablePhone() {
        UUID a = agent(true);
        unreachable.add(a);
        UUID id = callback(a);

        runExecutor();

        assertThat(callbackRow(id).get("status")).isEqualTo("PENDING");
        assertThat(seed.queryForObject("SELECT count(*) FROM contact WHERE tenant_id = ?", Integer.class, tenantId))
                .isZero();
    }
}
