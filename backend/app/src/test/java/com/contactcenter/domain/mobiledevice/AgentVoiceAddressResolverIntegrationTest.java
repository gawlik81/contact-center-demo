package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.websocket.WebSocketEventBroadcaster;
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
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;

/**
 * BE-355 on a REAL PostgreSQL under a role WITHOUT BYPASSRLS: {@link AgentVoiceAddressResolver} builds a MOBILE address
 * only for a device that is live in the database (O1: a revoked device may still hold a valid Twilio Voice token).
 */
@DisplayName("AgentVoiceAddressResolver (BE-355, prawdziwa baza + RLS)")
class AgentVoiceAddressResolverIntegrationTest {

    private static final String ROLE = "cc_be355_resolver";
    private static final String NAME = "Tenant BE-355 ";

    private static HikariDataSource superuserPool;
    private static HikariDataSource restrictedPool;
    private static JdbcTemplate owner;
    private static AnnotationConfigApplicationContext ctx;
    private static MobileDeviceServiceImpl devices;
    private static AgentVoiceEndpointServiceImpl service;
    private static AgentVoiceAddressResolver resolver;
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
                    c.registerBean("agentVoiceAddressResolver", AgentVoiceAddressResolver.class,
                            () -> new AgentVoiceAddressResolver(c.getBean(VoiceEndpointRepository.class),
                                    c.getBean(MobileDeviceServiceImpl.class)));
                });
        devices = ctx.getBean(MobileDeviceServiceImpl.class);
        service = ctx.getBean(AgentVoiceEndpointServiceImpl.class);
        resolver = ctx.getBean(AgentVoiceAddressResolver.class);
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
                user, tenantId, "be355-" + user + "@example.test", "x".repeat(60));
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

    private void forceColumn(UUID user, String value) {
        owner.update("UPDATE app_user SET voice_endpoint = ? WHERE user_id = ?", value, user);
    }

    private void openPhoneContact(UUID user, String status) {
        owner.update("INSERT INTO contact (contact_id, tenant_id, channel, direction, status, agent_id) "
                + "VALUES (?, ?, 'PHONE', 'INBOUND', ?, ?)", UUID.randomUUID(), tenant, status, user);
    }


    private String identityOf(UUID user, UUID inst) {
        return MobileVoiceIdentity.generate(user, inst);
    }

    @Test
    @DisplayName("WEB: adres agent-{userId}, bez urządzenia")
    void webAgent() {
        assertThat(resolver.resolve(tenant, agent).orElseThrow().identity()).isEqualTo("agent-" + agent);
    }

    @Test
    @DisplayName("MOBILE z żywym urządzeniem: identity tego urządzenia")
    void liveDevice() {
        registerDevice(agent, installation, sid);
        service.switchTo(tenant, agent, VoiceEndpoint.MOBILE);

        AgentVoiceAddress a = resolver.resolve(tenant, agent).orElseThrow();

        assertThat(a.identity()).isEqualTo(identityOf(agent, installation));
        assertThat(a.channel()).isEqualTo(VoiceEndpoint.MOBILE);
        assertThat(AgentVoiceAddressResolver.parseUserId(a.dialTarget())).contains(agent);
    }

    @Test
    @DisplayName("martwa rodzina refresh (token Voice jeszcze ważny): brak celu; kolumna naprawiona, następne wołanie = WEB")
    void deadRefreshFamily() {
        registerDevice(agent, installation, sid);
        service.switchTo(tenant, agent, VoiceEndpoint.MOBILE);
        owner.update("UPDATE refresh_token SET is_revoked = TRUE WHERE user_id = ?", agent);

        assertThat(resolver.resolve(tenant, agent)).isEmpty();

        assertThat(column(agent)).isEqualTo("WEB");
        assertThat(resolver.resolve(tenant, agent).orElseThrow().identity()).isEqualTo("agent-" + agent);
    }

    @Test
    @DisplayName("urządzenie z revoked_at, kolumna nadal MOBILE: brak celu (nigdy WEB); naprawa kolumny poza resolverem "
            + "(get kanału, jak robi adapter), potem WEB")
    void revokedDeviceColumnStillMobile() {
        registerDevice(agent, installation, sid);
        service.switchTo(tenant, agent, VoiceEndpoint.MOBILE);
        owner.update("UPDATE agent_mobile_device SET revoked_at = now(), revoke_reason = 'UNREGISTERED' "
                + "WHERE user_id = ?", agent);

        assertThat(resolver.resolve(tenant, agent)).isEmpty();           // this attempt: no target
        assertThat(column(agent)).isEqualTo("MOBILE");                   // the resolver itself repairs nothing

        service.get(tenant, agent);                                      // the adapter's best-effort repair

        assertThat(column(agent)).isEqualTo("WEB");
        assertThat(resolver.resolve(tenant, agent).orElseThrow().identity()).isEqualTo("agent-" + agent);
    }

    @Test
    @DisplayName("dwa urządzenia (pierwsze zastąpione/unieważnione): adres wyłącznie aktywnego")
    void twoDevicesOnlyActiveOne() {
        UUID oldInstallation = UUID.randomUUID();
        registerDevice(agent, oldInstallation, sid);
        UUID newSid = UUID.randomUUID();
        insertFamily(agent, tenant, newSid);
        registerDevice(agent, installation, newSid);       // replaces (revokes) the agent's other device
        service.switchTo(tenant, agent, VoiceEndpoint.MOBILE);

        AgentVoiceAddress a = resolver.resolve(tenant, agent).orElseThrow();

        assertThat(a.identity()).isEqualTo(identityOf(agent, installation))
                .isNotEqualTo(identityOf(agent, oldInstallation));
        assertThat(owner.queryForObject("SELECT count(*) FROM agent_mobile_device WHERE user_id = ? "
                + "AND revoked_at IS NULL", Integer.class, agent)).isEqualTo(1);
    }

    @Test
    @DisplayName("wyłączona flaga mobilna tenanta: brak celu dla agenta MOBILE")
    void tenantFlagOff() {
        registerDevice(agent, installation, sid);
        service.switchTo(tenant, agent, VoiceEndpoint.MOBILE);
        owner.update("UPDATE tenant SET mobile_app_enabled = FALSE WHERE tenant_id = ?", tenant);

        assertThat(resolver.resolve(tenant, agent)).isEmpty();
        assertThat(column(agent)).isEqualTo("WEB");       // the sweep of findActiveDevice repaired the column
        assertThat(resolver.resolve(tenant, agent).orElseThrow().identity()).isEqualTo("agent-" + agent);
    }
}
