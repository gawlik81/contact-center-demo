package com.contactcenter.security;

import com.contactcenter.app.ContactCenterApplication;
import com.contactcenter.domain.audit.AuditLogEvent;
import com.contactcenter.domain.audit.AuditLogService;
import com.contactcenter.infrastructure.persistence.converter.MfaSecretConverter;
import com.contactcenter.support.ClickHouseTestContainer;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.contactcenter.support.RabbitMqTestContainer;
import com.contactcenter.support.RedisTestContainer;
import com.zaxxer.hikari.HikariDataSource;
import dev.samstevens.totp.code.CodeGenerator;
import dev.samstevens.totp.code.DefaultCodeGenerator;
import dev.samstevens.totp.code.HashingAlgorithm;
import dev.samstevens.totp.secret.DefaultSecretGenerator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;

/**
 * BE-373: reset MFA by an administrator ({@code POST /api/auth/mfa/reset/{userId}}), end to end: the whole
 * application context (profile {@code prod}, real PostgreSQL / Redis / RabbitMQ), real HTTP and STOMP. Covers the
 * role x tenant x target matrix, the 409 codes, the invalidation of refresh / access tokens and of an open WebSocket
 * session, the audit entry, the regression of {@code PATCH /api/users/{id}} with {@code mfaEnabled}, and
 * {@code GET /api/users/me} for every role including SUPER_ADMIN (FE-204).
 */
