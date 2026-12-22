package com.contactcenter.security;

import com.contactcenter.app.ContactCenterApplication;
import com.contactcenter.support.ClickHouseTestContainer;
import com.contactcenter.support.PostgresTestDatabase;
import com.contactcenter.support.RabbitMqTestContainer;
import com.contactcenter.support.RedisTestContainer;
import com.zaxxer.hikari.HikariDataSource;
import com.contactcenter.infrastructure.persistence.TenantGuc;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-387 regression test. Whole application context, but the application DataSource connects as a restricted role
 * (LOGIN, NOSUPERUSER, NOBYPASSRLS, member of {@code app_user} from V012, not the table owner) with Hikari
 * {@code maximum-pool-size=1}; Flyway still runs as the owner {@code cc_test}. With one pooled connection every
 * request reuses the connection that earlier transactions have left with the tenant variable at {@code ''}.
 *
 * <p>Authentication (login, request with a token, refresh, STOMP CONNECT) must work for a tenant user and for a
 * SUPER_ADMIN, on a fresh and on a "poisoned" connection, and a tenant's users must stay invisible in another
 * tenant's context. Paths outside authentication are NOT covered (follow-ups, see
 * {@code documentation/tech/BE-387-diagnosis.md}).
 *
 * <p>Name ends in {@code Test}, so surefire runs it in {@code mvn test}/{@code mvn verify}.
 */
