package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.exception.AgentLockTimeoutException;
import com.contactcenter.domain.exception.CrossTenantAccessException;
import com.contactcenter.domain.mobiledevice.AgentVoiceEndpointService.VoiceEndpointState;
import com.contactcenter.domain.mobiledevice.VoiceEndpointConflictException.Code;
import com.contactcenter.domain.websocket.SessionCloseReason;
import com.contactcenter.domain.websocket.WebSocketEvent;
import com.contactcenter.domain.websocket.WebSocketEventBroadcaster;
import com.contactcenter.infrastructure.lock.AdvisoryLockKeys;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * BE-353 on a REAL PostgreSQL under a role WITHOUT BYPASSRLS: {@code GET/PUT voice-endpoint} rules, the event after
 * commit for every automatic switch to WEB, and the concurrency of the switch with registration and revocation (no
 * {@code MOBILE} committed on a device revoked by a finished transaction). No {@code TenantContext} anywhere.
 */
@DisplayName("AgentVoiceEndpointService (BE-353, prawdziwa baza + RLS)")
class AgentVoiceEndpointIntegrationTest {

    private static final String ROLE = "cc_be353_voice";
    private static final String NAME = "Tenant BE-353 ";

    private static HikariDataSource superuserPool;
    private static HikariDataSource restrictedPool;
    private static JdbcTemplate owner;
    private static AnnotationConfigApplicationContext ctx;
    private static MobileDeviceServiceImpl devices;
    private static AgentVoiceEndpointServiceImpl service;
    private static final WebSocketEventBroadcaster BROADCASTER = mock(WebSocketEventBroadcaster.class);

    private UUID tenant;
    private UUID agent;
    private UUID installation;
    private UUID sid;
    private final AtomicInteger tokenSeq = new AtomicInteger();

    @BeforeAll
    static void start() {
        superuserPool = PostgresTestDatabase.superuserPool(3);
        owner = new JdbcTemplate(superuserPool);
        String password = PostgresTestDatabase.createRestrictedLoginRole(owner, ROLE);
        restrictedPool = PostgresTestDatabase.pool(ROLE, password, 12);
        ctx = JpaTestContext.create(restrictedPool, new Class<?>[]{AgentMobileDevice.class},
                new Class<?>[]{AgentMobileDeviceRepository.class}, c -> {
                    c.registerBean(JdbcTemplate.class, () -> new JdbcTemplate(restrictedPool));
                    c.registerBean(WebSocketEventBroadcaster.class, () -> BROADCASTER);
                    c.registerBean(VoiceEndpointEventPublisher.class,
                            () -> new VoiceEndpointEventPublisher(BROADCASTER));
                    c.registerBean(VoiceEndpointRepository.class,
                            () -> new VoiceEndpointRepository(c.getBean(JdbcTemplate.class), 500, 300));
                    c.registerBean("mobileDeviceService", MobileDeviceServiceImpl.class,
                            () -> new MobileDeviceServiceImpl(c.getBean(AgentMobileDeviceRepository.class),
                                    c.getBean(VoiceEndpointEventPublisher.class), Duration.ofSeconds(60),
                                    Duration.ofDays(90), Duration.ofDays(30), Duration.ofDays(7), java.time.Clock.systemUTC()));
                    c.registerBean("agentVoiceEndpointService", AgentVoiceEndpointServiceImpl.class,
                            () -> new AgentVoiceEndpointServiceImpl(c.getBean(VoiceEndpointRepository.class),
                                    c.getBean(AgentMobileDeviceRepository.class),
                                    c.getBean(MobileDeviceServiceImpl.class),
                                    c.getBean(VoiceEndpointEventPublisher.class)));
                });
        devices = ctx.getBean(MobileDeviceServiceImpl.class);
        service = ctx.getBean(AgentVoiceEndpointServiceImpl.class);
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        restrictedPool.close();
        superuserPool.close();
    }