@SpringBootTest(classes = ContactCenterApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("prod")
@DisplayName("BE-373: reset MFA przez administratora i GET /users/me (HTTP + STOMP, pełny kontekst)")
class MfaResetE2ETest {

    private static final String PASSWORD = "Start-Pass-1";

    @DynamicPropertySource
    static void externalDependencies(DynamicPropertyRegistry registry) {
        // BE-385: the test signs with the repository key pair; prod refuses it unless explicitly allowed
        registry.add("app.jwt.allow-repository-key", () -> "true");
        registry.add("spring.datasource.url", PostgresTestDatabase::jdbcUrl);
        // The login path reads app_user before any tenant context exists, which the RLS policy of a restricted role
        // does not allow for tenant users; this test is about token handling, so the application connects as the
        // database owner (no RLS), like the other end-to-end tests that log in.
        registry.add("spring.datasource.username", () -> "cc_test");
        registry.add("spring.datasource.password", () -> "cc_test");
        registry.add("spring.flyway.user", () -> "cc_test");
        registry.add("spring.flyway.password", () -> "cc_test");
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "5");
        registry.add("spring.datasource.hikari.minimum-idle", () -> "1");
        registry.add("spring.datasource.clickhouse.url", ClickHouseTestContainer::jdbcUrl);
        registry.add("spring.data.redis.host", RedisTestContainer::host);
        registry.add("spring.data.redis.port", RedisTestContainer::port);
        registry.add("spring.data.redis.password", () -> "");
        registry.add("spring.rabbitmq.host", RabbitMqTestContainer::host);
        registry.add("spring.rabbitmq.port", RabbitMqTestContainer::amqpPort);
        registry.add("spring.rabbitmq.username", RabbitMqTestContainer::username);
        registry.add("spring.rabbitmq.password", RabbitMqTestContainer::password);
        registry.add("s3.endpoint", () -> "http://localhost:1");
        registry.add("twilio.account-sid", () -> "AC00000000000000000000000000000000");
        registry.add("twilio.auth-token", () -> "00000000000000000000000000000000");
        registry.add("twilio.phone-number", () -> "+48000000000");
        registry.add("twilio.api-key-sid", () -> "SK00000000000000000000000000000000");
        registry.add("twilio.api-key-secret", () -> "fake-secret");
        registry.add("twilio.twiml-app-sid", () -> "AP00000000000000000000000000000000");
        registry.add("super-admin.email", () -> "be373-bootstrap@example.invalid");
        registry.add("super-admin.password", () -> "Be347-bootstrap-Pa55word!");
        registry.add("websocket.hmac.secret", () -> "be373-test-hmac-secret-0123456789abcdef");
        registry.add("websocket.session.control.environment", () -> "be373-test");
        registry.add("logging.file.name", () -> "target/mfa-reset-e2e-test.log");
    }

    /** Scheduler stub, as in the full-context startup test: no job fires during the test. */
    @MockitoBean(name = "taskScheduler")
    private TaskScheduler taskScheduler;

    @MockitoSpyBean private AuditLogService auditLogService;

    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private StringRedisTemplate redis;
    @LocalServerPort private int port;

    private static final HikariDataSource OWNER_POOL = PostgresTestDatabase.superuserPool(2);
    private static final JdbcTemplate JDBC = new JdbcTemplate(OWNER_POOL);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final CodeGenerator TOTP = new DefaultCodeGenerator(HashingAlgorithm.SHA1, 6);

    @AfterAll
    static void closePool() {
        OWNER_POOL.close();
    }

    // ------------------------------------------------------------------ fixtures

    private record Account(UUID id, UUID tenantId, String email, String mfaSecret, String role) {
    }

    private UUID newTenant() {
        return PostgresTestDatabase.insertTenant(JDBC, "Tenant BE-373 " + UUID.randomUUID());
    }

    /** SUPER_ADMIN has no tenant (a {@code null} tenantId is ignored for it). */
    private Account account(String role, UUID tenantId, boolean mfa) {
        UUID id = UUID.randomUUID();
        String email = "be373-" + id + "@test.local";
        String secret = mfa ? new DefaultSecretGenerator(32).generate().replace("=", "") : null;
        UUID tid = "SUPER_ADMIN".equals(role) ? null : tenantId;
        JDBC.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash, password_reset_required, "
                        + "mfa_enabled, mfa_secret) VALUES (?, ?, ?, ?, ?, false, ?, ?)",
                id, tid, role, email, passwordEncoder.encode(PASSWORD), mfa, secret);
        return new Account(id, tid, email, secret, role);
    }

    private static String validCode(Account a) {
        try {
            return TOTP.generate(a.mfaSecret(), Math.floorDiv(System.currentTimeMillis() / 1000, 30));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private boolean dbMfaEnabled(Account a) {
        return Boolean.TRUE.equals(JDBC.queryForObject("SELECT mfa_enabled FROM app_user WHERE user_id = ?",
                Boolean.class, a.id()));
    }

    private String dbMfaSecret(Account a) {
        return JDBC.queryForObject("SELECT mfa_secret FROM app_user WHERE user_id = ?", String.class, a.id());
    }

    // ------------------------------------------------------------------ HTTP / STOMP helpers

    private record Resp(int status, String contentType, String retryAfter, String cacheControl, String pragma,
                        JsonNode body) {
        String code() {
            return body.path("code").asText("");
        }

        String text(String field) {
            return body.path(field).asText(null);
        }

        boolean flag(String field) {
            return body.path(field).asBoolean(false);
        }
    }

    private Resp call(String method, String path, String bearer, Object body) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .header("Content-Type", "application/json");
            if (bearer != null) {
                b.header("Authorization", "Bearer " + bearer);
            }
            b.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
            HttpResponse<String> r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
            JsonNode node = r.body() == null || r.body().isBlank() ? JSON.createObjectNode() : JSON.readTree(r.body());
            return new Resp(r.statusCode(), r.headers().firstValue("Content-Type").orElse(""),
                    r.headers().firstValue("Retry-After").orElse(null),
                    r.headers().firstValue("Cache-Control").orElse(null),
                    r.headers().firstValue("Pragma").orElse(null), node);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Resp login(Account a) {
        redis.delete(redis.keys("rate:login:*"));
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("tenantId", a.tenantId() == null ? "" : a.tenantId().toString());
        body.put("email", a.email());
        body.put("password", PASSWORD);
        Resp r = call("POST", "/api/auth/login", null, body);
        assertThat(r.status()).as("login " + r.body()).isEqualTo(200);
        return r;
    }

    /** Access token of a full (verified) session: login, then TOTP when the account has MFA. */
    private String fullToken(Account a) {
        Resp login = login(a);
        if (a.mfaSecret() == null) {
            return login.text("accessToken");
        }
        Resp v = call("POST", "/api/auth/mfa/verify", login.text("accessToken"),
                java.util.Map.of("code", validCode(a)));
        assertThat(v.status()).as("verify " + v.body()).isEqualTo(200);
        return v.text("accessToken");
    }

    private Resp reset(String bearer, UUID targetId) {
        return call("POST", "/api/auth/mfa/reset/" + targetId, bearer, null);
    }

    /** Decoded payload of a JWT: the claims, to check the {@code pending} marker. */
    private static JsonNode claims(String jwt) {
        try {
            return JSON.readTree(new String(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]), StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** STOMP CONNECT with the token: the ERROR frame's {@code code}, or {@code "CONNECTED"}. */
    private String stompConnect(String token) throws Exception {
        WebSocketStompClient stomp = new WebSocketStompClient(new StandardWebSocketClient());
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.initialize();
        stomp.setTaskScheduler(scheduler);
        LinkedBlockingQueue<String> outcome = new LinkedBlockingQueue<>();
        StompHeaders connect = new StompHeaders();
        connect.add("Authorization", "Bearer " + token);
        StompSession session = null;
        try {
            var future = stomp.connectAsync("ws://localhost:" + port + "/ws-native", new WebSocketHttpHeaders(), connect,
                    new StompSessionHandlerAdapter() {
                        @Override
                        public void handleFrame(StompHeaders headers, Object payload) {
                            outcome.add(String.valueOf(headers.getFirst("code")));
                        }
                    });
            try {
                session = future.get(15, TimeUnit.SECONDS);
                return "CONNECTED";
            } catch (java.util.concurrent.ExecutionException e) {
                String code = outcome.poll(10, TimeUnit.SECONDS);
                return code != null ? code : "FAILED:" + e.getCause();
            }
        } finally {
            if (session != null) {
                session.disconnect();
            }
            scheduler.shutdown();
        }
    }

    /** Opens a STOMP session and keeps it; the caller disconnects. */
    private StompSession openStomp(String token) throws Exception {
        WebSocketStompClient stomp = new WebSocketStompClient(new StandardWebSocketClient());
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.initialize();
        stomp.setTaskScheduler(scheduler);
        StompHeaders connect = new StompHeaders();
        connect.add("Authorization", "Bearer " + token);
        return stomp.connectAsync("ws://localhost:" + port + "/ws-native", new WebSocketHttpHeaders(), connect,
                new StompSessionHandlerAdapter() {
                }).get(15, TimeUnit.SECONDS);
    }

    // ------------------------------------------------------------------ matrix

    @Test
    @DisplayName("ADMIN resetuje MFA zwykłego użytkownika własnego tenanta: 204, flaga i sekret wyczyszczone")
    void adminResetsOwnTenantUser() {
        UUID t = newTenant();
        Account admin = account("ADMIN", t, false);
        Account agent = account("AGENT", t, true);

        Resp r = reset(fullToken(admin), agent.id());

        assertThat(r.status()).as("body " + r.body()).isEqualTo(204);
        assertThat(dbMfaEnabled(agent)).isFalse();
        assertThat(dbMfaSecret(agent)).isNull();
    }

    @Test
    @DisplayName("ADMIN: użytkownik obcego tenanta -> 403, nic się nie zmienia")
    void adminCannotResetForeignTenantUser() {
        Account admin = account("ADMIN", newTenant(), false);
        Account foreign = account("AGENT", newTenant(), true);

        Resp r = reset(fullToken(admin), foreign.id());

        assertThat(r.status()).isEqualTo(403);
        assertThat(dbMfaEnabled(foreign)).isTrue();
        assertThat(dbMfaSecret(foreign)).isEqualTo(foreign.mfaSecret());
    }

    @Test
    @DisplayName("ADMIN wobec SUPER_ADMIN -> 403, nic się nie zmienia")
    void adminCannotResetSuperAdmin() {
        Account admin = account("ADMIN", newTenant(), false);
        Account sa = account("SUPER_ADMIN", null, true);

        Resp r = reset(fullToken(admin), sa.id());

        assertThat(r.status()).isEqualTo(403);
        assertThat(dbMfaEnabled(sa)).isTrue();
    }

    @Test
    @DisplayName("SUPER_ADMIN resetuje użytkownika dowolnego tenanta oraz inne konto SUPER_ADMIN")
    void superAdminResetsAnyone() {
        Account sa = account("SUPER_ADMIN", null, false);
        Account agent = account("AGENT", newTenant(), true);
        Account otherSa = account("SUPER_ADMIN", null, true);
        String token = fullToken(sa);

        assertThat(reset(token, agent.id()).status()).isEqualTo(204);
        assertThat(reset(token, otherSa.id()).status()).isEqualTo(204);
        assertThat(dbMfaEnabled(agent)).isFalse();
        assertThat(dbMfaSecret(agent)).isNull();
        assertThat(dbMfaEnabled(otherSa)).isFalse();
        assertThat(dbMfaSecret(otherSa)).isNull();
    }

    @Test
    @DisplayName("SUPERVISOR i AGENT -> 403")
    void supervisorAndAgentAreForbidden() {
        UUID t = newTenant();
        Account target = account("AGENT", t, true);
        Account supervisor = account("SUPERVISOR", t, false);
        Account agent = account("AGENT", t, false);

        assertThat(reset(fullToken(supervisor), target.id()).status()).isEqualTo(403);
        assertThat(reset(fullToken(agent), target.id()).status()).isEqualTo(403);
        assertThat(dbMfaEnabled(target)).isTrue();
    }

    @Test
    @DisplayName("brak tokenu -> 401")
    void unauthenticatedIsRejected() {
        assertThat(reset(null, UUID.randomUUID()).status()).isEqualTo(401);
    }

    @Test
    @DisplayName("własne MFA (ADMIN i SUPER_ADMIN): 409 MFA_RESET_SELF, MFA zostaje")
    void selfResetIsConflict() {
        Account admin = account("ADMIN", newTenant(), true);
        Account sa = account("SUPER_ADMIN", null, true);

        Resp a = reset(fullToken(admin), admin.id());
        Resp s = reset(fullToken(sa), sa.id());

        assertThat(a.status()).isEqualTo(409);
        assertThat(a.contentType()).startsWith("application/problem+json");
        assertThat(a.code()).isEqualTo("MFA_RESET_SELF");
        assertThat(s.status()).isEqualTo(409);
        assertThat(s.code()).isEqualTo("MFA_RESET_SELF");
        assertThat(dbMfaEnabled(admin)).isTrue();
        assertThat(dbMfaEnabled(sa)).isTrue();
    }

    @Test
    @DisplayName("użytkownik bez aktywnego MFA: 409 MFA_NOT_ENABLED; kolejny reset po sukcesie też")
    void notEnabledIsConflict() {
        UUID t = newTenant();
        Account admin = account("ADMIN", t, false);
        Account plain = account("AGENT", t, false);
        Account withMfa = account("AGENT", t, true);
        String token = fullToken(admin);

        Resp r = reset(token, plain.id());
        assertThat(r.status()).isEqualTo(409);
        assertThat(r.code()).isEqualTo("MFA_NOT_ENABLED");

        assertThat(reset(token, withMfa.id()).status()).isEqualTo(204);
        Resp again = reset(token, withMfa.id());
        assertThat(again.status()).isEqualTo(409);
        assertThat(again.code()).isEqualTo("MFA_NOT_ENABLED");
    }

    @Test
    @DisplayName("nieistniejący użytkownik -> 422 (jak force-reset)")
    void unknownUserIs422() {
        Account admin = account("ADMIN", newTenant(), false);
        assertThat(reset(fullToken(admin), UUID.randomUUID()).status()).isEqualTo(422);
    }

    @Test
    @DisplayName("token pending (MFA lub zmiana hasła) administratora NIE wywoła resetu: 403 z kodem pending")
    void pendingTokenCannotReset() {
        UUID t = newTenant();
        Account target = account("AGENT", t, true);
        Account adminMfa = account("ADMIN", t, true);
        Resp login = login(adminMfa);

        Resp r = reset(login.text("accessToken"), target.id());

        assertThat(r.status()).isEqualTo(403);
        assertThat(r.code()).isEqualTo("MFA_REQUIRED");
        assertThat(dbMfaEnabled(target)).isTrue();

        Account adminPw = account("ADMIN", t, false);
        JDBC.update("UPDATE app_user SET password_reset_required = true WHERE user_id = ?", adminPw.id());
        Resp pw = reset(login(adminPw).text("accessToken"), target.id());
        assertThat(pw.status()).isEqualTo(403);
        assertThat(pw.code()).isEqualTo("PASSWORD_CHANGE_REQUIRED");
        assertThat(dbMfaEnabled(target)).isTrue();
    }

    // ------------------------------------------------------------------ session invalidation, audit

    @Test
    @DisplayName("po resecie: refresh token, access token i otwarta sesja WebSocket użytkownika unieważnione; logowanie bez MFA działa")
    void resetInvalidatesRefreshAccessAndWebSocket() throws Exception {
        UUID t = newTenant();
        Account admin = account("ADMIN", t, false);
        Account target = account("AGENT", t, true);

        Resp login = login(target);
        Resp verified = call("POST", "/api/auth/mfa/verify", login.text("accessToken"),
                java.util.Map.of("code", validCode(target)));
        String access = verified.text("accessToken");
        String refreshToken = login.text("refreshToken");
        assertThat(call("GET", "/api/users/me", access, null).status()).isEqualTo(200);
        StompSession ws = openStomp(access);
        assertThat(ws.isConnected()).isTrue();

        String adminToken = fullToken(admin);
        // the revoked-since marker has one-second resolution (iat < marker second, see TokenRevocationService):
        // a token issued within the same second as the reset is not rejected, so the test steps over it
        Thread.sleep(1100);
        assertThat(reset(adminToken, target.id()).status()).isEqualTo(204);

        assertThat(call("GET", "/api/users/me", access, null).status()).as("old access token").isEqualTo(401);
        assertThat(call("POST", "/api/auth/refresh", null, java.util.Map.of("refreshToken", refreshToken)).status())
                .as("old refresh token").isEqualTo(401);
        assertThat(JDBC.queryForObject("SELECT COUNT(*) FROM refresh_token WHERE user_id = ? AND is_revoked = false",
                Integer.class, target.id())).isZero();
        for (int i = 0; i < 100 && ws.isConnected(); i++) {
            Thread.sleep(100);
        }
        assertThat(ws.isConnected()).as("open WebSocket session closed").isFalse();
        assertThat(stompConnect(access)).as("reconnect with the old token").isNotEqualTo("CONNECTED");

        // the account logs in with the password only, no TOTP step
        Resp again = login(new Account(target.id(), t, target.email(), null, "AGENT"));
        assertThat(again.flag("mfaRequired")).isFalse();
        assertThat(call("GET", "/api/users/me", again.text("accessToken"), null).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("audyt USER_MFA_RESET: kto (userId), kogo (entityId), tenant celu w new_value, bez sekretu")
    void resetIsAudited() {
        UUID t = newTenant();
        Account sa = account("SUPER_ADMIN", null, false);
        Account target = account("AGENT", t, true);

        assertThat(reset(fullToken(sa), target.id()).status()).isEqualTo(204);

        ArgumentCaptor<AuditLogEvent> captor = ArgumentCaptor.forClass(AuditLogEvent.class);
        verify(auditLogService, atLeastOnce()).publishAuditEvent(captor.capture());
        List<AuditLogEvent> mine = captor.getAllValues().stream()
                .filter(e -> "USER_MFA_RESET".equals(e.action()) && target.id().equals(e.entityId())).toList();
        assertThat(mine).hasSize(1);
        AuditLogEvent e = mine.get(0);
        assertThat(e.userId()).isEqualTo(sa.id());
        assertThat(e.entityType()).isEqualTo("USER");
        assertThat(e.newValue()).contains(t.toString()).contains("\"mfaEnabled\":false");
        assertThat(String.valueOf(e.newValue()) + e.oldValue()).doesNotContain(target.mfaSecret())
                .doesNotContainIgnoringCase("mfaSecret");
    }

    // ------------------------------------------------------------------ PATCH /api/users/{id} regression

    @Test
    @DisplayName("PATCH /api/users/{id} z mfaEnabled (false i true) -> 400, MFA i sekret bez zmian; PATCH imienia działa")
    void patchWithMfaEnabledIsRejected() {
        UUID t = newTenant();
        Account admin = account("ADMIN", t, false);
        Account target = account("AGENT", t, true);
        String token = fullToken(admin);

        Resp off = call("PATCH", "/api/users/" + target.id(), token, java.util.Map.of("mfaEnabled", false));
        Resp on = call("PATCH", "/api/users/" + target.id(), token, java.util.Map.of("mfaEnabled", true));

        assertThat(off.status()).as("body " + off.body()).isEqualTo(400);
        assertThat(on.status()).isEqualTo(400);
        assertThat(dbMfaEnabled(target)).isTrue();
        assertThat(dbMfaSecret(target)).isEqualTo(target.mfaSecret());

        Resp name = call("PATCH", "/api/users/" + target.id(), token, java.util.Map.of("firstName", "Anna"));
        assertThat(name.status()).as("body " + name.body()).isEqualTo(200);
        assertThat(name.body().path("firstName").asText()).isEqualTo("Anna");
        assertThat(name.body().path("mfaEnabled").asBoolean()).isTrue();
        // the entity was saved, so the seed is now stored encrypted (BE-375) - the same seed
        assertThat(new MfaSecretConverter(JpaTestContext.TEST_ENCRYPTION_SECRET)
                .reveal(dbMfaSecret(target))).isEqualTo(target.mfaSecret())
                .isNotEqualTo(dbMfaSecret(target));
    }

    @Test
    @DisplayName("BE-375: uszkodzony sekret psuje tylko weryfikację TOTP tego konta; lista, login i reset działają")
    void damagedSecretAffectsOnlyTotpVerification() {
        UUID t = newTenant();
        Account admin = account("ADMIN", t, false);
        Account target = account("AGENT", t, true);
        String damaged = "A".repeat(80);
        JDBC.update("UPDATE app_user SET mfa_secret = ? WHERE user_id = ?", damaged, target.id());
        String token = fullToken(admin);

        Resp pending = login(target);
        Resp verify = call("POST", "/api/auth/mfa/verify", pending.text("accessToken"),
                java.util.Map.of("code", "000000"));
        assertThat(verify.status()).as("body " + verify.body()).isEqualTo(409);
        assertThat(call("GET", "/api/users", token, null).status()).isEqualTo(200);
        Resp name = call("PATCH", "/api/users/" + target.id(), token, java.util.Map.of("firstName", "Anna"));
        assertThat(name.status()).as("body " + name.body()).isEqualTo(200);
        assertThat(dbMfaSecret(target)).isEqualTo(damaged);

        Resp reset = call("POST", "/api/auth/mfa/reset/" + target.id(), token, null);
        assertThat(reset.status()).as("body " + reset.body()).isEqualTo(204);
        assertThat(dbMfaSecret(target)).isNull();
    }

    // ------------------------------------------------------------------ GET /api/users/me, lists, setup

    @Test
    @DisplayName("GET /api/users/me: każda rola (w tym SUPER_ADMIN bez tenanta) -> 200 z mfaEnabled, bez sekretu")
    void meReturnsMfaEnabledForEveryRole() {
        UUID t = newTenant();
        for (String role : List.of("SUPER_ADMIN", "ADMIN", "SUPERVISOR", "AGENT")) {
            for (boolean mfa : new boolean[] {false, true}) {
                Account a = account(role, t, mfa);
                Resp me = call("GET", "/api/users/me", fullToken(a), null);
                assertThat(me.status()).as(role + " mfa=" + mfa + " " + me.body()).isEqualTo(200);
                assertThat(me.body().path("id").asText()).isEqualTo(a.id().toString());
                assertThat(me.body().path("email").asText()).isEqualTo(a.email());
                assertThat(me.body().path("mfaEnabled").asBoolean()).isEqualTo(mfa);
                assertThat(me.body().has("mfaSecret")).isFalse();
                assertThat(me.body().has("passwordHash")).isFalse();
                if ("SUPER_ADMIN".equals(role)) {
                    assertThat(me.body().path("tenantId").isNull() || me.body().path("tenantId").isMissingNode())
                            .isTrue();
                }
            }
        }
    }

    @Test
    @DisplayName("listy użytkowników (/api/users i /api/admin/users) oraz szczegóły zwracają mfaEnabled")
    void listAndDetailExposeMfaEnabled() {
        UUID t = newTenant();
        Account admin = account("ADMIN", t, false);
        Account sa = account("SUPER_ADMIN", null, false);
        Account withMfa = account("AGENT", t, true);
        Account without = account("AGENT", t, false);

        Resp tenantList = call("GET", "/api/users?size=100", fullToken(admin), null);
        assertThat(tenantList.status()).as("body " + tenantList.body()).isEqualTo(200);
        assertThat(flagOf(tenantList, withMfa)).isTrue();
        assertThat(flagOf(tenantList, without)).isFalse();

        Resp detail = call("GET", "/api/users/" + withMfa.id(), fullToken(admin), null);
        assertThat(detail.status()).isEqualTo(200);
        assertThat(detail.body().path("mfaEnabled").asBoolean()).isTrue();

        Resp platformList = call("GET", "/api/admin/users?size=100&tenantId=" + t, fullToken(sa), null);
        assertThat(platformList.status()).as("body " + platformList.body()).isEqualTo(200);
        assertThat(flagOf(platformList, withMfa)).isTrue();
        assertThat(flagOf(platformList, without)).isFalse();
    }

    private static boolean flagOf(Resp list, Account a) {
        for (JsonNode n : list.body().path("content")) {
            if (a.id().toString().equals(n.path("id").asText())) {
                assertThat(n.has("mfaEnabled")).isTrue();
                return n.path("mfaEnabled").asBoolean();
            }
        }
        throw new AssertionError("user " + a.id() + " not on the list: " + list.body());
    }

    @Test
    @DisplayName("GET /api/auth/mfa/setup: qrCodeUri to data URI PNG (do <img>), secret Base32; po resecie setup znów możliwy")
    void setupReturnsPngDataUriAndWorksAfterReset() {
        UUID t = newTenant();
        Account admin = account("ADMIN", t, false);
        Account user = account("AGENT", t, true);
        assertThat(reset(fullToken(admin), user.id()).status()).isEqualTo(204);

        Resp setup = call("GET", "/api/auth/mfa/setup", fullToken(new Account(user.id(), t, user.email(), null, "AGENT")),
                null);

        assertThat(setup.status()).as("body " + setup.body()).isEqualTo(200);
        assertThat(setup.text("qrCodeUri")).startsWith("data:image/png;base64,");
        assertThat(setup.text("secret")).matches("[A-Z2-7]{16,}");
        // the body carries the TOTP secret and its QR code
        assertThat(setup.cacheControl()).contains("no-store");
        assertThat(setup.pragma()).isEqualTo("no-cache");
    }

    @Test
    @DisplayName("GET /api/users/me: dwa konta SUPER_ADMIN (oba tenant_id NULL) - każde dostaje własny wiersz")
    void twoSuperAdminsEachGetTheirOwnRow() {
        Account first = account("SUPER_ADMIN", null, false);
        Account second = account("SUPER_ADMIN", null, true);

        Resp a = call("GET", "/api/users/me", fullToken(first), null);
        Resp b = call("GET", "/api/users/me", fullToken(second), null);

        assertThat(a.status()).isEqualTo(200);
        assertThat(b.status()).isEqualTo(200);
        assertThat(a.body().path("id").asText()).isEqualTo(first.id().toString());
        assertThat(a.body().path("mfaEnabled").asBoolean()).isFalse();
        assertThat(b.body().path("id").asText()).isEqualTo(second.id().toString());
        assertThat(b.body().path("mfaEnabled").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("PATCH z mfaEnabled dla nieistniejącego id: 400 (pole odrzucone przed załadowaniem użytkownika), z mapą errors")
    void patchMfaEnabledIsRejectedBeforeLookup() {
        Account admin = account("ADMIN", newTenant(), false);

        Resp r = call("PATCH", "/api/users/" + UUID.randomUUID(), fullToken(admin),
                java.util.Map.of("mfaEnabled", false));

        assertThat(r.status()).isEqualTo(400);
        assertThat(r.body().path("errors").has("mfaEnabled")).isTrue();
    }

    @Test
    @DisplayName("wyścig reset vs mfa/verify: verify czeka na blokadę wiersza i po zatwierdzonym resecie jest odrzucony (brak tokenu)")
    void verifyWaitingOnResetIsRefusedAfterCommit() throws Exception {
        UUID t = newTenant();
        Account target = account("AGENT", t, true);
        Resp login = login(target);
        String pending = login.text("accessToken");
        String code = validCode(target);

        java.util.concurrent.CompletableFuture<Resp> verify;
        try (java.sql.Connection holder = OWNER_POOL.getConnection()) {
            holder.setAutoCommit(false);
            try (java.sql.PreparedStatement lock = holder.prepareStatement(
                    "SELECT 1 FROM app_user WHERE user_id = ? FOR UPDATE")) {
                lock.setObject(1, target.id());
                lock.executeQuery();
            }
            // the "reset" in progress holds the row; verify has to wait for it instead of reading the old secret
            verify = java.util.concurrent.CompletableFuture.supplyAsync(() ->
                    call("POST", "/api/auth/mfa/verify", pending, java.util.Map.of("code", code)));
            Thread.sleep(2000);
            assertThat(verify.isDone()).as("verify waits for the row lock").isFalse();

            try (java.sql.PreparedStatement reset = holder.prepareStatement(
                    "UPDATE app_user SET mfa_enabled = false, mfa_secret = NULL WHERE user_id = ?")) {
                reset.setObject(1, target.id());
                reset.executeUpdate();
            }
            holder.commit();
        }

        Resp r = verify.get(30, TimeUnit.SECONDS);
        assertThat(r.status()).as("body " + r.body()).isEqualTo(409);
        assertThat(r.body().has("accessToken")).isFalse();
    }

    @Test
    @DisplayName("reset MFA i force-reset tego samego konta równolegle (wiersz zablokowany): oba czekają i kończą 204, bez 500")
    void concurrentResetAndForceResetDoNotDeadlock() throws Exception {
        UUID t = newTenant();
        Account adminA = account("ADMIN", t, false);
        Account adminB = account("ADMIN", t, false);
        Account target = account("AGENT", t, true);
        String tokenA = fullToken(adminA);
        String tokenB = fullToken(adminB);

        java.util.concurrent.CompletableFuture<Resp> reset;
        java.util.concurrent.CompletableFuture<Resp> force;
        try (java.sql.Connection holder = OWNER_POOL.getConnection()) {
            holder.setAutoCommit(false);
            try (java.sql.PreparedStatement lock = holder.prepareStatement(
                    "SELECT 1 FROM app_user WHERE user_id = ? FOR NO KEY UPDATE")) {
                lock.setObject(1, target.id());
                lock.executeQuery();
            }
            reset = java.util.concurrent.CompletableFuture.supplyAsync(() -> reset(tokenA, target.id()));
            force = java.util.concurrent.CompletableFuture.supplyAsync(() ->
                    call("POST", "/api/auth/force-reset/" + target.id(), tokenB, null));
            Thread.sleep(2000);
            assertThat(reset.isDone()).as("reset waits for the user row lock").isFalse();
            assertThat(force.isDone()).as("force-reset waits for the user row lock").isFalse();
            holder.commit();
        }

        assertThat(reset.get(30, TimeUnit.SECONDS).status()).isEqualTo(204);
        assertThat(force.get(30, TimeUnit.SECONDS).status()).isEqualTo(204);
        assertThat(dbMfaEnabled(target)).isFalse();
        assertThat(JDBC.queryForObject("SELECT password_reset_required FROM app_user WHERE user_id = ?",
                Boolean.class, target.id())).isTrue();
    }
}
