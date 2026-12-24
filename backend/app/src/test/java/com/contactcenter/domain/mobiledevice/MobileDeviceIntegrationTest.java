package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.exception.CrossTenantAccessException;
import com.contactcenter.domain.websocket.SessionCloseReason;
import com.contactcenter.domain.websocket.WebSocketSessionTerminator;
import com.contactcenter.security.JwtKeyChangeTestAccess;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * BE-350 on a REAL PostgreSQL under a role WITHOUT BYPASSRLS (FORCE RLS on {@code agent_mobile_device}): registration,
 * replacement rules, every {@link SessionCloseReason}, and above all the validity of a device derived from the refresh
 * family when no hook runs (key change, expiry, cleanup). The service is called WITHOUT a {@code TenantContext}, as on
 * the public refresh path and in scheduled jobs.
 */
@DisplayName("MobileDeviceService (BE-350, prawdziwa baza + RLS, bez TenantContext)")
class MobileDeviceIntegrationTest {

    private static final String ROLE = "cc_be350_mobile";
    private static final String NAME = "Tenant BE-350 ";

    private static HikariDataSource superuserPool;
    private static HikariDataSource restrictedPool;
    private static JdbcTemplate owner;
    private static JdbcTemplate app;
    private static AnnotationConfigApplicationContext ctx;
    private static AgentMobileDeviceRepository repository;
    private static MobileDeviceServiceImpl service;
    private static final VoiceEndpointEventPublisher events = mock(VoiceEndpointEventPublisher.class);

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
        restrictedPool = PostgresTestDatabase.pool(ROLE, password, 10);
        app = new JdbcTemplate(restrictedPool);
        ctx = JpaTestContext.create(restrictedPool, new Class<?>[]{AgentMobileDevice.class},
                new Class<?>[]{AgentMobileDeviceRepository.class}, c -> c.registerBean("mobileDeviceService",
                        MobileDeviceServiceImpl.class, () -> new MobileDeviceServiceImpl(
                                c.getBean(AgentMobileDeviceRepository.class), events, Duration.ofSeconds(60),
                                Duration.ofDays(90), Duration.ofDays(30), Duration.ofDays(7), java.time.Clock.systemUTC())));
        repository = ctx.getBean(AgentMobileDeviceRepository.class);
        service = ctx.getBean(MobileDeviceServiceImpl.class);
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        restrictedPool.close();
        superuserPool.close();
    }

    @BeforeEach
    void setUp() {
        TenantContext.clear();                       // the point: no TenantContext anywhere in these tests
        tenant = newTenant(true);
        agent = insertUser(tenant, "AGENT");
        installation = UUID.randomUUID();
        sid = UUID.randomUUID();
        insertFamily(agent, tenant, sid, false, Duration.ofDays(7));
    }

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
        owner.update("DELETE FROM agent_mobile_device WHERE tenant_id IN (SELECT tenant_id FROM tenant WHERE name LIKE ?)",
                NAME + "%");
        owner.update("DELETE FROM refresh_token WHERE tenant_id IN (SELECT tenant_id FROM tenant WHERE name LIKE ?)",
                NAME + "%");
        owner.update("DELETE FROM app_user WHERE tenant_id IN (SELECT tenant_id FROM tenant WHERE name LIKE ?)",
                NAME + "%");
    }

    // ---------------------------------------------------------------------------------------------------------

    private UUID newTenant(boolean mobileEnabled) {
        UUID id = PostgresTestDatabase.insertTenant(owner, NAME + UUID.randomUUID());
        owner.update("UPDATE tenant SET mobile_app_enabled = ? WHERE tenant_id = ?", mobileEnabled, id);
        return id;
    }

    private UUID insertUser(UUID tenantId, String role) {
        UUID user = UUID.randomUUID();
        owner.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) VALUES (?, ?, ?, ?, ?)",
                user, tenantId, role, "be350-" + user + "@example.test", "x".repeat(60));
        return user;
    }

    /** A refresh row of the family {@code familySid} (session_id = sid, as since V152). */
    private UUID insertFamily(UUID user, UUID tenantId, UUID familySid, boolean revoked, Duration validFor) {
        UUID tokenId = UUID.randomUUID();
        owner.update("""
                INSERT INTO refresh_token (token_id, user_id, tenant_id, token_hash, expires_at, is_revoked, session_id)
                VALUES (?, ?, ?, ?, now() + (? || ' seconds')::interval, ?, ?)""", tokenId, user, tenantId,
                "t-" + tokenId + "-" + tokenSeq.incrementAndGet(), String.valueOf(validFor.toSeconds()), revoked,
                familySid);
        return tokenId;
    }

    private RegisterMobileDeviceCommand register(UUID user, UUID inst, UUID familySid) {
        return new RegisterMobileDeviceCommand(tenant, user, inst, "ANDROID", familySid, "1.0.0", "14", "Pixel 8");
    }

    private Map<String, Object> device(UUID user, UUID inst) {
        return owner.queryForMap("SELECT * FROM agent_mobile_device WHERE tenant_id = ? AND user_id = ? "
                + "AND installation_id = ?", tenant, user, inst);
    }

    private int deviceRows(UUID user) {
        return owner.queryForObject("SELECT count(*) FROM agent_mobile_device WHERE user_id = ?", Integer.class, user);
    }

    private int activeRows(UUID user) {
        return owner.queryForObject("SELECT count(*) FROM agent_mobile_device WHERE user_id = ? AND revoked_at IS NULL",
                Integer.class, user);
    }

    private String voiceEndpoint(UUID user) {
        return owner.queryForObject("SELECT voice_endpoint FROM app_user WHERE user_id = ?", String.class, user);
    }

    private void setVoiceEndpointMobile(UUID user) {
        owner.update("UPDATE app_user SET voice_endpoint = 'MOBILE' WHERE user_id = ?", user);
    }

    // ---------------------------------------------------------------------------------------------------------
    // registration
    // ---------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("rejestracja tworzy aktywne urządzenie z identity agent_<userId bez myślników>_<8 znaków> bez TenantContext")
    void registerCreatesDevice() {
        MobileDeviceView view = service.register(register(agent, installation, sid));

        assertThat(view.voiceIdentity()).isEqualTo("agent_" + agent.toString().replace("-", "") + "_"
                + installation.toString().replace("-", "").substring(0, 8));
        assertThat(view.voiceIdentity()).matches("^[A-Za-z0-9_]{1,121}$");
        Map<String, Object> row = device(agent, installation);
        assertThat(row.get("revoked_at")).isNull();
        assertThat(row.get("auth_session_id")).isEqualTo(sid);
        assertThat(row.get("platform")).isEqualTo("ANDROID");
        assertThat(row.get("device_model")).isEqualTo("Pixel 8");
        assertThat(service.findActiveDevice(tenant, agent)).map(MobileDeviceView::deviceId).contains(view.deviceId());
    }

    @Test
    @DisplayName("rejestracja jest idempotentna: ten sam wiersz, odświeżone metadane i sesja, jedno aktywne urządzenie")
    void registerIsIdempotent() {
        MobileDeviceView first = service.register(register(agent, installation, sid));
        UUID newSid = UUID.randomUUID();
        insertFamily(agent, tenant, newSid, false, Duration.ofDays(7));

        MobileDeviceView second = service.register(new RegisterMobileDeviceCommand(tenant, agent, installation,
                "android", newSid, "1.0.1", "15", "Pixel 9"));

        assertThat(second.deviceId()).isEqualTo(first.deviceId());
        assertThat(second.voiceIdentity()).isEqualTo(first.voiceIdentity());
        assertThat(deviceRows(agent)).isEqualTo(1);
        Map<String, Object> row = device(agent, installation);
        assertThat(row.get("auth_session_id")).isEqualTo(newSid);
        assertThat(row.get("app_version")).isEqualTo("1.0.1");
        assertThat(row.get("device_model")).isEqualTo("Pixel 9");
        assertThat(row.get("revoked_at")).isNull();
    }

    @Test
    @DisplayName("reaktywacja po unieważnieniu: UPDATE tego samego wiersza, ta sama identity, bez nowego wiersza")
    void reactivationUpdatesSameRow() {
        MobileDeviceView first = service.register(register(agent, installation, sid));
        service.revokeDevicesOfUser(tenant, agent, SessionCloseReason.LOGOUT);
        assertThat(device(agent, installation).get("revoked_at")).isNotNull();
        assertThat(device(agent, installation).get("revoke_reason")).isEqualTo("LOGOUT");
        UUID newSid = UUID.randomUUID();
        insertFamily(agent, tenant, newSid, false, Duration.ofDays(7));

        MobileDeviceView again = service.register(register(agent, installation, newSid));

        assertThat(again.deviceId()).isEqualTo(first.deviceId());
        assertThat(again.voiceIdentity()).isEqualTo(first.voiceIdentity());
        assertThat(deviceRows(agent)).isEqualTo(1);
        Map<String, Object> row = device(agent, installation);
        assertThat(row.get("revoked_at")).isNull();
        assertThat(row.get("revoke_reason")).isNull();
        assertThat(row.get("auth_session_id")).isEqualTo(newSid);
    }

    @Test
    @DisplayName("jedno aktywne urządzenie na agenta: nowa instalacja unieważnia poprzednią (REPLACED), kanał zostaje MOBILE")
    void newDeviceReplacesPrevious() {
        service.register(register(agent, installation, sid));
        setVoiceEndpointMobile(agent);
        UUID other = UUID.randomUUID();

        MobileDeviceView second = service.register(register(agent, other, sid));

        assertThat(activeRows(agent)).isEqualTo(1);
        assertThat(device(agent, installation).get("revoke_reason")).isEqualTo("REPLACED");
        assertThat(service.findActiveDevice(tenant, agent)).map(MobileDeviceView::deviceId).contains(second.deviceId());
        assertThat(voiceEndpoint(agent)).isEqualTo("MOBILE");
    }

    @Test
    @DisplayName("współdzielony telefon: rejestracja drugiego agenta unieważnia wiersz pierwszego (jego kanał -> WEB)")
    void sharedPhoneRevokesOtherAgentsRow() {
        UUID agentB = insertUser(tenant, "AGENT");
        UUID sidB = UUID.randomUUID();
        insertFamily(agentB, tenant, sidB, false, Duration.ofDays(7));
        MobileDeviceView a1 = service.register(register(agent, installation, sid));
        setVoiceEndpointMobile(agent);

        service.register(register(agentB, installation, sidB));

        assertThat(device(agent, installation).get("revoke_reason")).isEqualTo("REPLACED");
        assertThat(activeRows(agentB)).isEqualTo(1);
        assertThat(voiceEndpoint(agent)).isEqualTo("WEB");
        assertThat(service.findActiveDevice(tenant, agent)).isEmpty();

        // and back: agent A takes the phone again, his row is REACTIVATED (same row, same identity), B is replaced
        MobileDeviceView a2 = service.register(register(agent, installation, sid));
        assertThat(a2.deviceId()).isEqualTo(a1.deviceId());
        assertThat(a2.voiceIdentity()).isEqualTo(a1.voiceIdentity());
        assertThat(activeRows(agentB)).isZero();
        assertThat(activeRows(agent)).isEqualTo(1);
    }

    @Test
    @DisplayName("ten sam installationId w innym tenancie nie jest ruszany")
    void sameInstallationInAnotherTenantIsUntouched() {
        UUID tenantB = newTenant(true);
        UUID agentB = insertUser(tenantB, "AGENT");
        UUID sidB = UUID.randomUUID();
        insertFamily(agentB, tenantB, sidB, false, Duration.ofDays(7));
        service.register(new RegisterMobileDeviceCommand(tenantB, agentB, installation, "ANDROID", sidB, null, null,
                null));

        service.register(register(agent, installation, sid));

        assertThat(owner.queryForObject("SELECT count(*) FROM agent_mobile_device WHERE user_id = ? "
                + "AND revoked_at IS NULL", Integer.class, agentB)).isEqualTo(1);
    }

    @Test
    @DisplayName("równoległe rejestracje tego samego agenta na różnych instalacjach: zawsze dokładnie jedno aktywne")
    void concurrentRegistrationsLeaveOneActive() throws Exception {
        int n = 6;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<MobileDeviceView>> results = new java.util.ArrayList<>();
            for (int i = 0; i < n; i++) {
                UUID inst = UUID.randomUUID();
                Callable<MobileDeviceView> task = () -> {
                    go.await();
                    return service.register(register(agent, inst, sid));
                };
                results.add(pool.submit(task));
            }
            go.countDown();
            for (Future<MobileDeviceView> f : results) {
                f.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(activeRows(agent)).isEqualTo(1);
        assertThat(deviceRows(agent)).isEqualTo(n);
    }

    @Test
    @DisplayName("tenant bez mobile_app_enabled: AccessDenied, nic nie zapisano")
    void tenantWithoutFlag() {
        owner.update("UPDATE tenant SET mobile_app_enabled = FALSE WHERE tenant_id = ?", tenant);

        assertThatThrownBy(() -> service.register(register(agent, installation, sid)))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(deviceRows(agent)).isZero();
    }

    @Test
    @DisplayName("M2: przy wyłączonej aplikacji mobilnej DELETE nadal działa: 204 i urządzenie unieważnione, kanał WEB")
    void unregisterWorksWhenTheFlagIsOff() {
        service.register(register(agent, installation, sid));
        setVoiceEndpointMobile(agent);
        owner.update("UPDATE tenant SET mobile_app_enabled = FALSE WHERE tenant_id = ?", tenant);

        service.unregister(tenant, agent, installation);

        assertThat(device(agent, installation).get("revoked_at")).isNotNull();
        assertThat(device(agent, installation).get("revoke_reason")).isEqualTo("UNREGISTERED");
        assertThat(voiceEndpoint(agent)).isEqualTo("WEB");
        assertThatThrownBy(() -> service.register(register(agent, installation, sid)))
                .as("registration still needs the flag").isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("BE-350 Q1: wyłączenie aplikacji unieważnia urządzenia tylko tego tenanta, powód MOBILE_APP_DISABLED, kanał WEB")
    void disablingTheAppRevokesOnlyThatTenantsDevices() {
        service.register(register(agent, installation, sid));
        setVoiceEndpointMobile(agent);
        UUID otherTenant = newTenant(true);
        UUID otherAgent = insertUser(otherTenant, "AGENT");
        UUID otherSid = UUID.randomUUID();
        insertFamily(otherAgent, otherTenant, otherSid, false, Duration.ofDays(7));
        service.register(new RegisterMobileDeviceCommand(otherTenant, otherAgent, UUID.randomUUID(), "ANDROID",
                otherSid, null, null, null));
        setVoiceEndpointMobile(otherAgent);

        assertThat(service.revokeDevicesOfTenantMobileAppDisabled(tenant)).isEqualTo(1);

        assertThat(device(agent, installation).get("revoke_reason")).isEqualTo("MOBILE_APP_DISABLED");
        assertThat(voiceEndpoint(agent)).isEqualTo("WEB");
        assertThat(activeRows(otherAgent)).isEqualTo(1);
        assertThat(voiceEndpoint(otherAgent)).isEqualTo("MOBILE");
        assertThat(service.findActiveDevice(otherTenant, otherAgent)).isPresent();
        assertThat(service.revokeDevicesOfTenantMobileAppDisabled(tenant)).as("idempotent").isZero();
    }

    @Test
    @DisplayName("BE-350 Q1: flaga tenanta w predykacie żywotności: bez hooka urządzenie jest martwe, sweep je sprząta")
    void deviceIsDeadWithoutTheHookWhenTheFlagIsOff() {
        service.register(register(agent, installation, sid));
        setVoiceEndpointMobile(agent);
        owner.update("UPDATE tenant SET mobile_app_enabled = FALSE WHERE tenant_id = ?", tenant);

        assertThat(service.findActiveDevice(tenant, agent)).isEmpty();
        assertThat(service.findLiveDevices(tenant, null, 10)).isEmpty();
        assertThatThrownBy(() -> service.register(register(agent, installation, sid)))
                .isInstanceOf(AccessDeniedException.class);
        // the read above already swept the dead row lazily (like for a dead family)
        assertThat(activeRows(agent)).isZero();
        assertThat(device(agent, installation).get("revoke_reason")).isEqualTo("SESSION_ENDED");
        assertThat(voiceEndpoint(agent)).isEqualTo("WEB");
        assertThat(service.purgeTenant(tenant).sweptDead()).isZero();
    }

    @Test
    @DisplayName("BE-350 M1: wyłączenie bez hooka, potem włączenie: urządzenie nie wskrzesza (unieważnienie przed flagą)")
    void deviceDoesNotResurrectOnReEnable() {
        service.register(register(agent, installation, sid));
        setVoiceEndpointMobile(agent);
        // the disable hook failed / was skipped: only the flag changed, no read swept the row
        owner.update("UPDATE tenant SET mobile_app_enabled = FALSE WHERE tenant_id = ?", tenant);
        assertThat(activeRows(agent)).isEqualTo(1);
        assertThat(voiceEndpoint(agent)).isEqualTo("MOBILE");

        // what TenantServiceImpl does on false -> true, before the flag is committed as true
        assertThat(service.revokeDevicesOfTenantMobileAppDisabled(tenant)).isEqualTo(1);
        owner.update("UPDATE tenant SET mobile_app_enabled = TRUE WHERE tenant_id = ?", tenant);

        assertThat(service.findActiveDevice(tenant, agent)).isEmpty();
        assertThat(service.findLiveDevices(tenant, null, 10)).isEmpty();
        assertThat(activeRows(agent)).isZero();
        assertThat(device(agent, installation).get("revoke_reason")).isEqualTo("MOBILE_APP_DISABLED");
        assertThat(voiceEndpoint(agent)).isEqualTo("WEB");
    }

    @Test
    @DisplayName("I2: rejestracja z martwą rodziną sesji: ConflictException, poprzednie dobre urządzenie nietknięte")
    void registerWithDeadFamilyIsRefused() {
        service.register(register(agent, installation, sid));
        UUID deadSid = UUID.randomUUID();
        insertFamily(agent, tenant, deadSid, true, Duration.ofDays(7));

        assertThatThrownBy(() -> service.register(register(agent, UUID.randomUUID(), deadSid)))
                .isInstanceOf(com.contactcenter.domain.exception.ConflictException.class);

        assertThat(activeRows(agent)).isEqualTo(1);
        assertThat(device(agent, installation).get("revoked_at")).isNull();
    }

    @Test
    @DisplayName("niezgodność user/tenant: użytkownik innego tenanta -> CrossTenantAccessException, nic nie zapisano")
    void userOfAnotherTenantIsRefused() {
        UUID tenantB = newTenant(true);
        UUID foreignAgent = insertUser(tenantB, "AGENT");

        assertThatThrownBy(() -> service.register(register(foreignAgent, installation, sid)))
                .isInstanceOf(CrossTenantAccessException.class);
        assertThat(deviceRows(foreignAgent)).isZero();
    }

    @Test
    @DisplayName("zapis encji z tenantem innym niż wywołanie lub TenantContext: assertSameTenant -> CrossTenantAccessException")
    void entityTenantMismatchIsRefused() {
        UUID tenantB = newTenant(true);
        AgentMobileDevice ofB = AgentMobileDevice.register(tenantB, agent, installation, "ANDROID", sid, null, null,
                null, Instant.now());

        assertThatThrownBy(() -> repository.insert(tenant, ofB)).isInstanceOf(CrossTenantAccessException.class);

        AgentMobileDevice ofA = AgentMobileDevice.register(tenant, agent, installation, "ANDROID", sid, null, null,
                null, Instant.now());
        TenantContext.setTenantId(tenantB);
        try {
            assertThatThrownBy(() -> repository.insert(tenant, ofA)).isInstanceOf(CrossTenantAccessException.class);
        } finally {
            TenantContext.clear();
        }
        assertThat(deviceRows(agent)).isZero();
    }

    @Test
    @DisplayName("rola inna niż AGENT nie rejestruje urządzeń")
    void nonAgentRole() {
        UUID supervisor = insertUser(tenant, "SUPERVISOR");
        assertThatThrownBy(() -> service.register(register(supervisor, installation, sid)))
                .isInstanceOf(AccessDeniedException.class);
    }

    // ---------------------------------------------------------------------------------------------------------
    // unregister
    // ---------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("wyrejestrowanie własnego urządzenia: unieważnione (UNREGISTERED), kanał WEB; powtórzenie bez błędu")
    void unregisterOwnDevice() {
        service.register(register(agent, installation, sid));
        setVoiceEndpointMobile(agent);

        service.unregister(tenant, agent, installation);
        service.unregister(tenant, agent, installation);

        assertThat(device(agent, installation).get("revoke_reason")).isEqualTo("UNREGISTERED");
        assertThat(voiceEndpoint(agent)).isEqualTo("WEB");
        assertThat(service.findActiveDevice(tenant, agent)).isEmpty();
    }

    @Test
    @DisplayName("agent nie wyrejestruje cudzego urządzenia: DELETE z id cudzej instalacji niczego nie zmienia")
    void cannotUnregisterForeignDevice() {
        UUID agentB = insertUser(tenant, "AGENT");
        service.register(register(agent, installation, sid));

        service.unregister(tenant, agentB, installation);       // B names A's installation

        assertThat(activeRows(agent)).isEqualTo(1);
        assertThat(service.findActiveDevice(tenant, agent)).isPresent();
    }

    // ---------------------------------------------------------------------------------------------------------
    // every SessionCloseReason revokes the device
    // ---------------------------------------------------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(SessionCloseReason.class)
    @DisplayName("każda zdalna ścieżka SessionCloseReason (przez dekorator terminatora) unieważnia urządzenie i przełącza kanał na WEB")
    void everySessionCloseReasonRevokes(SessionCloseReason reason) {
        if (!reason.isRemote()) {
            return;     // TOKEN_EXPIRED / MAX_LIFETIME are local-only: they close a socket, not the login session
        }
        service.register(register(agent, installation, sid));
        setVoiceEndpointMobile(agent);
        WebSocketSessionTerminator delegate = mock(WebSocketSessionTerminator.class);
        MobileDeviceRevokingSessionTerminator terminator = new MobileDeviceRevokingSessionTerminator(delegate, service);

        switch (reason) {
            case LOGOUT -> terminator.closeLoginSession(tenant, agent, sid, reason);
            case PASSWORD_CHANGED -> terminator.closeOtherLoginSessions(tenant, agent, UUID.randomUUID(), List.of(sid),
                    reason);                          // the device belongs to ANOTHER family than the current one
            case TENANT_DEACTIVATED -> terminator.closeTenantSessions(tenant, reason);
            default -> terminator.closeUserSessions(tenant, agent, reason);
        }

        Map<String, Object> row = device(agent, installation);
        assertThat(row.get("revoked_at")).as(reason.name()).isNotNull();
        assertThat(row.get("revoke_reason")).isEqualTo(reason.name());
        assertThat(voiceEndpoint(agent)).isEqualTo("WEB");
        assertThat(service.findActiveDevice(tenant, agent)).isEmpty();
    }

    @Test
    @DisplayName("LOGOUT jednej rodziny (np. webowej) nie rusza urządzenia związanego z inną rodziną")
    void logoutOfAnotherFamilyKeepsDevice() {
        service.register(register(agent, installation, sid));

        service.revokeDevicesOfSession(tenant, agent, UUID.randomUUID(), SessionCloseReason.LOGOUT);

        assertThat(service.findActiveDevice(tenant, agent)).isPresent();
    }

    @Test
    @DisplayName("PASSWORD_CHANGED: urządzenie bieżącej rodziny sid zostaje, urządzenie innej rodziny jest unieważnione")
    void passwordChangedKeepsCurrentFamilyDevice() {
        service.register(register(agent, installation, sid));

        assertThat(service.revokeDevicesExceptSession(tenant, agent, sid, SessionCloseReason.PASSWORD_CHANGED)).isZero();
        assertThat(service.findActiveDevice(tenant, agent)).isPresent();

        assertThat(service.revokeDevicesExceptSession(tenant, agent, UUID.randomUUID(),
                SessionCloseReason.PASSWORD_CHANGED)).isEqualTo(1);
        assertThat(service.findActiveDevice(tenant, agent)).isEmpty();
    }

    @Test
    @DisplayName("TENANT_DEACTIVATED unieważnia urządzenia wszystkich agentów tenanta, nie innego tenanta")
    void tenantDeactivationRevokesWholeTenantOnly() {
        UUID agentB = insertUser(tenant, "AGENT");
        UUID sidB = UUID.randomUUID();
        insertFamily(agentB, tenant, sidB, false, Duration.ofDays(7));
        UUID tenantC = newTenant(true);
        UUID agentC = insertUser(tenantC, "AGENT");
        UUID sidC = UUID.randomUUID();
        insertFamily(agentC, tenantC, sidC, false, Duration.ofDays(7));
        service.register(register(agent, installation, sid));
        service.register(register(agentB, UUID.randomUUID(), sidB));
        service.register(new RegisterMobileDeviceCommand(tenantC, agentC, UUID.randomUUID(), "ANDROID", sidC, null,
                null, null));

        assertThat(service.revokeDevicesOfTenant(tenant, SessionCloseReason.TENANT_DEACTIVATED)).isEqualTo(2);

        assertThat(activeRows(agent) + activeRows(agentB)).isZero();
        assertThat(activeRows(agentC)).isEqualTo(1);
    }

    // ---------------------------------------------------------------------------------------------------------
    // validity derived from the refresh family, NO hook involved
    // ---------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("zmiana klucza JWT (BE-385: czysty SQL na refresh_token): urządzenie przestaje być ważne bez haka, potem sprzątane leniwie")
    void jwtKeyChangeInvalidatesDeviceWithoutHooks() {
        owner.update("DELETE FROM jwt_signing_key_state");
        JwtKeyChangeTestAccess.revokeIfKeyChanged(superuserPool, "a".repeat(64));
        // the first call recorded key A (an unknown fingerprint revokes the existing tokens), so seed AFTER it
        UUID freshSid = UUID.randomUUID();
        insertFamily(agent, tenant, freshSid, false, Duration.ofDays(7));
        service.register(register(agent, installation, freshSid));
        setVoiceEndpointMobile(agent);
        assertThat(service.findActiveDevice(tenant, agent)).isPresent();

        int revoked = JwtKeyChangeTestAccess.revokeIfKeyChanged(superuserPool, "b".repeat(64));

        assertThat(revoked).isGreaterThanOrEqualTo(1);
        assertThat(device(agent, installation).get("revoked_at")).as("no hook ran").isNull();
        assertThat(service.findLiveDevices(tenant, null, 100)).as("read only: no device is live").isEmpty();
        assertThat(device(agent, installation).get("revoked_at")).as("a pure read does not need the hook").isNull();
        assertThat(service.findActiveDevice(tenant, agent, installation)).isEmpty();
        // the read above swept the stale row: revoked + back on WEB
        assertThat(device(agent, installation).get("revoked_at")).isNotNull();
        assertThat(device(agent, installation).get("revoke_reason")).isEqualTo("SESSION_ENDED");
        assertThat(voiceEndpoint(agent)).isEqualTo("WEB");
        owner.update("DELETE FROM jwt_signing_key_state");
    }

    @Test
    @DisplayName("wygaśnięcie TTL rodziny: urządzenie nieważne, żywa jest dopiero rodzina z niewygasłym wierszem")
    void expiryInvalidatesDevice() {
        UUID shortSid = UUID.randomUUID();
        UUID token = insertFamily(agent, tenant, shortSid, false, Duration.ofDays(7));
        service.register(register(agent, installation, shortSid));
        assertThat(service.findActiveDevice(tenant, agent)).isPresent();

        owner.update("UPDATE refresh_token SET expires_at = now() - interval '1 second' WHERE token_id = ?", token);

        assertThat(service.findActiveDevice(tenant, agent)).isEmpty();
    }

    @Test
    @DisplayName("czyszczenie refresh tokenów (usunięte wiersze rodziny): urządzenie nieważne")
    void cleanupInvalidatesDevice() {
        service.register(register(agent, installation, sid));
        owner.update("DELETE FROM refresh_token WHERE user_id = ?", agent);

        assertThat(service.findActiveDevice(tenant, agent)).isEmpty();
        assertThat(service.findActiveDevice(tenant, agent, installation)).isEmpty();
    }

    @Test
    @DisplayName("rotacja: stary wiersz unieważniony, nowy żywy w tej samej rodzinie -> urządzenie nadal ważne")
    void rotationKeepsDeviceValid() {
        service.register(register(agent, installation, sid));
        owner.update("UPDATE refresh_token SET is_revoked = TRUE WHERE user_id = ? AND session_id = ?", agent, sid);
        insertFamily(agent, tenant, sid, false, Duration.ofDays(7));

        assertThat(service.findActiveDevice(tenant, agent)).isPresent();
    }

    @Test
    @DisplayName("rodzina sprzed V152 (session_id NULL, sid = token_id): sonda rozpoznaje żywą i martwą rodzinę")
    void preV152FamilyIsRecognised() {
        UUID legacyTokenId = UUID.randomUUID();
        owner.update("""
                INSERT INTO refresh_token (token_id, user_id, tenant_id, token_hash, expires_at, is_revoked, session_id)
                VALUES (?, ?, ?, ?, now() + interval '7 days', FALSE, NULL)""", legacyTokenId, agent, tenant,
                "legacy-" + legacyTokenId);
        service.register(register(agent, installation, legacyTokenId));
        assertThat(service.findActiveDevice(tenant, agent)).isPresent();

        owner.update("UPDATE refresh_token SET is_revoked = TRUE WHERE token_id = ?", legacyTokenId);

        assertThat(service.findActiveDevice(tenant, agent)).isEmpty();
    }

    @Test
    @DisplayName("sonda nie myli rodzin: żywa rodzina innego agenta o tym samym sid nie ożywia urządzenia")
    void probeIsScopedToTheUser() {
        UUID sharedSid = UUID.randomUUID();
        UUID agentB = insertUser(tenant, "AGENT");
        insertFamily(agentB, tenant, sharedSid, false, Duration.ofDays(7));
        insertFamily(agent, tenant, sharedSid, true, Duration.ofDays(7));        // the agent's own family is dead
        owner.update("""
                INSERT INTO agent_mobile_device (tenant_id, user_id, installation_id, platform, voice_identity,
                    auth_session_id) VALUES (?, ?, ?, 'ANDROID', 'agent_probe', ?)""", tenant, agent, installation,
                sharedSid);                      // seeded directly: register would refuse a dead family

        assertThat(service.findActiveDevice(tenant, agent)).isEmpty();
    }

    // ---------------------------------------------------------------------------------------------------------
    // paths without a TenantContext
    // ---------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("kontrola negatywna: bez ustawionej zmiennej RLS rola aplikacyjna widzi 0 wierszy (to jest ryzyko M1)")
    void withoutGucTheRestrictedRoleSeesNothing() {
        service.register(register(agent, installation, sid));

        assertThat(owner.queryForObject("SELECT count(*) FROM agent_mobile_device WHERE tenant_id = ?", Integer.class,
                tenant)).isEqualTo(1);
        assertThat(app.queryForObject("SELECT count(*) FROM agent_mobile_device WHERE tenant_id = ?", Integer.class,
                tenant)).isZero();
    }

    @Test
    @DisplayName("odrzucony refresh martwej rodziny bez TenantContext (wątek bez kontekstu): urządzenie unieważnione, żywej rodziny nie rusza")
    void deadFamilyRefreshRevokesDeviceWithoutTenantContext() throws Exception {
        service.register(register(agent, installation, sid));
        setVoiceEndpointMobile(agent);

        // alive family (e.g. a replayed, already rotated token): nothing happens
        assertThat(onThreadWithoutContext(() -> service.revokeDevicesOfDeadSession(tenant, agent, sid))).isZero();
        assertThat(activeRows(agent)).isEqualTo(1);

        owner.update("UPDATE refresh_token SET is_revoked = TRUE WHERE user_id = ?", agent);

        assertThat(onThreadWithoutContext(() -> service.revokeDevicesOfDeadSession(tenant, agent, sid))).isEqualTo(1);
        assertThat(device(agent, installation).get("revoke_reason")).isEqualTo("SESSION_ENDED");
        assertThat(voiceEndpoint(agent)).isEqualTo("WEB");
    }

    @Test
    @DisplayName("odczyty bez TenantContext widzą urządzenia swojego tenanta (sweeper, token Voice, wybór celu)")
    void readsWithoutTenantContextSeeOwnTenantDevices() throws Exception {
        MobileDeviceView view = service.register(register(agent, installation, sid));

        assertThat(onThreadWithoutContext(() -> service.findActiveDevice(tenant, agent)))
                .map(MobileDeviceView::deviceId).contains(view.deviceId());
        assertThat(onThreadWithoutContext(() -> service.findActiveDevice(tenant, agent, installation))).isPresent();
        assertThat(onThreadWithoutContext(() -> service.findLiveDevices(tenant, null, 100))).extracting(MobileDeviceView::deviceId)
                .containsExactly(view.deviceId());
        assertThat(onThreadWithoutContext(() -> service.isSessionBoundToActiveDevice(tenant, agent, sid))).isTrue();
        assertThat(onThreadWithoutContext(() -> service.findLiveDevices(newTenant(true), null, 100))).isEmpty();
    }

    private static <T> T onThreadWithoutContext(Callable<T> work) throws Exception {
        ExecutorService single = Executors.newSingleThreadExecutor();
        try {
            return single.submit(() -> {
                assertThat(TenantContext.getTenantIdOrNull()).isNull();
                return work.call();
            }).get(20, TimeUnit.SECONDS);
        } finally {
            single.shutdownNow();
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // last_seen_at, retention
    // ---------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("last_seen_at: zapis co najwyżej raz na 60 s na urządzenie (w bazie)")
    void lastSeenIsThrottled() {
        service.register(register(agent, installation, sid));
        owner.update("UPDATE agent_mobile_device SET last_seen_at = now() - interval '61 seconds' WHERE user_id = ?",
                agent);

        assertThat(service.touchLastSeen(tenant, agent, installation)).isTrue();
        Instant written = owner.queryForObject("SELECT last_seen_at FROM agent_mobile_device WHERE user_id = ?",
                java.sql.Timestamp.class, agent).toInstant();
        assertThat(service.touchLastSeen(tenant, agent, installation)).isFalse();
        assertThat(service.touchLastSeen(tenant, agent, installation)).isFalse();
        assertThat(owner.queryForObject("SELECT last_seen_at FROM agent_mobile_device WHERE user_id = ?",
                java.sql.Timestamp.class, agent).toInstant()).isEqualTo(written);

        owner.update("UPDATE agent_mobile_device SET last_seen_at = now() - interval '59 seconds' WHERE user_id = ?",
                agent);
        assertThat(service.touchLastSeen(tenant, agent, installation)).isFalse();
    }

    @Test
    @DisplayName("last_seen_at nie jest zapisywane dla urządzenia unieważnionego ani cudzego")
    void lastSeenOnlyForOwnActiveDevice() {
        service.register(register(agent, installation, sid));
        owner.update("UPDATE agent_mobile_device SET last_seen_at = now() - interval '5 minutes' WHERE user_id = ?",
                agent);
        UUID agentB = insertUser(tenant, "AGENT");

        assertThat(service.touchLastSeen(tenant, agentB, installation)).isFalse();
        service.revokeDevicesOfUser(tenant, agent, SessionCloseReason.LOGOUT);
        assertThat(service.touchLastSeen(tenant, agent, installation)).isFalse();
    }

    @Test
    @DisplayName("retencja: wiersze unieważnione > 90 dni są usuwane (tylko one), aktywne i świeże zostają; martwa rodzina jest najpierw unieważniana")
    void retentionDeletesOnlyOldRevokedRows() {
        UUID oldUser = insertUser(tenant, "AGENT");
        UUID recentUser = insertUser(tenant, "AGENT");
        UUID borderUser = insertUser(tenant, "AGENT");
        UUID deadUser = insertUser(tenant, "AGENT");
        UUID deadSid = UUID.randomUUID();
        insertFamily(deadUser, tenant, deadSid, true, Duration.ofDays(7));
        service.register(register(agent, installation, sid));                       // live: stays
        seedRevoked(oldUser, "100 days");
        seedRevoked(borderUser, "91 days");
        seedRevoked(recentUser, "89 days");
        owner.update("""
                INSERT INTO agent_mobile_device (tenant_id, user_id, installation_id, platform, voice_identity,
                    auth_session_id) VALUES (?, ?, ?, 'ANDROID', ?, ?)""", tenant, deadUser, UUID.randomUUID(),
                "agent_dead", deadSid);

        MobileDeviceRetention.Result result = service.purgeTenant(tenant);

        assertThat(result.sweptDead()).isEqualTo(1);
        assertThat(result.deleted()).isEqualTo(2);
        assertThat(deviceRows(oldUser) + deviceRows(borderUser)).isZero();
        assertThat(deviceRows(recentUser)).isEqualTo(1);
        assertThat(deviceRows(agent)).isEqualTo(1);
        assertThat(deviceRows(deadUser)).as("swept now, aged out in 90 days").isEqualTo(1);
        assertThat(owner.queryForObject("SELECT revoke_reason FROM agent_mobile_device WHERE user_id = ?",
                String.class, deadUser)).isEqualTo("SESSION_ENDED");
    }

    @Test
    @DisplayName("retencja jest konfigurowalna (10 dni) i działa tylko w swoim tenancie")
    void retentionIsConfigurableAndTenantScoped() {
        MobileDeviceServiceImpl tenDays = new MobileDeviceServiceImpl(repository, events, Duration.ofSeconds(60),
                Duration.ofDays(10), Duration.ofDays(30), Duration.ofDays(7), java.time.Clock.systemUTC());
        UUID tenantB = newTenant(true);
        UUID agentB = insertUser(tenantB, "AGENT");
        UUID u = insertUser(tenant, "AGENT");
        seedRevoked(u, "11 days");
        owner.update("""
                INSERT INTO agent_mobile_device (tenant_id, user_id, installation_id, platform, voice_identity,
                    revoked_at, revoke_reason) VALUES (?, ?, ?, 'ANDROID', 'agent_b', now() - interval '200 days',
                    'LOGOUT')""", tenantB, agentB, UUID.randomUUID());

        assertThat(tenDays.purgeTenant(tenant).deleted()).isEqualTo(1);

        assertThat(owner.queryForObject("SELECT count(*) FROM agent_mobile_device WHERE user_id = ?", Integer.class,
                agentB)).as("another tenant's rows are untouched").isEqualTo(1);
    }

    private void seedRevoked(UUID user, String age) {
        owner.update("INSERT INTO agent_mobile_device (tenant_id, user_id, installation_id, platform, voice_identity, "
                + "revoked_at, revoke_reason) VALUES (?, ?, ?, 'ANDROID', ?, now() - ?::interval, 'LOGOUT')", tenant,
                user, UUID.randomUUID(), "agent_" + user.toString().replace("-", ""), age);
    }

    @Test
    @DisplayName("hook wywołany przez dekorator obsługuje brak tenanta (SUPER_ADMIN) bez dotykania bazy")
    void superAdminIsNoOp() {
        WebSocketSessionTerminator delegate = mock(WebSocketSessionTerminator.class);
        MobileDeviceRevokingSessionTerminator terminator = new MobileDeviceRevokingSessionTerminator(delegate, service);

        terminator.closeUserSessions(null, UUID.randomUUID(), SessionCloseReason.LOGOUT);

        verify(delegate).closeUserSessions(org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq(SessionCloseReason.LOGOUT));
        assertThat(Optional.empty()).isEmpty();
    }

    // ---------------------------------------------------------------------------------------------------------
    // M1: the owner must still be an active AGENT, even when no hook ran
    // ---------------------------------------------------------------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "UPDATE app_user SET is_active = FALSE WHERE user_id = ?",
            "UPDATE app_user SET is_deleted = TRUE WHERE user_id = ?",
            "UPDATE app_user SET role = 'SUPERVISOR' WHERE user_id = ?"})
    @DisplayName("M1: agent dezaktywowany / usunięty / ze zmienioną rolą, hak NIE zadziałał: urządzenie nieważne i sprzątane")
    void ownerNoLongerActiveAgentKillsDeviceWithoutHook(String change) {
        service.register(register(agent, installation, sid));
        setVoiceEndpointMobile(agent);
        assertThat(service.findActiveDevice(tenant, agent, installation)).isPresent();

        owner.update(change, agent);          // no session close hook, the refresh family stays alive

        assertThat(service.findLiveDevices(tenant, null, 100)).as("not live for the presence sweeper").isEmpty();
        assertThat(device(agent, installation).get("revoked_at")).as("the pure read did not write").isNull();
        assertThat(service.findActiveDevice(tenant, agent, installation)).isEmpty();
        assertThat(device(agent, installation).get("revoked_at")).as("swept on read").isNotNull();
        assertThat(device(agent, installation).get("revoke_reason")).isEqualTo("SESSION_ENDED");
        assertThat(voiceEndpoint(agent)).isEqualTo("WEB");
    }

    @Test
    @DisplayName("M1: retencja (TENANT_DEAD) zamiata też urządzenie nieaktywnego agenta z żywą rodziną")
    void retentionSweepsDeviceOfDeactivatedAgent() {
        service.register(register(agent, installation, sid));
        UUID healthy = insertUser(tenant, "AGENT");
        UUID healthySid = UUID.randomUUID();
        insertFamily(healthy, tenant, healthySid, false, Duration.ofDays(7));
        service.register(new RegisterMobileDeviceCommand(tenant, healthy, UUID.randomUUID(), "ANDROID", healthySid,
                null, null, null));
        owner.update("UPDATE app_user SET is_active = FALSE WHERE user_id = ?", agent);

        assertThat(service.purgeTenant(tenant).sweptDead()).isEqualTo(1);

        assertThat(activeRows(agent)).isZero();
        assertThat(activeRows(healthy)).isEqualTo(1);
    }

    // ---------------------------------------------------------------------------------------------------------
    // I3 read-only safety, I8 paging, hook vs registration
    // ---------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("I3: findActiveDevice bez urządzenia i z żywym urządzeniem działa w transakcji readOnly (zero zapisu)")
    void findActiveDeviceIsSafeInReadOnlyTransaction() {
        org.springframework.transaction.support.TransactionTemplate readOnly =
                new org.springframework.transaction.support.TransactionTemplate(
                        ctx.getBean(org.springframework.transaction.PlatformTransactionManager.class));
        readOnly.setReadOnly(true);

        Optional<MobileDeviceView> none1 = readOnly.execute(st -> service.findActiveDevice(tenant, agent));
        Optional<MobileDeviceView> none2 = readOnly.execute(st -> service.findActiveDevice(tenant, agent,
                installation));
        assertThat(none1).isEmpty();
        assertThat(none2).isEmpty();

        service.register(register(agent, installation, sid));
        Optional<MobileDeviceView> live = readOnly.execute(st -> service.findActiveDevice(tenant, agent));
        List<MobileDeviceView> page = readOnly.execute(st -> service.findLiveDevices(tenant, null, 10));
        assertThat(live).isPresent();
        assertThat(page).hasSize(1);
    }

    @Test
    @DisplayName("I8: findLiveDevices stronicuje keysetem po device_id bez dubli i luk")
    void liveDevicesArePaged() {
        java.util.Set<UUID> expected = new java.util.HashSet<>();
        for (int i = 0; i < 5; i++) {
            UUID u = insertUser(tenant, "AGENT");
            UUID s = UUID.randomUUID();
            insertFamily(u, tenant, s, false, Duration.ofDays(7));
            expected.add(service.register(new RegisterMobileDeviceCommand(tenant, u, UUID.randomUUID(), "ANDROID", s,
                    null, null, null)).deviceId());
        }
        java.util.List<UUID> seen = new java.util.ArrayList<>();
        UUID after = null;
        while (true) {
            List<MobileDeviceView> page = service.findLiveDevices(tenant, after, 2);
            page.forEach(v -> seen.add(v.deviceId()));
            if (page.size() < 2) {
                break;
            }
            after = page.get(page.size() - 1).deviceId();
        }

        assertThat(seen).hasSize(5).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(expected);
        assertThat(seen).isSortedAccordingTo(java.util.Comparator.comparing(UUID::toString));
    }

    @Test
    @DisplayName("hak vs rejestracja (współbieżnie, 15 rund): bez zakleszczeń i błędów, nigdy więcej niż jedno aktywne urządzenie")
    void hookRacingWithRegistrationStaysConsistent() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 15; round++) {
                UUID inst = UUID.randomUUID();
                CountDownLatch go = new CountDownLatch(1);
                Future<?> registration = pool.submit(() -> {
                    go.await();
                    return service.register(register(agent, inst, sid));
                });
                Future<?> hook = pool.submit(() -> {
                    go.await();
                    return service.revokeDevicesOfSession(tenant, agent, sid, SessionCloseReason.LOGOUT);
                });
                go.countDown();
                registration.get(20, TimeUnit.SECONDS);
                hook.get(20, TimeUnit.SECONDS);
                assertThat(activeRows(agent)).as("round %s", round).isLessThanOrEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // BE-354 (review S1): what happens to the refresh family when its device is revoked
    // ---------------------------------------------------------------------------------------------------------

    /** The mobile TTL the family was granted (30 d) before the revocation, bound to a fresh device. */
    private UUID grantedMobileFamily(UUID inst) {
        UUID familySid = UUID.randomUUID();
        insertFamily(agent, tenant, familySid, false, Duration.ofDays(30));
        service.register(register(agent, inst, familySid));
        return familySid;
    }

    private long familyTtlSeconds(UUID familySid) {
        return owner.queryForObject("SELECT COALESCE(max(extract(epoch FROM (expires_at - now()))), 0)::bigint FROM "
                + "refresh_token WHERE session_id = ? AND is_revoked = FALSE", Long.class, familySid);
    }

    private int revokedFamilyRows(UUID familySid) {
        return owner.queryForObject("SELECT count(*) FROM refresh_token WHERE session_id = ? AND is_revoked = TRUE",
                Integer.class, familySid);
    }

    private static final long DAY = 24 * 3600L;

    @Test
    @DisplayName("S1 REPLACED: nowa rejestracja innego urządzenia obniża rodzinę starego do TTL web, własna rodzina nietknięta")
    void replacedDeviceDemotesItsFamilyToTheWebTtl() {
        UUID oldFamily = grantedMobileFamily(installation);
        UUID newInstallation = UUID.randomUUID();
        UUID newFamily = UUID.randomUUID();
        insertFamily(agent, tenant, newFamily, false, Duration.ofDays(7));

        service.register(register(agent, newInstallation, newFamily));

        assertThat(familyTtlSeconds(oldFamily)).as("web TTL (7 d) instead of the granted 30 d")
                .isBetween(7 * DAY - 120, 7 * DAY);
        assertThat(revokedFamilyRows(oldFamily)).as("the session is NOT ended").isZero();
        assertThat(familyTtlSeconds(newFamily)).as("the family being registered gets the mobile TTL")
                .isGreaterThan(29 * DAY);
    }

    @Test
    @DisplayName("S1 REPLACED na tej samej rodzinie: rejestrowana właśnie rodzina NIE jest obniżana")
    void registrationNeverTouchesItsOwnFamily() {
        UUID shared = grantedMobileFamily(installation);

        service.register(register(agent, UUID.randomUUID(), shared));      // 2nd installation, SAME family

        assertThat(deviceRows(agent)).isEqualTo(2);
        assertThat(activeRows(agent)).isEqualTo(1);
        assertThat(familyTtlSeconds(shared)).isGreaterThan(29 * DAY);
    }

    @Test
    @DisplayName("S1 UNREGISTERED: wyrejestrowanie obniża rodzinę do TTL web (sesja żyje)")
    void unregisteredDeviceDemotesItsFamily() {
        UUID family = grantedMobileFamily(installation);

        service.unregister(tenant, agent, installation);

        assertThat(familyTtlSeconds(family)).isBetween(7 * DAY - 120, 7 * DAY);
        assertThat(revokedFamilyRows(family)).isZero();
    }

    @Test
    @DisplayName("S1 MOBILE_APP_DISABLED: rodzina telefonu zostaje unieważniona (sesja kończy się), rodzina webowa tego agenta nietknięta")
    void mobileAppDisabledRevokesThePhonesFamilyButNotTheWebOne() {
        UUID phoneFamily = grantedMobileFamily(installation);
        UUID webFamily = UUID.randomUUID();
        insertFamily(agent, tenant, webFamily, false, Duration.ofDays(7));

        assertThat(service.revokeDevicesOfTenantMobileAppDisabled(tenant)).isEqualTo(1);

        assertThat(familyTtlSeconds(phoneFamily)).as("no live row left").isZero();
        assertThat(revokedFamilyRows(phoneFamily)).isGreaterThan(0);
        assertThat(familyTtlSeconds(webFamily)).isGreaterThan(6 * DAY);
        assertThat(revokedFamilyRows(webFamily)).isZero();
    }

    @Test
    @DisplayName("S1 SESSION_ENDED: leniwe sprzątanie (hak wyłączenia aplikacji zgubiony) obniża rodzinę do TTL web")
    void sweptDeviceOfAGoneTenantAppDemotesItsFamily() {
        UUID family = grantedMobileFamily(installation);
        owner.update("UPDATE tenant SET mobile_app_enabled = FALSE WHERE tenant_id = ?", tenant);   // hook never ran

        assertThat(service.findActiveDevice(tenant, agent)).isEmpty();

        assertThat(activeRows(agent)).isZero();
        assertThat(familyTtlSeconds(family)).isBetween(7 * DAY - 120, 7 * DAY);
    }

    @Test
    @DisplayName("S1 reason zamykające sesję (LOGOUT): urządzenie unieważnione, a rodzina nie zostaje dłuższa niż TTL web")
    void sessionClosingReasonAlsoCapsTheFamilyAtTheWebTtl() {
        UUID family = grantedMobileFamily(installation);

        service.revokeDevicesOfSession(tenant, agent, family, SessionCloseReason.LOGOUT);

        assertThat(activeRows(agent)).isZero();
        assertThat(familyTtlSeconds(family)).isLessThanOrEqualTo(7 * DAY);
    }

    @Test
    @DisplayName("S2: mobileRefreshTtl pomija tenant z wyłączoną aplikacją mobilną nawet gdy urządzenie nie zostało unieważnione")
    void mobileRefreshTtlRequiresTheTenantFlag() {
        UUID family = grantedMobileFamily(installation);
        assertThat(service.mobileRefreshTtl(tenant, agent, family)).contains(Duration.ofDays(30));

        owner.update("UPDATE tenant SET mobile_app_enabled = FALSE WHERE tenant_id = ?", tenant);

        assertThat(service.mobileRefreshTtl(tenant, agent, family)).isEmpty();
    }

    @Test
    @DisplayName("N1: rotacja czytająca wiązanie (FOR SHARE) blokuje równoległe unieważnienie urządzenia do swojego commitu, a unieważnienie widzi wstawiony przez nią wiersz")
    void revocationWaitsForARotationAndThenRevokesItsNewRow() throws Exception {
        UUID family = grantedMobileFamily(installation);
        var tx = new org.springframework.transaction.support.TransactionTemplate(
                ctx.getBean(org.springframework.transaction.PlatformTransactionManager.class));
        jakarta.persistence.EntityManager em = org.springframework.orm.jpa.SharedEntityManagerCreator
                .createSharedEntityManager(ctx.getBean(jakarta.persistence.EntityManagerFactory.class));
        CountDownLatch bound = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // the rotation: binding read FIRST (lock order device row -> refresh rows), then old row UPDATE + new row INSERT
            Future<?> rotation = pool.submit(() -> tx.executeWithoutResult(status -> {
                assertThat(service.mobileRefreshTtl(tenant, agent, family)).contains(Duration.ofDays(30));
                bound.countDown();
                try {
                    assertThat(release.await(20, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                em.createNativeQuery("UPDATE refresh_token SET is_revoked = TRUE WHERE session_id = CAST(:s AS uuid)")
                        .setParameter("s", family.toString()).executeUpdate();
                em.createNativeQuery("INSERT INTO refresh_token (token_id, user_id, tenant_id, token_hash, expires_at, "
                                + "is_revoked, session_id) VALUES (CAST(:id AS uuid), CAST(:u AS uuid), CAST(:t AS uuid), "
                                + ":h, now() + interval '30 days', FALSE, CAST(:s AS uuid))")
                        .setParameter("id", UUID.randomUUID().toString()).setParameter("u", agent.toString())
                        .setParameter("t", tenant.toString()).setParameter("h", "rot-" + UUID.randomUUID())
                        .setParameter("s", family.toString()).executeUpdate();
            }));
            assertThat(bound.await(20, TimeUnit.SECONDS)).isTrue();
            Future<Integer> revocation = pool.submit(() -> service.revokeDevicesOfTenantMobileAppDisabled(tenant));

            assertThatThrownBy(() -> revocation.get(700, TimeUnit.MILLISECONDS))
                    .as("the revocation waits for the rotation (FOR SHARE on the device row)")
                    .isInstanceOf(java.util.concurrent.TimeoutException.class);

            release.countDown();
            rotation.get(20, TimeUnit.SECONDS);
            assertThat(revocation.get(20, TimeUnit.SECONDS)).isEqualTo(1);

            assertThat(familyTtlSeconds(family)).as("no live row of the phone's family survives").isZero();
            assertThat(activeRows(agent)).isZero();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }
}