@SpringBootTest(classes = ContactCenterApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("prod")
@DisplayName("BE-387: uwierzytelnianie pod rola bez BYPASSRLS, pula 1 (HTTP + STOMP, pelny kontekst)")
class AppUserRlsRestrictedRoleIntegrationTest {

    private static final String PASSWORD = "Start-Pass-1";
    private static final String ROLE = "cc_be387";
    private static final HikariDataSource OWNER_POOL = PostgresTestDatabase.superuserPool(2);
    private static final JdbcTemplate JDBC = new JdbcTemplate(OWNER_POOL);
    private static final String ROLE_PASSWORD = PostgresTestDatabase.createRestrictedLoginRole(JDBC, ROLE);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void externalDependencies(DynamicPropertyRegistry registry) {
        registry.add("app.jwt.allow-repository-key", () -> "true");
        registry.add("spring.datasource.url", PostgresTestDatabase::jdbcUrl);
        // the application connects as the restricted role ...
        registry.add("spring.datasource.username", () -> ROLE);
        registry.add("spring.datasource.password", () -> ROLE_PASSWORD);
        // ... and Flyway as the owner (the role must not need DDL)
        registry.add("spring.flyway.user", () -> "cc_test");
        registry.add("spring.flyway.password", () -> "cc_test");
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "1");
        registry.add("spring.datasource.hikari.minimum-idle", () -> "1");
        registry.add("spring.datasource.hikari.connection-timeout", () -> "10000");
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
        registry.add("super-admin.email", () -> "be387-bootstrap@example.invalid");
        registry.add("super-admin.password", () -> "Be387-bootstrap-Pa55word!");
        registry.add("websocket.hmac.secret", () -> "be387-test-hmac-secret-0123456789abcdef");
        registry.add("websocket.session.control.environment", () -> "be387-test");
        registry.add("logging.file.name", () -> "target/be387-app.log");
    }

    @MockitoBean(name = "taskScheduler")
    private TaskScheduler taskScheduler;

    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private StringRedisTemplate redis;
    @Autowired private javax.sql.DataSource appDataSource;
    @LocalServerPort private int port;

    @AfterAll
    static void closeOwnerPool() {
        OWNER_POOL.close();
    }

    private record Account(UUID id, UUID tenantId, String email, String role) {
    }

    private Account account(String role) {
        UUID tenantId = "SUPER_ADMIN".equals(role) ? null
                : PostgresTestDatabase.insertTenant(JDBC, "Tenant BE-387 " + UUID.randomUUID());
        UUID id = UUID.randomUUID();
        String email = "be387-" + id + "@test.local";
        JDBC.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) VALUES (?, ?, ?, ?, ?)",
                id, tenantId, role, email, passwordEncoder.encode(PASSWORD));
        return new Account(id, tenantId, email, role);
    }

    private record Resp(int status, JsonNode body, String raw) {
        String text(String f) {
            return body.path(f).asText(null);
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
            return new Resp(r.statusCode(), node, r.body());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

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
                return code != null ? "ERROR code=" + code : "FAILED:" + e.getCause();
            }
        } finally {
            if (session != null) {
                session.disconnect();
            }
            scheduler.shutdown();
        }
    }

    /** Runs {@code work} on the single pooled connection of the application DataSource (autocommit off, commit after). */
    private <T> T onAppConnection(java.util.function.Function<java.sql.Connection, T> work) throws Exception {
        try (java.sql.Connection c = appDataSource.getConnection()) {
            c.setAutoCommit(false);
            try {
                T result = work.apply(c);
                c.commit();
                return result;
            } catch (RuntimeException e) {
                c.rollback();
                throw e;
            }
        }
    }

    private String appScalar(java.util.function.Function<java.sql.Connection, String> work) throws Exception {
        return onAppConnection(work);
    }

    private static String probe(java.sql.Connection c, String sql, Object... args) {
        try (java.sql.PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                ps.setObject(i + 1, args[i]);
            }
            try (java.sql.ResultSet rs = ps.executeQuery()) {
                return rs.next() ? String.valueOf(rs.getObject(1)) : "<no row>";
            }
        } catch (java.sql.SQLException e) {
            // the aborted transaction is rolled back by the caller
            return "SQLException state=" + e.getSQLState() + " msg=" + e.getMessage();
        }
    }


    private static final String TENANT_PATH = "/api/agent/me/active-contacts";
    private static final String SUPER_ADMIN_PATH = "/api/tenants";

    private Map<String, Object> loginBody(Account a) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("tenantId", a.tenantId() == null ? "" : a.tenantId().toString());
        body.put("email", a.email());
        body.put("password", PASSWORD);
        return body;
    }

    /** Login, two requests with the token, refresh, then a request with the NEW token and STOMP CONNECT. */
    private void assertAuthenticationFlow(Account a, String protectedPath) throws Exception {
        redis.delete(redis.keys("rate:login:*"));
        Resp login = call("POST", "/api/auth/login", null, loginBody(a));
        assertThat(login.status()).as("login of %s", a.role()).isEqualTo(200);
        String access = login.text("accessToken");
        String refresh = login.text("refreshToken");
        assertThat(access).isNotBlank();

        assertThat(call("GET", protectedPath, access, null).status()).as("request with token").isEqualTo(200);
        assertThat(call("GET", protectedPath, access, null).status()).as("request with token, again").isEqualTo(200);

        Resp refreshed = call("POST", "/api/auth/refresh", null, Map.of("refreshToken", refresh));
        assertThat(refreshed.status()).as("refresh").isEqualTo(200);
        String newAccess = refreshed.text("accessToken");
        assertThat(call("GET", protectedPath, newAccess, null).status()).as("request with refreshed token")
                .isEqualTo(200);
        assertThat(stompConnect(newAccess)).as("STOMP CONNECT").isEqualTo("CONNECTED");
    }

    /** Leaves the single pooled connection with the tenant variable at {@code ''} (what a committed tx leaves). */
    private void poisonPooledConnection(UUID tenantId) throws Exception {
        onAppConnection(c -> probe(c, "SELECT set_tenant_context(?::uuid)", tenantId.toString()));
        assertThat(appScalar(c -> probe(c,
                "SELECT '[' || coalesce(current_setting('app.current_tenant_id', true), '<NULL>') || ']'")))
                .as("tenant variable left on the pooled connection").isEqualTo("[]");
    }

    @Test
    @DisplayName("the application role really is NOSUPERUSER NOBYPASSRLS")
    void roleIsRestricted() {
        Map<String, Object> role = JDBC.queryForMap(
                "SELECT rolsuper, rolbypassrls FROM pg_roles WHERE rolname = ?", ROLE);
        assertThat(role.get("rolsuper")).isEqualTo(false);
        assertThat(role.get("rolbypassrls")).isEqualTo(false);
    }

    @Test
    @DisplayName("tenant user: login, request, refresh, STOMP on a fresh connection and again on a poisoned one")
    void tenantUserAuthenticationWorks() throws Exception {
        Account agent = account("AGENT");
        assertAuthenticationFlow(agent, TENANT_PATH);
        poisonPooledConnection(agent.tenantId());
        assertAuthenticationFlow(agent, TENANT_PATH);
        assertAuthenticationFlow(account("ADMIN"), TENANT_PATH);
    }

    @Test
    @DisplayName("SUPER_ADMIN: login, request, refresh, STOMP on a fresh connection and again on a poisoned one")
    void superAdminAuthenticationWorks() throws Exception {
        Account superAdmin = account("SUPER_ADMIN");
        assertAuthenticationFlow(superAdmin, SUPER_ADMIN_PATH);
        poisonPooledConnection(account("AGENT").tenantId());
        assertAuthenticationFlow(superAdmin, SUPER_ADMIN_PATH);
    }

    @Test
    @DisplayName("isolation: a tenant's user is invisible in another tenant's context and without context")
    void tenantIsolationHolds() throws Exception {
        Account userA = account("AGENT");
        Account userB = account("AGENT");
        Account superAdmin = account("SUPER_ADMIN");
        String count = "SELECT count(*) FROM app_user WHERE user_id = ?";

        assertThat(appScalar(c -> {
            probe(c, "SELECT set_tenant_context(?::uuid)", userB.tenantId().toString());
            return probe(c, count, userA.id());
        })).as("user of A in the context of B").isEqualTo("0");
        assertThat(appScalar(c -> {
            probe(c, "SELECT set_tenant_context(?::uuid)", userA.tenantId().toString());
            return probe(c, count, userA.id());
        })).as("user of A in the context of A").isEqualTo("1");
        assertThat(appScalar(c -> {
            probe(c, "SELECT set_tenant_context(?::uuid)", TenantGuc.NO_TENANT.toString());
            return probe(c, count, userA.id());
        })).as("user of A without a tenant (NIL context)").isEqualTo("0");

        // empty variable (pooled connection after a committed transaction): no error, tenant rows hidden,
        // SUPER_ADMIN rows visible (V167: NULLIF(..., '')), audit_log readable
        poisonPooledConnection(userA.tenantId());
        assertThat(appScalar(c -> probe(c, count, userA.id()))).as("tenant row, '' context").isEqualTo("0");
        assertThat(appScalar(c -> probe(c, count, superAdmin.id()))).as("SUPER_ADMIN row, '' context")
                .isEqualTo("1");
        assertThat(appScalar(c -> probe(c, "SELECT count(*) >= 0 FROM audit_log")))
                .as("audit_log, '' context").isEqualTo("true");
    }

    @Test
    @DisplayName("change-password and MFA setup work for a tenant user on a poisoned connection")
    void changePasswordAndMfaSetupWork() throws Exception {
        Account agent = account("AGENT");
        poisonPooledConnection(agent.tenantId());
        redis.delete(redis.keys("rate:login:*"));
        String access = call("POST", "/api/auth/login", null, loginBody(agent)).text("accessToken");
        assertThat(access).isNotBlank();

        Resp setup = call("GET", "/api/auth/mfa/setup", access, null);
        assertThat(setup.status()).as("mfa setup").isEqualTo(200);
        assertThat(setup.text("secret")).isNotBlank();

        poisonPooledConnection(agent.tenantId());
        Resp changed = call("POST", "/api/auth/change-password", access,
                Map.of("currentPassword", PASSWORD, "newPassword", "Changed-Pass-2"));
        assertThat(changed.status()).as("change-password").isEqualTo(200);
        assertThat(JDBC.queryForObject("SELECT password_reset_required FROM app_user WHERE user_id = ?",
                Boolean.class, agent.id())).isFalse();
    }
}
