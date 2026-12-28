package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.exception.MobileAccessDeniedException;
import com.contactcenter.domain.websocket.WebSocketEventBroadcaster;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.MutableClock;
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

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * BE-358 on a REAL PostgreSQL under a role WITHOUT BYPASSRLS and WITHOUT a {@code TenantContext}: the batch read the
 * presence sweeper and routing use ({@code findMobileAgentStates}), the per-tenant silence limit and the foreground
 * heartbeat. FORCE RLS on {@code agent_mobile_device} would return 0 rows if the service relied on the context
 * (review DB-125, M1).
 */
@DisplayName("Obecnosc agenta mobilnego (BE-358, prawdziwa baza + RLS, bez TenantContext)")
class MobilePresenceIntegrationTest {

    private static final String ROLE = "cc_be358_presence";
    private static final String NAME = "Tenant BE-358 ";

    private static HikariDataSource superuserPool;
    private static HikariDataSource restrictedPool;
    private static JdbcTemplate owner;
    private static AnnotationConfigApplicationContext ctx;
    private static MobileDeviceServiceImpl devices;
    private static final MutableClock CLOCK = new MutableClock(Instant.now());
    private static final WebSocketEventBroadcaster BROADCASTER = mock(WebSocketEventBroadcaster.class);

    private final AtomicInteger seq = new AtomicInteger();
    private UUID tenant;

    @BeforeAll
    static void start() {
        superuserPool = PostgresTestDatabase.superuserPool(3);
        owner = new JdbcTemplate(superuserPool);
        String password = PostgresTestDatabase.createRestrictedLoginRole(owner, ROLE);
        restrictedPool = PostgresTestDatabase.pool(ROLE, password, 8);
        ctx = JpaTestContext.create(restrictedPool, new Class<?>[]{AgentMobileDevice.class},
                new Class<?>[]{AgentMobileDeviceRepository.class}, c -> {
                    c.registerBean(JdbcTemplate.class, () -> new JdbcTemplate(restrictedPool));
                    c.registerBean(WebSocketEventBroadcaster.class, () -> BROADCASTER);
                    c.registerBean(VoiceEndpointEventPublisher.class,
                            () -> new VoiceEndpointEventPublisher(BROADCASTER));
                    c.registerBean("mobileDeviceService", MobileDeviceServiceImpl.class,
                            () -> new MobileDeviceServiceImpl(c.getBean(AgentMobileDeviceRepository.class),
                                    c.getBean(VoiceEndpointEventPublisher.class), Duration.ofSeconds(60),
                                    Duration.ofDays(90), Duration.ofDays(30), Duration.ofDays(7), CLOCK));
                });
        devices = ctx.getBean(MobileDeviceServiceImpl.class);
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        restrictedPool.close();
        superuserPool.close();
    }

