package com.contactcenter.security;

import com.contactcenter.app.ContactCenterApplication;
import com.contactcenter.support.ClickHouseTestContainer;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-347: server-side enforcement of MFA and of a forced password change, end to end: the WHOLE application context
 * (profile {@code prod}, real PostgreSQL / Redis / RabbitMQ), real HTTP over a random port, a real
 * STOMP client. Every test drives login -> protected endpoint -> verify / change-password -> refresh the way the web
 * client does. Before BE-347 a login of an MFA / password-reset account returned a FULL token (nothing read the
 * {@code mfaVerified} claim), {@code /refresh} always returned {@code mfaVerified=false} without any flag, and
 * {@code mfa/verify} had no attempt limit - each test below fails on that code.
 *
 * <p>Accounts are created per test with random ids (the context and the containers are shared across the JVM). The
 * IP login limiter (5 / 15 min, every request here comes from 127.0.0.1) is cleared before each login.
 */
@SpringBootTest(classes = ContactCenterApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("prod")
@DisplayName("BE-347: egzekwowanie MFA i wymuszonej zmiany hasła (HTTP + STOMP, pełny kontekst)")
class MfaEnforcementE2ETest {

    private static final String PASSWORD = "Start-Pass-1";
    private static final String PROTECTED = "/api/agent/me/active-contacts";
    private static final String SUPER_ADMIN_PROTECTED = "/api/tenants";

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
        registry.add("super-admin.email", () -> "be347-bootstrap@example.invalid");
        registry.add("super-admin.password", () -> "Be347-bootstrap-Pa55word!");
        registry.add("websocket.hmac.secret", () -> "be347-test-hmac-secret-0123456789abcdef");
        registry.add("websocket.session.control.environment", () -> "be347-test");
        registry.add("logging.file.name", () -> "target/mfa-enforcement-e2e-test.log");
    }

    /** Scheduler stub, as in the full-context startup test: no job fires during the test. */
    @MockitoBean(name = "taskScheduler")
    private TaskScheduler taskScheduler;

    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private StringRedisTemplate redis;
    @Autowired private JwtService jwtService;
    @Autowired private ApplicationContext applicationContext;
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

    private record Account(UUID id, UUID tenantId, String email, String mfaSecret) {
    }

    private Account account(String role, boolean mfa, boolean passwordReset) {
        UUID tenantId = "SUPER_ADMIN".equals(role) ? null
                : PostgresTestDatabase.insertTenant(JDBC, "Tenant BE-347 " + UUID.randomUUID());
        UUID id = UUID.randomUUID();
        String email = "be347-" + id + "@test.local";
        String secret = mfa ? new DefaultSecretGenerator(32).generate().replace("=", "") : null;
        JDBC.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash, password_reset_required, "
                        + "mfa_enabled, mfa_secret) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                id, tenantId, role, email, passwordEncoder.encode(PASSWORD), passwordReset, mfa, secret);
        return new Account(id, tenantId, email, secret);
    }

    private Account agent(boolean mfa, boolean passwordReset) {
        return account("AGENT", mfa, passwordReset);
    }

    /** A 6-digit code valid now (current 30 s step). */
    private static String validCode(Account a) {
        try {
            return TOTP.generate(a.mfaSecret(), Math.floorDiv(System.currentTimeMillis() / 1000, 30));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** A 6-digit code that is NOT valid in the accepted window (t-1, t, t+1). */
    private static String wrongCode(Account a) {
        long step = Math.floorDiv(System.currentTimeMillis() / 1000, 30);
        try {
            Set<String> valid = Set.of(TOTP.generate(a.mfaSecret(), step - 1), TOTP.generate(a.mfaSecret(), step),
                    TOTP.generate(a.mfaSecret(), step + 1));
            for (int i = 0; i < 1000; i++) {
                String candidate = String.format("%06d", 100000 + i);
                if (!valid.contains(candidate)) {
                    return candidate;
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        throw new IllegalStateException("no wrong code");
    }

    // ------------------------------------------------------------------ HTTP / STOMP helpers

    private record Resp(int status, String contentType, String retryAfter, JsonNode body) {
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
                    r.headers().firstValue("Retry-After").orElse(null), node);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Resp login(Account a) {
        // the IP limiter is shared by the whole class (one client IP)
        redis.delete(redis.keys("rate:login:*"));
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("tenantId", a.tenantId() == null ? "" : a.tenantId().toString());
        body.put("email", a.email());
        body.put("password", PASSWORD);
        Resp r = call("POST", "/api/auth/login", null, body);
        assertThat(r.status()).as("login " + r.body()).isEqualTo(200);
        return r;
    }

    private Resp verify(String bearer, String code) {
        return call("POST", "/api/auth/mfa/verify", bearer, java.util.Map.of("code", code));
    }

    private Resp refresh(String refreshToken) {
        return call("POST", "/api/auth/refresh", null, java.util.Map.of("refreshToken", refreshToken));
    }

    private Resp changePassword(String bearer, String current, String next) {
        return call("POST", "/api/auth/change-password", bearer,
                java.util.Map.of("currentPassword", current, "newPassword", next));
    }

    private Resp logout(String bearer, String refreshToken) {
        return call("POST", "/api/auth/logout", bearer, java.util.Map.of("refreshToken", refreshToken));
    }

    private Resp protectedCall(String bearer) {
        return call("GET", PROTECTED, bearer, null);
    }

    private void assertPending(Resp r, String code) {
        assertThat(r.status()).as("body " + r.body()).isEqualTo(403);
        assertThat(r.contentType()).startsWith("application/problem+json");
        assertThat(r.code()).isEqualTo(code);
    }

    private void assertFull(Resp r) {
        assertThat(r.status()).as("body " + r.body()).isEqualTo(200);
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

    // ------------------------------------------------------------------ regression: no MFA, no reset

    @Test
    @DisplayName("konto bez MFA i bez wymuszonej zmiany hasła: brak zmian (token bez claimu pending, endpoint, STOMP, refresh)")
    void plainAccountIsUnaffected() throws Exception {
        Account a = agent(false, false);
        Resp login = login(a);

        assertThat(login.flag("mfaRequired")).isFalse();
        assertThat(login.flag("passwordResetRequired")).isFalse();
        assertThat(claims(login.text("accessToken")).has("pending")).isFalse();
        assertFull(protectedCall(login.text("accessToken")));
        assertThat(stompConnect(login.text("accessToken"))).isEqualTo("CONNECTED");

        Resp refreshed = refresh(login.text("refreshToken"));
        assertThat(refreshed.status()).isEqualTo(200);
        assertThat(refreshed.flag("mfaRequired")).isFalse();
        assertThat(refreshed.flag("passwordResetRequired")).isFalse();
        assertThat(claims(refreshed.text("accessToken")).has("pending")).isFalse();
        assertFull(protectedCall(refreshed.text("accessToken")));
    }

    @Test
    @DisplayName("token sprzed wdrożenia (bez claimu pending) konta z MFA działa do wygaśnięcia: okno wdrożenia")
    void tokenIssuedBeforeDeployWithoutPendingClaimIsAcceptedUntilItExpires() {
        Account a = agent(true, false);
        com.contactcenter.domain.user.AppUser user = com.contactcenter.domain.user.AppUser.builder().id(a.id())
                .tenantId(a.tenantId()).email(a.email()).role(com.contactcenter.domain.user.AppUser.UserRole.AGENT)
                .build();
        String legacy = jwtService.issueAccessToken(user, "T", false, UUID.randomUUID());
        assertThat(claims(legacy).has("pending")).isFalse();
        assertFull(protectedCall(legacy));
    }

    // ------------------------------------------------------------------ BE-375: encrypted TOTP seed

    private static String storedSecret(UUID userId) {
        return JDBC.queryForObject("SELECT mfa_secret FROM app_user WHERE user_id = ?", String.class, userId);
    }

    @Test
    @DisplayName("BE-375: ziarno zapisane przed szyfrowaniem -> po backfillu w bazie szyfrogram, login + TOTP działają")
    void seedStoredBeforeEncryptionStillVerifiesAfterBackfill() {
        Account a = agent(true, false);
        assertThat(storedSecret(a.id())).isEqualTo(a.mfaSecret());

        ReflectionTestUtils.invokeMethod(applicationContext.getBean("mfaSecretEncryptionBackfill"),
                "encryptLegacySecrets");

        assertThat(storedSecret(a.id())).hasSizeGreaterThan(32).doesNotContain(a.mfaSecret());
        Resp verified = verify(login(a).text("accessToken"), validCode(a));
        assertFull(verified);
        assertFull(protectedCall(verified.text("accessToken")));
    }

    @Test
    @DisplayName("BE-375: nowy mfa/setup zapisuje szyfrogram, a kod z ziarna z odpowiedzi przechodzi weryfikację")
    void newMfaSetupStoresCiphertext() {
        Account a = agent(false, false);
        String bearer = login(a).text("accessToken");

        Resp setup = call("GET", "/api/auth/mfa/setup", bearer, null);
        assertFull(setup);
        String seed = setup.text("secret");

        assertThat(storedSecret(a.id())).hasSizeGreaterThan(32).doesNotContain(seed);
        assertFull(verify(bearer, validCode(new Account(a.id(), a.tenantId(), a.email(), seed))));
    }

    // ------------------------------------------------------------------ MFA

    @Test
    @DisplayName("MFA: login -> token pending: endpoint 403 MFA_REQUIRED, mfa/setup 403, STOMP AUTH_INCOMPLETE")
    void mfaLoginGivesPendingTokenThatOpensNothing() throws Exception {
        Account a = agent(true, false);
        Resp login = login(a);
        String access = login.text("accessToken");

        assertThat(login.flag("mfaRequired")).isTrue();
        assertThat(claims(access).path("pending").asText()).isEqualTo("MFA");
        assertPending(protectedCall(access), "MFA_REQUIRED");
        assertPending(call("GET", "/api/auth/mfa/setup", access, null), "MFA_REQUIRED");
        assertPending(call("POST", "/api/auth/logout-all", access, null), "MFA_REQUIRED");
        assertThat(stompConnect(access)).isEqualTo("AUTH_INCOMPLETE");
    }

    @Test
    @DisplayName("MFA: poprawny kod -> pełny token; endpoint i STOMP działają; kolejne refresh zachowują weryfikację (rotacja)")
    void verifyUnlocksAndRotationKeepsVerification() throws Exception {
        Account a = agent(true, false);
        Resp login = login(a);

        Resp verified = verify(login.text("accessToken"), validCode(a));
        assertThat(verified.status()).as("verify " + verified.body()).isEqualTo(200);
        String full = verified.text("accessToken");
        assertThat(claims(full).has("pending")).isFalse();
        assertThat(verified.body().has("passwordResetRequired")).as("absent on a full token").isFalse();
        assertThat(claims(full).path("mfaVerified").asBoolean()).isTrue();
        assertFull(protectedCall(full));
        assertThat(stompConnect(full)).isEqualTo("CONNECTED");

        // the refresh token from the login is now good for a full token, and so is every later rotation
        Resp r1 = refresh(login.text("refreshToken"));
        assertThat(r1.status()).isEqualTo(200);
        assertThat(r1.flag("mfaRequired")).isFalse();
        assertThat(claims(r1.text("accessToken")).has("pending")).isFalse();
        assertFull(protectedCall(r1.text("accessToken")));
        Resp r2 = refresh(r1.text("refreshToken"));
        assertThat(r2.flag("mfaRequired")).isFalse();
        assertFull(protectedCall(r2.text("accessToken")));
        assertThat(JDBC.queryForObject("SELECT COUNT(*) FROM refresh_token WHERE user_id = ? AND mfa_verified = false",
                Integer.class, a.id())).isZero();
    }

    @Test
    @DisplayName("MFA: refresh rodziny bez TOTP daje token pending i mfaRequired=true (nie pełny token)")
    void refreshOfUnverifiedFamilyGivesPendingToken() {
        Account a = agent(true, false);
        Resp login = login(a);

        Resp refreshed = refresh(login.text("refreshToken"));
        assertThat(refreshed.status()).isEqualTo(200);
        assertThat(refreshed.flag("mfaRequired")).isTrue();
        assertThat(refreshed.flag("passwordResetRequired")).isFalse();
        assertThat(claims(refreshed.text("accessToken")).path("pending").asText()).isEqualTo("MFA");
        assertPending(protectedCall(refreshed.text("accessToken")), "MFA_REQUIRED");
        // the rotated row did not become verified by itself
        assertThat(JDBC.queryForObject("SELECT COUNT(*) FROM refresh_token WHERE user_id = ? AND mfa_verified = true",
                Integer.class, a.id())).isZero();
    }

    @Test
    @DisplayName("MFA: błędny kod -> 401, a token pending nadal nic nie otwiera")
    void wrongCodeKeepsTheLoginPending() {
        Account a = agent(true, false);
        Resp login = login(a);

        assertThat(verify(login.text("accessToken"), wrongCode(a)).status()).isEqualTo(401);
        assertPending(protectedCall(login.text("accessToken")), "MFA_REQUIRED");
    }

    // ------------------------------------------------------------------ forced password change

    @Test
    @DisplayName("wymuszona zmiana hasła: token pending tylko na change-password i logout; refresh też daje pending")
    void passwordResetLoginGivesPendingTokenUntilChange() throws Exception {
        Account a = agent(false, true);
        Resp login = login(a);
        String access = login.text("accessToken");

        assertThat(login.flag("passwordResetRequired")).isTrue();
        assertThat(claims(access).path("pending").asText()).isEqualTo("PASSWORD_CHANGE");
        assertPending(protectedCall(access), "PASSWORD_CHANGE_REQUIRED");
        assertPending(call("GET", "/api/auth/mfa/setup", access, null), "PASSWORD_CHANGE_REQUIRED");
        assertPending(verify(access, "123456"), "PASSWORD_CHANGE_REQUIRED");
        assertThat(stompConnect(access)).isEqualTo("AUTH_INCOMPLETE");

        Resp refreshed = refresh(login.text("refreshToken"));
        assertThat(refreshed.flag("passwordResetRequired")).isTrue();
        assertPending(protectedCall(refreshed.text("accessToken")), "PASSWORD_CHANGE_REQUIRED");

        Resp changed = changePassword(refreshed.text("accessToken"), PASSWORD, "Brand-New-Pass-2");
        assertThat(changed.status()).as("change " + changed.body()).isEqualTo(200);
        assertThat(changed.flag("mfaRequired")).isFalse();
        assertThat(changed.flag("passwordResetRequired")).isFalse();
        assertThat(claims(changed.text("accessToken")).has("pending")).isFalse();
        assertFull(protectedCall(changed.text("accessToken")));
        assertThat(stompConnect(changed.text("accessToken"))).isEqualTo("CONNECTED");
    }

    @Test
    @DisplayName("MFA + wymuszona zmiana hasła: najpierw hasło (verify odmowa), potem change-password zwraca mfaRequired=true, potem TOTP")
    void passwordChangeComesBeforeMfa() {
        Account a = agent(true, true);
        Resp login = login(a);

        assertThat(login.flag("passwordResetRequired")).isTrue();
        assertThat(login.flag("mfaRequired")).isFalse();
        assertPending(verify(login.text("accessToken"), validCode(a)), "PASSWORD_CHANGE_REQUIRED");

        Resp changed = changePassword(login.text("accessToken"), PASSWORD, "Brand-New-Pass-2");
        assertThat(changed.status()).as("change " + changed.body()).isEqualTo(200);
        assertThat(changed.flag("mfaRequired")).isTrue();
        assertThat(claims(changed.text("accessToken")).path("pending").asText()).isEqualTo("MFA");
        assertPending(protectedCall(changed.text("accessToken")), "MFA_REQUIRED");
        // the new refresh token keeps asking for the code too
        assertThat(refresh(changed.text("refreshToken")).flag("mfaRequired")).isTrue();

        Resp verified = verify(changed.text("accessToken"), validCode(a));
        assertThat(verified.status()).as("verify " + verified.body()).isEqualTo(200);
        assertFull(protectedCall(verified.text("accessToken")));
    }

    @Test
    @DisplayName("verify przy wciąż wymaganej zmianie hasła nie daje pełnego tokenu")
    void verifyWithPasswordChangeStillPendingIsNotAFullToken() {
        Account a = agent(true, false);
        Resp login = login(a);
        // an administrator forces a password change after this login started
        JDBC.update("UPDATE app_user SET password_reset_required = true WHERE user_id = ?", a.id());

        Resp verified = verify(login.text("accessToken"), validCode(a));
        assertThat(verified.status()).as("verify " + verified.body()).isEqualTo(200);
        assertThat(claims(verified.text("accessToken")).path("pending").asText()).isEqualTo("PASSWORD_CHANGE");
        assertThat(verified.flag("passwordResetRequired")).as("flag for the client").isTrue();
        assertPending(protectedCall(verified.text("accessToken")), "PASSWORD_CHANGE_REQUIRED");
    }

    @Test
    @DisplayName("change-password w zweryfikowanej sesji MFA nie żąda drugiego kodu; refresh nowej pary też nie")
    void changePasswordInVerifiedSessionKeepsVerification() {
        Account a = agent(true, false);
        Resp login = login(a);
        Resp verified = verify(login.text("accessToken"), validCode(a));
        assertThat(verified.status()).isEqualTo(200);

        Resp changed = changePassword(verified.text("accessToken"), PASSWORD, "Brand-New-Pass-2");
        assertThat(changed.status()).as("change " + changed.body()).isEqualTo(200);
        assertThat(changed.flag("mfaRequired")).isFalse();
        assertThat(claims(changed.text("accessToken")).has("pending")).isFalse();
        assertFull(protectedCall(changed.text("accessToken")));

        Resp refreshed = refresh(changed.text("refreshToken"));
        assertThat(refreshed.flag("mfaRequired")).isFalse();
        assertFull(protectedCall(refreshed.text("accessToken")));
    }

    @Test
    @DisplayName("change-password nie jest dozwolone dla tokenu pending MFA (nie obchodzi kodu)")
    void changePasswordIsRefusedForMfaPendingToken() {
        Account a = agent(true, false);
        Resp login = login(a);

        assertPending(changePassword(login.text("accessToken"), PASSWORD, "Brand-New-Pass-2"), "MFA_REQUIRED");
    }

    // ------------------------------------------------------------------ attempt limit

    @Test
    @DisplayName("limit prób TOTP: po 5 błędnych kodach 429 z Retry-After, także dla poprawnego kodu")
    void sixthAttemptIsRateLimited() {
        Account a = agent(true, false);
        Resp login = login(a);
        String access = login.text("accessToken");

        for (int i = 0; i < 5; i++) {
            assertThat(verify(access, wrongCode(a)).status()).as("attempt " + (i + 1)).isEqualTo(401);
        }
        Resp limited = verify(access, wrongCode(a));
        assertThat(limited.status()).isEqualTo(429);
        assertThat(Long.parseLong(limited.retryAfter())).as("real remaining window").isBetween(800L, 900L);
        assertThat(limited.contentType()).startsWith("application/problem+json");
        assertThat(verify(access, validCode(a)).status()).as("a correct code does not bypass the limit").isEqualTo(429);
        assertPending(protectedCall(access), "MFA_REQUIRED");
    }

    @Test
    @DisplayName("limit prób TOTP: poprawny kod zeruje licznik")
    void correctCodeResetsTheCounter() {
        Account a = agent(true, false);
        Resp login = login(a);

        for (int i = 0; i < 4; i++) {
            assertThat(verify(login.text("accessToken"), wrongCode(a)).status()).isEqualTo(401);
        }
        Resp verified = verify(login.text("accessToken"), validCode(a));
        assertThat(verified.status()).isEqualTo(200);
        String full = verified.text("accessToken");

        // a fresh budget of 5: with the counter NOT reset the 2nd wrong code here would already be the 6th attempt
        for (int i = 0; i < 5; i++) {
            assertThat(verify(full, wrongCode(a)).status()).as("after reset, attempt " + (i + 1)).isEqualTo(401);
        }
        assertThat(verify(full, wrongCode(a)).status()).isEqualTo(429);
    }

    // ------------------------------------------------------------------ logout of a pending session

    @Test
    @DisplayName("logout sesji pending: unieważnia rodzinę i token, ale nie zmienia statusu agenta")
    void logoutOfPendingSessionDoesNotTouchAgentStatus() {
        Account pendingAgent = agent(true, false);
        JDBC.update("UPDATE app_user SET status = 'AVAILABLE' WHERE user_id = ?", pendingAgent.id());
        Resp login = login(pendingAgent);

        Resp out = logout(login.text("accessToken"), login.text("refreshToken"));
        assertThat(out.status()).as("logout " + out.body()).isEqualTo(204);

        assertThat(JDBC.queryForObject("SELECT status FROM app_user WHERE user_id = ?", String.class,
                pendingAgent.id())).as("the login never completed").isEqualTo("AVAILABLE");
        assertThat(refresh(login.text("refreshToken")).status()).as("family revoked").isEqualTo(401);
        assertThat(protectedCall(login.text("accessToken")).status()).as("token blacklisted").isEqualTo(401);
    }

    @Test
    @DisplayName("logout tokenem pending nie zużywa znacznika oczekującego logowania użytkownika")
    void logoutOfPendingSessionKeepsThePendingLoginMarker() {
        Account a = agent(true, false);
        Resp login = login(a);
        String key = "auth:login-pending:" + a.id();
        assertThat(redis.hasKey(key)).as("marker set by the login").isTrue();

        assertThat(logout(login.text("accessToken"), login.text("refreshToken")).status()).isEqualTo(204);

        assertThat(redis.hasKey(key)).as("not consumed by a pending-token logout").isTrue();
    }

    @Test
    @DisplayName("kontrola: logout zwykłej (zweryfikowanej) sesji agenta nadal ustawia status OFFLINE")
    void logoutOfFullSessionStillSetsAgentOffline() {
        Account a = agent(false, false);
        JDBC.update("UPDATE app_user SET status = 'AVAILABLE' WHERE user_id = ?", a.id());
        Resp login = login(a);

        assertThat(logout(login.text("accessToken"), login.text("refreshToken")).status()).isEqualTo(204);

        assertThat(JDBC.queryForObject("SELECT status FROM app_user WHERE user_id = ?", String.class, a.id()))
                .isEqualTo("OFFLINE");
    }

    // ------------------------------------------------------------------ SUPER_ADMIN

    @Test
    @DisplayName("SUPER_ADMIN z MFA podlega tym samym regułom; bez MFA bez zmian")
    void superAdminFollowsTheSameRules() {
        Account withMfa = account("SUPER_ADMIN", true, false);
        Resp login = login(withMfa);
        assertThat(login.flag("mfaRequired")).isTrue();
        assertPending(call("GET", SUPER_ADMIN_PROTECTED, login.text("accessToken"), null), "MFA_REQUIRED");
        Resp verified = verify(login.text("accessToken"), validCode(withMfa));
        assertThat(verified.status()).as("verify " + verified.body()).isEqualTo(200);
        assertThat(call("GET", SUPER_ADMIN_PROTECTED, verified.text("accessToken"), null).status()).isEqualTo(200);

        Account plain = account("SUPER_ADMIN", false, false);
        Resp plainLogin = login(plain);
        assertThat(claims(plainLogin.text("accessToken")).has("pending")).isFalse();
        assertThat(call("GET", SUPER_ADMIN_PROTECTED, plainLogin.text("accessToken"), null).status()).isEqualTo(200);
    }
}