    @BeforeEach
    void setUp() {
        TenantContext.clear();
        clearInvocations(BROADCASTER);
        tenant = newTenant(true);
        agent = insertUser(tenant);
        installation = UUID.randomUUID();
        sid = UUID.randomUUID();
        insertFamily(agent, tenant, sid);
    }

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
        String sub = "SELECT tenant_id FROM tenant WHERE name LIKE ?";
        owner.update("DELETE FROM contact WHERE tenant_id IN (" + sub + ")", NAME + "%");
        owner.update("DELETE FROM agent_mobile_device WHERE tenant_id IN (" + sub + ")", NAME + "%");
        owner.update("DELETE FROM refresh_token WHERE tenant_id IN (" + sub + ")", NAME + "%");
        owner.update("DELETE FROM app_user WHERE tenant_id IN (" + sub + ")", NAME + "%");
    }

    // ---- helpers ------------------------------------------------------------------------------------------

    private UUID newTenant(boolean mobileEnabled) {
        UUID id = PostgresTestDatabase.insertTenant(owner, NAME + UUID.randomUUID());
        owner.update("UPDATE tenant SET mobile_app_enabled = ? WHERE tenant_id = ?", mobileEnabled, id);
        return id;
    }

    private UUID insertUser(UUID tenantId) {
        UUID user = UUID.randomUUID();
        owner.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) VALUES (?, ?, 'AGENT', ?, ?)",
                user, tenantId, "be353-" + user + "@example.test", "x".repeat(60));
        return user;
    }

    private void insertFamily(UUID user, UUID tenantId, UUID familySid) {
        UUID tokenId = UUID.randomUUID();
        owner.update("""
                INSERT INTO refresh_token (token_id, user_id, tenant_id, token_hash, expires_at, is_revoked, session_id)
                VALUES (?, ?, ?, ?, now() + interval '7 days', FALSE, ?)""", tokenId, user, tenantId,
                "t-" + tokenId + "-" + tokenSeq.incrementAndGet(), familySid);
    }

    private void registerDevice(UUID user, UUID inst, UUID familySid) {
        devices.register(new RegisterMobileDeviceCommand(tenant, user, inst, "ANDROID", familySid, "1.0", "14", "Pixel"));
    }

    private String column(UUID user) {
        return owner.queryForObject("SELECT voice_endpoint FROM app_user WHERE user_id = ?", String.class, user);
    }

    private Instant changedAt(UUID user) {
        java.sql.Timestamp t = owner.queryForObject(
                "SELECT voice_endpoint_changed_at FROM app_user WHERE user_id = ?", java.sql.Timestamp.class, user);
        return t == null ? null : t.toInstant();
    }

    private void forceColumn(UUID user, String value) {
        owner.update("UPDATE app_user SET voice_endpoint = ? WHERE user_id = ?", value, user);
    }

    private void openPhoneContact(UUID user, String status) {
        owner.update("INSERT INTO contact (contact_id, tenant_id, channel, direction, status, agent_id) "
                + "VALUES (?, ?, 'PHONE', 'INBOUND', ?, ?)", UUID.randomUUID(), tenant, status, user);
    }

    /** Events sent to {@code user} since the last clear, in order. */
    private List<WebSocketEvent> eventsTo(UUID user) {
        ArgumentCaptor<WebSocketEvent> captor = ArgumentCaptor.forClass(WebSocketEvent.class);
        verify(BROADCASTER, org.mockito.Mockito.atLeast(0)).sendToUser(eq(user), captor.capture());
        return captor.getAllValues();
    }

    private WebSocketEvent.VoiceEndpointChangedPayload payload(WebSocketEvent e) {
        return (WebSocketEvent.VoiceEndpointChangedPayload) e.payload();
    }

    // ---- PUT / GET ----------------------------------------------------------------------------------------

    @Test
    @DisplayName("PUT MOBILE z żywym urządzeniem: zapis kolumny i czasu, zdarzenie USER_SELECTED po commicie")
    void switchToMobile() {
        registerDevice(agent, installation, sid);

        VoiceEndpointState state = service.switchTo(tenant, agent, VoiceEndpoint.MOBILE);

        assertThat(state.endpoint()).isEqualTo(VoiceEndpoint.MOBILE);
        assertThat(state.mobileDeviceAvailable()).isTrue();
        assertThat(column(agent)).isEqualTo("MOBILE");
        assertThat(changedAt(agent)).isEqualTo(state.changedAt());
        List<WebSocketEvent> events = eventsTo(agent);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).eventType()).isEqualTo(WebSocketEvent.TYPE_VOICE_ENDPOINT_CHANGED);
        assertThat(events.get(0).tenantId()).isEqualTo(tenant);
        assertThat(payload(events.get(0)).endpoint()).isEqualTo("MOBILE");
        assertThat(payload(events.get(0)).changedAt()).isEqualTo(state.changedAt());
        assertThat(payload(events.get(0)).reason()).isEqualTo("USER_SELECTED");
    }

    @Test
    @DisplayName("PUT MOBILE bez urządzenia: 409 NO_ACTIVE_DEVICE, nic nie zapisane i nic nie wysłane")
    void mobileWithoutDevice() {
        assertThatThrownBy(() -> service.switchTo(tenant, agent, VoiceEndpoint.MOBILE))
                .isInstanceOfSatisfying(VoiceEndpointConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.NO_ACTIVE_DEVICE));
        assertThat(column(agent)).isEqualTo("WEB");
        verify(BROADCASTER, never()).sendToUser(any(), any());
    }

    @Test
    @DisplayName("PUT MOBILE z urządzeniem po wygaśnięciu rodziny refresh (bez haka): 409 NO_ACTIVE_DEVICE (M2)")
    void mobileWithDeadFamily() {
        registerDevice(agent, installation, sid);
        owner.update("UPDATE refresh_token SET is_revoked = TRUE WHERE user_id = ?", agent);

        assertThatThrownBy(() -> service.switchTo(tenant, agent, VoiceEndpoint.MOBILE))
                .isInstanceOfSatisfying(VoiceEndpointConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.NO_ACTIVE_DEVICE));
        assertThat(column(agent)).isEqualTo("WEB");
    }

    @Test
    @DisplayName("PUT MOBILE przy wyłączonej fladze tenanta: 409 NO_ACTIVE_DEVICE")
    void mobileWithTenantFlagOff() {
        registerDevice(agent, installation, sid);
        owner.update("UPDATE tenant SET mobile_app_enabled = FALSE WHERE tenant_id = ?", tenant);

        assertThatThrownBy(() -> service.switchTo(tenant, agent, VoiceEndpoint.MOBILE))
                .isInstanceOfSatisfying(VoiceEndpointConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.NO_ACTIVE_DEVICE));
    }

    @Test
    @DisplayName("zmiana w trakcie rozmowy (kontakt PHONE ASSIGNED / ACTIVE) = 409 CALL_IN_PROGRESS w obu kierunkach")
    void refusedDuringCall() {
        registerDevice(agent, installation, sid);
        openPhoneContact(agent, "ASSIGNED");
        assertThatThrownBy(() -> service.switchTo(tenant, agent, VoiceEndpoint.MOBILE))
                .isInstanceOfSatisfying(VoiceEndpointConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.CALL_IN_PROGRESS));
        assertThat(column(agent)).isEqualTo("WEB");

        owner.update("DELETE FROM contact WHERE tenant_id = ?", tenant);
        service.switchTo(tenant, agent, VoiceEndpoint.MOBILE);
        clearInvocations(BROADCASTER);
        openPhoneContact(agent, "ACTIVE");

        assertThatThrownBy(() -> service.switchTo(tenant, agent, VoiceEndpoint.WEB))
                .isInstanceOfSatisfying(VoiceEndpointConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.CALL_IN_PROGRESS));
        assertThat(column(agent)).isEqualTo("MOBILE");
        verify(BROADCASTER, never()).sendToUser(any(), any());
    }

    @Test
    @DisplayName("rozmowa innego agenta nie blokuje zmiany; kontakt EMAIL tego agenta też nie")
    void otherAgentsCallAndAsyncContactDoNotBlock() {
        registerDevice(agent, installation, sid);
        UUID other = insertUser(tenant);
        openPhoneContact(other, "ACTIVE");
        owner.update("INSERT INTO contact (contact_id, tenant_id, channel, direction, status, agent_id) "
                + "VALUES (?, ?, 'EMAIL', 'INBOUND', 'ACTIVE', ?)", UUID.randomUUID(), tenant, agent);

        assertThat(service.switchTo(tenant, agent, VoiceEndpoint.MOBILE).endpoint()).isEqualTo(VoiceEndpoint.MOBILE);
    }

    @Test
    @DisplayName("blokada przypisania zajęta dłużej niż limit: AgentLockTimeoutException (503), nic nie zapisane")
    void assignmentLockTimeout() throws Exception {
        registerDevice(agent, installation, sid);
        try (Connection holder = superuserPool.getConnection()) {
            holder.setAutoCommit(false);
            try (var ps = holder.prepareStatement(AdvisoryLockKeys.AGENT_ASSIGNMENT_LOCK_SQL)) {
                ps.setString(1, AdvisoryLockKeys.agentAssignmentKey(tenant, agent));
                ps.execute();
            }
            assertThatThrownBy(() -> service.switchTo(tenant, agent, VoiceEndpoint.MOBILE))
                    .isInstanceOf(AgentLockTimeoutException.class);
            holder.rollback();
        }
        assertThat(column(agent)).isEqualTo("WEB");
    }

    @Test
    @DisplayName("idempotencja: to samo PUT drugi raz nie zmienia czasu i nie wysyła zdarzenia")
    void idempotent() {
        registerDevice(agent, installation, sid);
        VoiceEndpointState first = service.switchTo(tenant, agent, VoiceEndpoint.MOBILE);
        clearInvocations(BROADCASTER);

        VoiceEndpointState second = service.switchTo(tenant, agent, VoiceEndpoint.MOBILE);

        assertThat(second.changedAt()).isEqualTo(first.changedAt());
        verify(BROADCASTER, never()).sendToUser(any(), any());
        VoiceEndpointState web = service.switchTo(tenant, insertUser(tenant), VoiceEndpoint.WEB);
        assertThat(web.endpoint()).isEqualTo(VoiceEndpoint.WEB);
        assertThat(web.changedAt()).isNull();
    }

    @Test
    @DisplayName("PUT WEB zdejmuje MOBILE (USER_SELECTED); urządzenie zostaje aktywne")
    void switchBackToWeb() {
        registerDevice(agent, installation, sid);
        service.switchTo(tenant, agent, VoiceEndpoint.MOBILE);
        clearInvocations(BROADCASTER);

        VoiceEndpointState state = service.switchTo(tenant, agent, VoiceEndpoint.WEB);

        assertThat(state.endpoint()).isEqualTo(VoiceEndpoint.WEB);
        assertThat(state.mobileDeviceAvailable()).isTrue();
        assertThat(column(agent)).isEqualTo("WEB");
        List<WebSocketEvent> events = eventsTo(agent);
        assertThat(events).hasSize(1);
        assertThat(payload(events.get(0)).endpoint()).isEqualTo("WEB");
        assertThat(payload(events.get(0)).reason()).isEqualTo("USER_SELECTED");
        assertThat(devices.findActiveDevice(tenant, agent)).isPresent();
    }

    @Test
    @DisplayName("użytkownik z innego tenanta / nieaktywny / nie-agent jest odrzucony przed zapisem")
    void foreignOrInactiveUserRefused() {
        UUID otherTenant = newTenant(true);
        assertThatThrownBy(() -> service.get(otherTenant, agent)).isInstanceOf(CrossTenantAccessException.class);
        assertThatThrownBy(() -> service.switchTo(otherTenant, agent, VoiceEndpoint.WEB))
                .isInstanceOf(CrossTenantAccessException.class);
        owner.update("UPDATE app_user SET is_active = FALSE WHERE user_id = ?", agent);
        assertThatThrownBy(() -> service.switchTo(tenant, agent, VoiceEndpoint.WEB))
                .isInstanceOf(CrossTenantAccessException.class);
    }

    @Test
    @DisplayName("M2: GET nie ufa kolumnie - MOBILE bez żywego urządzenia jest raportowane jako WEB i naprawiane z eventem")
    void getRepairsStaleMobile() {
        forceColumn(agent, "MOBILE");                    // no device row at all (failed hook, key change, ...)

        VoiceEndpointState state = service.get(tenant, agent);

        assertThat(state.endpoint()).isEqualTo(VoiceEndpoint.WEB);
        assertThat(state.mobileDeviceAvailable()).isFalse();
        assertThat(column(agent)).isEqualTo("WEB");
        List<WebSocketEvent> events = eventsTo(agent);
        assertThat(events).hasSize(1);
        assertThat(payload(events.get(0)).endpoint()).isEqualTo("WEB");
        assertThat(payload(events.get(0)).reason()).isEqualTo("DEVICE_UNAVAILABLE");
        // a healthy agent: read only, no event
        clearInvocations(BROADCASTER);
        assertThat(service.get(tenant, agent).endpoint()).isEqualTo(VoiceEndpoint.WEB);
        verify(BROADCASTER, never()).sendToUser(any(), any());
    }

    @Test
    @DisplayName("GET: MOBILE z żywym urządzeniem zostaje MOBILE; martwa rodzina (bez haka) = WEB i sprzątanie wiersza")
    void getVerifiesLiveness() {
        registerDevice(agent, installation, sid);
        service.switchTo(tenant, agent, VoiceEndpoint.MOBILE);
        assertThat(service.get(tenant, agent).endpoint()).isEqualTo(VoiceEndpoint.MOBILE);

        owner.update("UPDATE refresh_token SET is_revoked = TRUE WHERE user_id = ?", agent);
        clearInvocations(BROADCASTER);
        VoiceEndpointState state = service.get(tenant, agent);

        assertThat(state.endpoint()).isEqualTo(VoiceEndpoint.WEB);
        assertThat(state.mobileDeviceAvailable()).isFalse();
        assertThat(column(agent)).isEqualTo("WEB");
        assertThat(eventsTo(agent)).hasSize(1);           // exactly one: the sweep's, not a second from the repair
    }

    // ---- automatic switches publish the event ---------------------------------------------------------------

    private void mobileAgent(UUID user, UUID inst, UUID familySid) {
        registerDevice(user, inst, familySid);
        service.switchTo(tenant, user, VoiceEndpoint.MOBILE);
        clearInvocations(BROADCASTER);
    }

    private void assertSwitchedToWebEvent(UUID user) {
        assertThat(column(user)).isEqualTo("WEB");
        List<WebSocketEvent> events = eventsTo(user);
        assertThat(events).as("one event for %s", user).hasSize(1);
        assertThat(events.get(0).eventType()).isEqualTo("VOICE_ENDPOINT_CHANGED");
        assertThat(payload(events.get(0)).endpoint()).isEqualTo("WEB");
        assertThat(payload(events.get(0)).reason()).isEqualTo("DEVICE_UNAVAILABLE");
        assertThat(payload(events.get(0)).changedAt()).isEqualTo(changedAt(user));
    }

    @Test
    @DisplayName("hak zamknięcia sesji (LOGOUT, rodzina) przełącza na WEB i wysyła zdarzenie")
    void sessionHookPublishes() {
        mobileAgent(agent, installation, sid);
        devices.revokeDevicesOfSession(tenant, agent, sid, SessionCloseReason.LOGOUT);
        assertSwitchedToWebEvent(agent);
    }

    @Test
    @DisplayName("hak użytkownika (DEACTIVATED) i hak tenanta (TENANT_DEACTIVATED) wysyłają zdarzenie")
    void userAndTenantHooksPublish() {
        mobileAgent(agent, installation, sid);
        UUID second = insertUser(tenant);
        UUID secondSid = UUID.randomUUID();
        insertFamily(second, tenant, secondSid);
        mobileAgent(second, UUID.randomUUID(), secondSid);

        devices.revokeDevicesOfUser(tenant, agent, SessionCloseReason.DEACTIVATED);
        assertSwitchedToWebEvent(agent);
        assertThat(column(second)).isEqualTo("MOBILE");

        clearInvocations(BROADCASTER);
        devices.revokeDevicesOfTenant(tenant, SessionCloseReason.TENANT_DEACTIVATED);
        assertSwitchedToWebEvent(second);
        verify(BROADCASTER, never()).sendToUser(eq(agent), any());
    }

    @Test
    @DisplayName("wyłączenie mobileAppEnabled (revokeDevicesOfTenantMobileAppDisabled): zdarzenie do wszystkich agentów tenanta")
    void tenantFlagOffPublishes() {
        mobileAgent(agent, installation, sid);
        UUID second = insertUser(tenant);
        UUID secondSid = UUID.randomUUID();
        insertFamily(second, tenant, secondSid);
        mobileAgent(second, UUID.randomUUID(), secondSid);

        devices.revokeDevicesOfTenantMobileAppDisabled(tenant);

        assertSwitchedToWebEvent(agent);
        assertSwitchedToWebEvent(second);
    }

    @Test
    @DisplayName("współdzielony telefon: rejestracja agenta B przełącza agenta A na WEB i wysyła zdarzenie do A (nie do B)")
    void sharedPhoneReplacementPublishes() {
        mobileAgent(agent, installation, sid);
        UUID b = insertUser(tenant);
        UUID bSid = UUID.randomUUID();
        insertFamily(b, tenant, bSid);

        registerDevice(b, installation, bSid);

        assertSwitchedToWebEvent(agent);
        verify(BROADCASTER, never()).sendToUser(eq(b), any());
        assertThat(column(b)).isEqualTo("WEB");
    }

    @Test
    @DisplayName("własna wymiana urządzenia (nowa instalacja tego samego agenta) zostawia MOBILE i nic nie wysyła")
    void ownReplacementKeepsMobile() {
        mobileAgent(agent, installation, sid);

        registerDevice(agent, UUID.randomUUID(), sid);

        assertThat(column(agent)).isEqualTo("MOBILE");
        verify(BROADCASTER, never()).sendToUser(any(), any());
    }

    @Test
    @DisplayName("wyrejestrowanie (unregister) wysyła zdarzenie")
    void unregisterPublishes() {
        mobileAgent(agent, installation, sid);
        devices.unregister(tenant, agent, installation);
        assertSwitchedToWebEvent(agent);
    }

    @Test
    @DisplayName("leniwe sprzątanie przy odczycie (martwa rodzina) wysyła zdarzenie")
    void lazySweepPublishes() {
        mobileAgent(agent, installation, sid);
        owner.update("UPDATE refresh_token SET is_revoked = TRUE WHERE user_id = ?", agent);

        devices.findActiveDevice(tenant, agent);

        assertSwitchedToWebEvent(agent);
    }

    @Test
    @DisplayName("martwa rodzina po odrzuconym refresh (revokeDevicesOfDeadSession) wysyła zdarzenie")
    void deadSessionRefreshPublishes() {
        mobileAgent(agent, installation, sid);
        owner.update("UPDATE refresh_token SET is_revoked = TRUE WHERE user_id = ?", agent);

        devices.revokeDevicesOfDeadSession(tenant, agent, sid);

        assertSwitchedToWebEvent(agent);
    }

    @Test
    @DisplayName("retencja (purgeTenant, zamiatanie martwych) wysyła zdarzenie")
    void retentionSweepPublishes() {
        mobileAgent(agent, installation, sid);
        owner.update("UPDATE app_user SET is_active = FALSE WHERE user_id = ?", agent);

        devices.purgeTenant(tenant);

        assertSwitchedToWebEvent(agent);
    }

    @Test
    @DisplayName("zdarzenie dopiero po commicie: wycofana transakcja nie wysyła nic")
    void rolledBackSwitchSendsNothing() {
        mobileAgent(agent, installation, sid);
        var tx = new org.springframework.transaction.support.TransactionTemplate(
                ctx.getBean(org.springframework.transaction.PlatformTransactionManager.class));

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            devices.unregister(tenant, agent, installation);
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(column(agent)).isEqualTo("MOBILE");
        verify(BROADCASTER, never()).sendToUser(any(), any());
    }

    // ---- concurrency ---------------------------------------------------------------------------------------

    /** After any interleaving: a committed MOBILE must have a live device (the invariant of I1 / M2). */
    private void assertMobileImpliesLiveDevice(UUID user, String round) {
        if ("MOBILE".equals(column(user))) {
            assertThat(devices.findActiveDevice(tenant, user)).as("MOBILE needs a live device, %s", round).isPresent();
        }
    }

    @Test
    @DisplayName("I1: PUT MOBILE agenta B vs rejestracja agenta A na tym samym telefonie (20 rund): MOBILE nigdy bez żywego urządzenia")
    void sharedPhoneRewriteVersusSwitch() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 20; round++) {
                UUID inst = UUID.randomUUID();
                UUID a = insertUser(tenant);
                UUID aSid = UUID.randomUUID();
                insertFamily(a, tenant, aSid);
                UUID b = insertUser(tenant);
                UUID bSid = UUID.randomUUID();
                insertFamily(b, tenant, bSid);
                registerDevice(b, inst, bSid);
                CountDownLatch go = new CountDownLatch(1);
                Future<?> put = pool.submit(() -> {
                    go.await();
                    try {
                        return service.switchTo(tenant, b, VoiceEndpoint.MOBILE);
                    } catch (VoiceEndpointConflictException e) {
                        return null;                     // the registration won: no device, a legal outcome
                    }
                });
                Future<?> reg = pool.submit(() -> {
                    go.await();
                    registerDevice(a, inst, aSid);
                    return null;
                });
                go.countDown();
                put.get(30, TimeUnit.SECONDS);
                reg.get(30, TimeUnit.SECONDS);

                assertThat(devices.findActiveDevice(tenant, b)).as("round %s: b lost the phone", round).isEmpty();
                assertThat(column(b)).as("round %s: b must be on WEB", round).isEqualTo("WEB");
                assertThat(devices.findActiveDevice(tenant, a)).isPresent();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("PUT MOBILE vs hak wylogowania (20 rund): bez zakleszczeń, MOBILE nigdy bez żywego urządzenia")
    void switchVersusHook() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 20; round++) {
                UUID user = insertUser(tenant);
                UUID userSid = UUID.randomUUID();
                insertFamily(user, tenant, userSid);
                registerDevice(user, UUID.randomUUID(), userSid);
                CountDownLatch go = new CountDownLatch(1);
                Future<?> put = pool.submit(() -> {
                    go.await();
                    try {
                        return service.switchTo(tenant, user, VoiceEndpoint.MOBILE);
                    } catch (VoiceEndpointConflictException e) {
                        return null;
                    }
                });
                Future<?> hook = pool.submit(() -> {
                    go.await();
                    return devices.revokeDevicesOfSession(tenant, user, userSid, SessionCloseReason.LOGOUT);
                });
                go.countDown();
                put.get(30, TimeUnit.SECONDS);
                hook.get(30, TimeUnit.SECONDS);

                assertThat(column(user)).as("round %s", round).isEqualTo("WEB");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("PUT MOBILE vs rejestracja tego samego agenta (15 rund): bez zakleszczeń, spójny stan")
    void switchVersusOwnRegistration() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            registerDevice(agent, installation, sid);
            for (int round = 0; round < 15; round++) {
                UUID inst = UUID.randomUUID();
                boolean even = round % 2 == 0;
                CountDownLatch go = new CountDownLatch(1);
                Future<?> put = pool.submit(() -> {
                    go.await();
                    return service.switchTo(tenant, agent, even ? VoiceEndpoint.MOBILE : VoiceEndpoint.WEB);
                });
                Future<?> reg = pool.submit(() -> {
                    go.await();
                    registerDevice(agent, inst, sid);
                    return null;
                });
                go.countDown();
                put.get(30, TimeUnit.SECONDS);
                reg.get(30, TimeUnit.SECONDS);
                assertMobileImpliesLiveDevice(agent, "round " + round);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- registration resets a stale MOBILE (owner decision 2026-12-23) -----------------------------------------

    private void assertResetToWebWithOneEvent(UUID user) {
        assertThat(column(user)).isEqualTo("WEB");
        List<WebSocketEvent> events = eventsTo(user);
        assertThat(events).hasSize(1);
        assertThat(payload(events.get(0)).endpoint()).isEqualTo("WEB");
        assertThat(payload(events.get(0)).reason()).isEqualTo("DEVICE_UNAVAILABLE");
        assertThat(payload(events.get(0)).changedAt()).isEqualTo(changedAt(user));
    }

    @Test
    @DisplayName("rejestracja: kolumna MOBILE bez żadnego urządzenia -> WEB + DEVICE_UNAVAILABLE, urządzenie aktywne")
    void registrationResetsStaleMobileWithoutDevice() {
        forceColumn(agent, "MOBILE");

        registerDevice(agent, installation, sid);

        assertResetToWebWithOneEvent(agent);
        assertThat(devices.findActiveDevice(tenant, agent)).isPresent();
    }

    @Test
    @DisplayName("rejestracja: MOBILE i martwa rodzina starego urządzenia -> WEB, dokładnie jedno zdarzenie")
    void registrationResetsStaleMobileWithDeadDevice() {
        registerDevice(agent, installation, sid);
        service.switchTo(tenant, agent, VoiceEndpoint.MOBILE);
        owner.update("UPDATE refresh_token SET is_revoked = TRUE WHERE user_id = ?", agent);
        clearInvocations(BROADCASTER);
        UUID newSid = UUID.randomUUID();
        insertFamily(agent, tenant, newSid);

        registerDevice(agent, UUID.randomUUID(), newSid);

        assertResetToWebWithOneEvent(agent);
        assertThat(devices.findActiveDevice(tenant, agent)).isPresent();
    }

    @Test
    @DisplayName("rejestracja: ponowna rejestracja tego samego urządzenia przy MOBILE i żywym urządzeniu zostawia MOBILE")
    void registrationKeepsMobileWithLiveDevice() {
        mobileAgent(agent, installation, sid);

        registerDevice(agent, installation, sid);

        assertThat(column(agent)).isEqualTo("MOBILE");
        verify(BROADCASTER, never()).sendToUser(any(), any());
    }

    @Test
    @DisplayName("rejestracja przy kolumnie WEB: bez zmiany i bez zdarzenia")
    void registrationOnWebSendsNothing() {
        registerDevice(agent, installation, sid);
        assertThat(column(agent)).isEqualTo("WEB");
        verify(BROADCASTER, never()).sendToUser(any(), any());
    }

    // ---- M1: GET vs PUT / registration with a dead device ---------------------------------------------------

    /** Agent with a device whose refresh family is dead and a stale MOBILE column. */
    private UUID staleMobileAgent() {
        UUID user = insertUser(tenant);
        UUID userSid = UUID.randomUUID();
        insertFamily(user, tenant, userSid);
        registerDevice(user, UUID.randomUUID(), userSid);
        service.switchTo(tenant, user, VoiceEndpoint.MOBILE);
        owner.update("UPDATE refresh_token SET is_revoked = TRUE WHERE user_id = ?", user);
        return user;
    }

    @Test
    @DisplayName("M1: GET vs PUT tego samego agenta z martwym urządzeniem (20 rund): bez 40P01, ograniczone czasy")
    void getVersusPutWithDeadDevice() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 20; round++) {
                UUID user = staleMobileAgent();
                CountDownLatch go = new CountDownLatch(1);
                Future<VoiceEndpointState> get = pool.submit(() -> {
                    go.await();
                    return service.get(tenant, user);
                });
                Future<Object> put = pool.submit(() -> {
                    go.await();
                    try {
                        return service.switchTo(tenant, user, VoiceEndpoint.MOBILE);
                    } catch (VoiceEndpointConflictException e) {
                        return e.getCode();              // NO_ACTIVE_DEVICE: legal (device is dead)
                    }
                });
                go.countDown();
                assertThat(get.get(15, TimeUnit.SECONDS).endpoint()).as("round %s", round).isEqualTo(VoiceEndpoint.WEB);
                put.get(15, TimeUnit.SECONDS);
                assertThat(column(user)).as("round %s", round).isEqualTo("WEB");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("M1: GET vs rejestracja tego samego agenta z martwym urządzeniem (20 rund): bez 40P01")
    void getVersusRegistrationWithDeadDevice() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 20; round++) {
                UUID user = staleMobileAgent();
                UUID newSid = UUID.randomUUID();
                insertFamily(user, tenant, newSid);
                CountDownLatch go = new CountDownLatch(1);
                Future<VoiceEndpointState> get = pool.submit(() -> {
                    go.await();
                    return service.get(tenant, user);
                });
                Future<?> reg = pool.submit(() -> {
                    go.await();
                    registerDevice(user, UUID.randomUUID(), newSid);
                    return null;
                });
                go.countDown();
                get.get(15, TimeUnit.SECONDS);
                reg.get(15, TimeUnit.SECONDS);
                assertThat(column(user)).as("round %s: stale MOBILE reset by registration or repair", round)
                        .isEqualTo("WEB");
                assertThat(devices.findActiveDevice(tenant, user)).isPresent();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("GET (naprawa) vs leniwe sprzątanie (20 rund): dokładnie jedno zdarzenie DEVICE_UNAVAILABLE")
    void getRepairVersusSweepSendsOneEvent() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 20; round++) {
                UUID user = staleMobileAgent();
                clearInvocations(BROADCASTER);
                CountDownLatch go = new CountDownLatch(1);
                Future<?> get = pool.submit(() -> {
                    go.await();
                    return service.get(tenant, user);
                });
                Future<?> sweep = pool.submit(() -> {
                    go.await();
                    return devices.findActiveDevice(tenant, user);
                });
                go.countDown();
                get.get(15, TimeUnit.SECONDS);
                sweep.get(15, TimeUnit.SECONDS);

                assertThat(column(user)).as("round %s", round).isEqualTo("WEB");
                assertThat(eventsTo(user)).as("round %s: exactly one event", round).hasSize(1);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- bounded wait on the registry lock -----------------------------------------------------------------

    private Connection holdRegistryLock() throws Exception {
        Connection holder = superuserPool.getConnection();
        holder.setAutoCommit(false);
        try (var ps = holder.prepareStatement(AdvisoryLockKeys.AGENT_ASSIGNMENT_LOCK_SQL)) {
            ps.setString(1, AgentMobileDeviceRepository.agentLockKey(tenant, agent));
            ps.execute();
        }
        return holder;
    }

    @Test
    @DisplayName("zajęta blokada rejestru agenta: PUT i GET (kolumna MOBILE) kończą się w limicie wyjątkiem 503, WEB bez blokady")
    void registryLockWaitIsBounded() throws Exception {
        registerDevice(agent, installation, sid);
        service.switchTo(tenant, agent, VoiceEndpoint.MOBILE);
        Connection holder = holdRegistryLock();
        try {
            long start = System.nanoTime();
            assertThatThrownBy(() -> service.switchTo(tenant, agent, VoiceEndpoint.WEB))
                    .isInstanceOf(AgentLockTimeoutException.class);
            assertThatThrownBy(() -> service.get(tenant, agent)).isInstanceOf(AgentLockTimeoutException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
            assertThat(column(agent)).isEqualTo("MOBILE");

            forceColumn(agent, "WEB");                    // a WEB row takes no lock: answered at once
            assertThat(service.get(tenant, agent).endpoint()).isEqualTo(VoiceEndpoint.WEB);
        } finally {
            holder.rollback();
            holder.close();
        }
        assertThat(service.switchTo(tenant, agent, VoiceEndpoint.MOBILE).endpoint()).isEqualTo(VoiceEndpoint.MOBILE);
    }

    // ---- tenant-wide revoke over several chunks --------------------------------------------------------------

    @Test
    @DisplayName("odwołanie całego tenanta w kilku porcjach (porcja obniżona do 3, 8 agentów): wszyscy na WEB, po jednym zdarzeniu")
    void tenantWideRevokeAcrossChunks() {
        AgentMobileDeviceRepository repo = org.springframework.test.util.AopTestUtils
                .getTargetObject(ctx.getBean(AgentMobileDeviceRepository.class));
        List<UUID> users = new java.util.ArrayList<>();
        for (int i = 0; i < 8; i++) {
            UUID user = insertUser(tenant);
            UUID userSid = UUID.randomUUID();
            insertFamily(user, tenant, userSid);
            mobileAgent(user, UUID.randomUUID(), userSid);
            users.add(user);
        }
        clearInvocations(BROADCASTER);
        repo.setSwitchChunkForTest(3);
        try {
            devices.revokeDevicesOfTenantMobileAppDisabled(tenant);
        } finally {
            repo.setSwitchChunkForTest(1000);
        }
        for (UUID user : users) {
            assertSwitchedToWebEvent(user);
        }
    }

    // ---- T1: deterministic fresh snapshot of the two-statement revoke -------------------------------------------

    @Test
    @DisplayName("T1: odwołanie czeka na FOR SHARE urządzenia; po commicie PUT widzi świeży snapshot -> WEB + jedno zdarzenie")
    void revokeWaitsForSwitchAndUndoesIt() throws Exception {
        registerDevice(agent, installation, sid);
        UUID deviceId = devices.findActiveDevice(tenant, agent).orElseThrow().deviceId();
        AgentMobileDeviceRepository deviceRepo = ctx.getBean(AgentMobileDeviceRepository.class);
        VoiceEndpointRepository voiceRepo = ctx.getBean(VoiceEndpointRepository.class);
        var txm = ctx.getBean(org.springframework.transaction.PlatformTransactionManager.class);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        try {
            // tx1: what PUT MOBILE does (FOR SHARE on the live device, MOBILE written), NOT committed yet
            Future<?> tx1 = pool.submit(() -> {
                new org.springframework.transaction.support.TransactionTemplate(txm).executeWithoutResult(st -> {
                    Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
                    assertThat(deviceRepo.lockLiveDevice(tenant, agent, deviceId, now)).isTrue();
                    assertThat(voiceRepo.update(tenant, agent, VoiceEndpoint.MOBILE, now)).isTrue();
                    locked.countDown();
                    try {
                        commit.await(30, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
            });
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(column(agent)).as("uncommitted MOBILE is invisible").isEqualTo("WEB");

            Future<Integer> revoke = pool.submit(
                    () -> devices.revokeDevicesOfSession(tenant, agent, sid, SessionCloseReason.LOGOUT));
            // the revoke is really blocked on the device row (a lock wait of a backend running the revoke UPDATE)
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            boolean waiting = false;
            while (!waiting && System.nanoTime() < deadline) {
                Integer n = owner.queryForObject("SELECT count(*) FROM pg_stat_activity "
                        + "WHERE wait_event_type = 'Lock' AND query LIKE '%revoke_reason%'", Integer.class);
                waiting = n != null && n > 0;
                if (!waiting) {
                    Thread.sleep(50);
                }
            }
            assertThat(waiting).as("revoke must be waiting for the FOR SHARE lock").isTrue();
            assertThat(revoke.isDone()).isFalse();

            commit.countDown();
            tx1.get(15, TimeUnit.SECONDS);
            assertThat(revoke.get(15, TimeUnit.SECONDS)).isEqualTo(1);

            assertThat(column(agent)).as("fresh snapshot of statement 2 sees the committed MOBILE").isEqualTo("WEB");
            List<WebSocketEvent> events = eventsTo(agent);
            assertThat(events).hasSize(1);
            assertThat(payload(events.get(0)).endpoint()).isEqualTo("WEB");
            assertThat(payload(events.get(0)).reason()).isEqualTo("DEVICE_UNAVAILABLE");
            assertThat(payload(events.get(0)).changedAt()).isEqualTo(changedAt(agent));
        } finally {
            commit.countDown();
            pool.shutdownNow();
        }
    }
}