    @BeforeEach
    void setUp() {
        TenantContext.clear(); // the sweeper thread has no context
        tenant = newTenant();
    }

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
        String sub = "SELECT tenant_id FROM tenant WHERE name LIKE ?";
        owner.update("DELETE FROM agent_mobile_device WHERE tenant_id IN (" + sub + ")", NAME + "%");
        owner.update("DELETE FROM refresh_token WHERE tenant_id IN (" + sub + ")", NAME + "%");
        owner.update("DELETE FROM app_user WHERE tenant_id IN (" + sub + ")", NAME + "%");
        owner.update("DELETE FROM tenant WHERE name LIKE ?", NAME + "%");
    }

    // ---- helpers ------------------------------------------------------------------------------------------

    private UUID newTenant() {
        UUID id = PostgresTestDatabase.insertTenant(owner, NAME + UUID.randomUUID());
        owner.update("UPDATE tenant SET mobile_app_enabled = TRUE WHERE tenant_id = ?", id);
        return id;
    }

    private UUID agentIn(UUID tenantId, String endpoint) {
        UUID user = UUID.randomUUID();
        owner.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash, voice_endpoint) "
                + "VALUES (?, ?, 'AGENT', ?, ?, ?)", user, tenantId, "be358-" + user + "@example.test",
                "x".repeat(60), endpoint);
        return user;
    }

    /** Agent with a registered device on a live refresh family, voice channel MOBILE. */
    private UUID mobileAgent(UUID tenantId, UUID installation) {
        UUID user = agentIn(tenantId, "MOBILE");
        UUID sid = UUID.randomUUID();
        UUID tokenId = UUID.randomUUID();
        owner.update("""
                INSERT INTO refresh_token (token_id, user_id, tenant_id, token_hash, expires_at, is_revoked, session_id)
                VALUES (?, ?, ?, ?, now() + interval '7 days', FALSE, ?)""", tokenId, user, tenantId,
                "t-" + tokenId + "-" + seq.incrementAndGet(), sid);
        devices.register(new RegisterMobileDeviceCommand(tenantId, user, installation, "ANDROID", sid, "1.0", "14",
                "Pixel"));
        owner.update("UPDATE app_user SET voice_endpoint = 'MOBILE' WHERE user_id = ?", user);
        return user;
    }

    private void lastSeen(UUID user, Instant at) {
        owner.update("UPDATE agent_mobile_device SET last_seen_at = ? WHERE user_id = ? AND revoked_at IS NULL",
                Timestamp.from(at), user);
    }

    private Instant lastSeenOf(UUID user) {
        return owner.queryForObject("SELECT last_seen_at FROM agent_mobile_device WHERE user_id = ? "
                + "AND revoked_at IS NULL", Timestamp.class, user).toInstant();
    }

    private Map<UUID, MobileAgentState> states(UUID tenantId, UUID... users) {
        return devices.findMobileAgentStates(tenantId, List.of(users));
    }

    // ---- tests --------------------------------------------------------------------------------------------

    @Test
    @DisplayName("sweeper bez TenantContext widzi urzadzenia swoich tenantow (rola bez BYPASSRLS), a nie cudzych")
    void statesVisibleWithoutTenantContext() {
        UUID a = mobileAgent(tenant, UUID.randomUUID());
        UUID otherTenant = newTenant();
        UUID b = mobileAgent(otherTenant, UUID.randomUUID());
        UUID web = agentIn(tenant, "WEB");

        Map<UUID, MobileAgentState> mine = states(tenant, a, b, web);

        assertThat(TenantContext.isSet()).isFalse();
        assertThat(mine).containsOnlyKeys(a); // b is another tenant's agent, the WEB agent is not a MOBILE one
        assertThat(mine.get(a).reachable()).isTrue();
        assertThat(states(otherTenant, a, b)).containsOnlyKeys(b);
    }

    @Test
    @DisplayName("limit ciszy per tenant: swiezosc liczona z last_seen_at i limitu tenanta (domyslnie 480 min)")
    void freshnessFollowsTheTenantLimit() {
        UUID a = mobileAgent(tenant, UUID.randomUUID());
        lastSeen(a, CLOCK.instant().minus(Duration.ofMinutes(100)));
        assertThat(states(tenant, a).get(a).reachable()).as("100 min < domyslne 480").isTrue();
        assertThat(devices.mobilePresenceMaxSilenceMinutes(tenant)).isEqualTo(480);

        owner.update("UPDATE tenant SET mobile_presence_max_silence_minutes = 15 WHERE tenant_id = ?", tenant);
        MobileAgentState stale = states(tenant, a).get(a);
        assertThat(devices.mobilePresenceMaxSilenceMinutes(tenant)).isEqualTo(15);
        assertThat(stale.liveDevice()).isTrue();
        assertThat(stale.fresh()).as("100 min > limit 15").isFalse();
        assertThat(stale.reachable()).isFalse();

        lastSeen(a, CLOCK.instant().minus(Duration.ofMinutes(14)));
        assertThat(states(tenant, a).get(a).reachable()).as("14 min < 15").isTrue();

        owner.update("UPDATE tenant SET mobile_presence_max_silence_minutes = 1440 WHERE tenant_id = ?", tenant);
        lastSeen(a, CLOCK.instant().minus(Duration.ofHours(23)));
        assertThat(states(tenant, a).get(a).reachable()).as("23 h < 24 h").isTrue();
    }

    @Test
    @DisplayName("sterowany zegar: aplikacja w tle nie wypada przed limitem, po limicie tak")
    void controlledClockCrossesTheLimit() {
        UUID a = mobileAgent(tenant, UUID.randomUUID());
        lastSeen(a, CLOCK.instant());

        CLOCK.advance(Duration.ofHours(7).plusMinutes(59));
        assertThat(states(tenant, a).get(a).reachable()).isTrue();

        CLOCK.advance(Duration.ofMinutes(2));
        assertThat(states(tenant, a).get(a).reachable()).isFalse();
        CLOCK.advance(Duration.ofHours(-8).minusMinutes(1)); // keep the shared clock near real time
    }

    @Test
    @DisplayName("urzadzenie uniewaznione (token Voice moze jeszcze zyc): zywe = nie; kolumna MOBILE nic nie zmienia")
    void revokedDeviceIsNotReachable() {
        UUID a = mobileAgent(tenant, UUID.randomUUID());
        owner.update("UPDATE agent_mobile_device SET revoked_at = now(), revoke_reason = 'UNREGISTERED' "
                + "WHERE user_id = ?", a);

        MobileAgentState s = states(tenant, a).get(a);

        assertThat(s.liveDevice()).isFalse();
        assertThat(s.reachable()).isFalse();
    }

    @Test
    @DisplayName("martwa rodzina refresh, wylaczona aplikacja tenanta i dezaktywowany agent: niedostepny")
    void deadFamilyAppOffInactiveAgent() {
        UUID dead = mobileAgent(tenant, UUID.randomUUID());
        owner.update("UPDATE refresh_token SET is_revoked = TRUE WHERE user_id = ?", dead);
        assertThat(states(tenant, dead).get(dead).reachable()).isFalse();

        UUID off = mobileAgent(tenant, UUID.randomUUID());
        owner.update("UPDATE tenant SET mobile_app_enabled = FALSE WHERE tenant_id = ?", tenant);
        assertThat(states(tenant, off).get(off).reachable()).isFalse();
        owner.update("UPDATE tenant SET mobile_app_enabled = TRUE WHERE tenant_id = ?", tenant);
        assertThat(states(tenant, off).get(off).reachable()).isTrue();

        owner.update("UPDATE app_user SET is_active = FALSE WHERE user_id = ?", off);
        assertThat(states(tenant, off)).isEmpty();
    }

    @Test
    @DisplayName("dwa urzadzenia tego samego agenta: tylko aktywne jest celem (poprzednie zastapione)")
    void onlyTheActiveOfTwoDevices() {
        UUID oldInstallation = UUID.randomUUID();
        UUID a = mobileAgent(tenant, oldInstallation);
        UUID newInstallation = UUID.randomUUID();
        UUID newSid = UUID.randomUUID();
        UUID tokenId = UUID.randomUUID();
        owner.update("""
                INSERT INTO refresh_token (token_id, user_id, tenant_id, token_hash, expires_at, is_revoked, session_id)
                VALUES (?, ?, ?, ?, now() + interval '7 days', FALSE, ?)""", tokenId, a, tenant,
                "t-" + tokenId + "-" + seq.incrementAndGet(), newSid);
        devices.register(new RegisterMobileDeviceCommand(tenant, a, newInstallation, "ANDROID", newSid, "1.0", "14",
                "Pixel"));

        assertThat(states(tenant, a).get(a).reachable()).isTrue();
        assertThat(devices.findActiveDevice(tenant, a).orElseThrow().installationId()).isEqualTo(newInstallation);
        assertThat(owner.queryForObject("SELECT count(*) FROM agent_mobile_device WHERE user_id = ? "
                + "AND revoked_at IS NULL", Integer.class, a)).isEqualTo(1);
        // heartbeat of the replaced phone is refused: it does not keep the agent present
        assertThatThrownBy(() -> devices.heartbeat(tenant, a, oldInstallation))
                .isInstanceOf(MobileAccessDeniedException.class);
    }

    @Test
    @DisplayName("heartbeat: odswieza last_seen_at, ograniczany do raz na 60 s, bez TenantContext; nieaktywne = 403")
    void heartbeatRefreshesAndIsThrottled() {
        UUID installation = UUID.randomUUID();
        UUID a = mobileAgent(tenant, installation);
        lastSeen(a, CLOCK.instant().minus(Duration.ofHours(3)));

        devices.heartbeat(tenant, a, installation);
        assertThat(lastSeenOf(a)).isCloseTo(CLOCK.instant(), org.assertj.core.api.Assertions.within(1,
                java.time.temporal.ChronoUnit.SECONDS));

        Instant afterFirst = lastSeenOf(a);
        CLOCK.advance(Duration.ofSeconds(30));
        devices.heartbeat(tenant, a, installation); // throttled: no write, still 204 (no exception)
        assertThat(lastSeenOf(a)).isEqualTo(afterFirst);

        CLOCK.advance(Duration.ofSeconds(31));
        devices.heartbeat(tenant, a, installation);
        assertThat(lastSeenOf(a)).isAfter(afterFirst);
        CLOCK.advance(Duration.ofSeconds(-61));

        assertThatThrownBy(() -> devices.heartbeat(tenant, a, UUID.randomUUID()))
                .isInstanceOf(MobileAccessDeniedException.class);
        UUID other = mobileAgent(tenant, UUID.randomUUID());
        assertThatThrownBy(() -> devices.heartbeat(tenant, other, installation))
                .as("cudze urzadzenie").isInstanceOf(MobileAccessDeniedException.class);
        assertThat(TenantContext.isSet()).isFalse();
    }
}
