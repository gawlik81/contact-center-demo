package com.contactcenter.domain.voicebot.elevenlabs;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.AppenderBase;
import com.contactcenter.app.ContactCenterApplication;
import com.contactcenter.domain.telephony.TwilioTelephonyAdapter;
import com.contactcenter.domain.user.AppUser;
import com.contactcenter.domain.user.AppUser.UserRole;
import com.contactcenter.domain.voicebot.VoicebotConfigProvider;
import com.contactcenter.domain.voicebot.VoicebotPlatformProperties;
import com.contactcenter.domain.voicebot.VoicebotSlotService;
import com.contactcenter.infrastructure.config.SuperAdminBootstrapRunner;
import com.contactcenter.infrastructure.persistence.converter.EncryptedStringConverter;
import com.contactcenter.security.JwtService;
import com.contactcenter.support.ClickHouseTestContainer;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.contactcenter.support.RabbitMqTestContainer;
import com.contactcenter.support.RedisTestContainer;
import com.contactcenter.support.TcpForwarder;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.zaxxer.hikari.HikariDataSource;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * BE-332: cross-cutting scenarios of EPIC-35 on the full application context (profile prod, real security filters,
 * PostgreSQL with Flyway and a role subject to RLS, Redis, RabbitMQ) with TWO tenants that differ in agent, API key,
 * secrets and limit. The legacy PoC bridge is OFF: only the per-tenant configuration and routes are used.
 *
 * <p>Replaced: ElevenLabs by a loopback HTTP server that rejects a key which does not belong to the agent, and the
 * Twilio REST operations of the adapter by stubs. Nothing leaves the machine.
 *
 * <p>Voicebot paths (voice webhook, tool, post-call, stream end) run under the RLS role. The admin REST API and the
 * audit consumer need the BYPASSRLS role of the deployment (see ElevenLabsPocFlowE2ETest), switched around them.
 * Redis is reached through a {@link TcpForwarder} so that one test can take it away from this application only.
 *
 * <p>Not repeated here (covered elsewhere): Lua atomicity, ceiling/TTL semantics on a controlled clock
 * (VoicebotSlotServiceIntegrationTest), stream-end of tenant B with a CallSid of A (ElevenLabsPocFlowE2ETest,
 * ElevenLabsTwoTenantsFlowTest), RLS of the configuration table (TenantVoicebotConfigRepositoryIntegrationTest,
 * RlsValidationServiceIntegrationTest), public paths (PublicPathsSecurityConsistencyMvcTest).
 */
@ExtendWith(VoicebotMultiTenantIsolationE2ETest.StopFakesAfterContext.class)
@SpringBootTest(classes = ContactCenterApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("prod")
@Tag("startup")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("BE-332: dwa tenanty - izolacja, sekrety, limity, awarie (E2E)")
class VoicebotMultiTenantIsolationE2ETest {

    private static final String APP_ROLE = "cc_be332_app";
    private static final String PUBLIC_BASE_URL = "https://cc.test.invalid";
    private static final String TWILIO_AUTH_TOKEN = "00000000000000000000000000000000";
    private static final String CALLER = "+48600000332";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern REDIRECT = Pattern.compile("<Redirect method=\"POST\">([^<]+)</Redirect>");

    private static final Tenant A = new Tenant("A", "+48320000332");
    private static final Tenant B = new Tenant("B", "+48320000333");

    private static final String APP_ROLE_PASSWORD;
    private static final Provider ELEVENLABS = new Provider();
    private static TcpForwarder redisLink;
    private static int redisPort;
    private static HikariDataSource superPool;
    private static JdbcTemplate db;

    static {
        try (HikariDataSource superuser = PostgresTestDatabase.superuserPool(1)) {
            APP_ROLE_PASSWORD = PostgresTestDatabase.createRestrictedLoginRole(new JdbcTemplate(superuser), APP_ROLE);
        }
        try {
            redisLink = new TcpForwarder(0, RedisTestContainer.host(), RedisTestContainer.port());
            redisPort = redisLink.port();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Fixed identity and credentials of a test tenant; the secrets are distinctive so that a search can find them. */
    private static final class Tenant {
        final UUID id = UUID.randomUUID();
        final UUID admin = UUID.randomUUID();
        final UUID queue = UUID.randomUUID();
        final String name;
        final String number;
        final String agentId;
        final String apiKey;
        final String webhookSecret;
        final String toolSecret;

        Tenant(String name, String number) {
            this.name = name;
            this.number = number;
            String random = UUID.randomUUID().toString().replace("-", "");
            this.agentId = "agent_be332_" + name;
            this.apiKey = "be332key" + name + random;
            this.webhookSecret = "wsec_be332" + name + random;
            this.toolSecret = "be332tool" + name + random;
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        // BE-385: the test signs with the repository key pair; prod refuses it unless explicitly allowed
        registry.add("app.jwt.allow-repository-key", () -> "true");
        registry.add("spring.datasource.url", PostgresTestDatabase::jdbcUrl);
        registry.add("spring.datasource.username", () -> APP_ROLE);
        registry.add("spring.datasource.password", () -> APP_ROLE_PASSWORD);
        registry.add("spring.flyway.user", () -> "cc_test");
        registry.add("spring.flyway.password", () -> "cc_test");
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "12");
        registry.add("spring.datasource.hikari.minimum-idle", () -> "1");
        registry.add("spring.datasource.clickhouse.url", ClickHouseTestContainer::jdbcUrl);
        registry.add("spring.data.redis.host", () -> "127.0.0.1");
        registry.add("spring.data.redis.port", () -> redisPort);
        registry.add("spring.data.redis.password", () -> "");
        registry.add("spring.rabbitmq.host", RabbitMqTestContainer::host);
        registry.add("spring.rabbitmq.port", RabbitMqTestContainer::amqpPort);
        registry.add("spring.rabbitmq.username", RabbitMqTestContainer::username);
        registry.add("spring.rabbitmq.password", RabbitMqTestContainer::password);
        registry.add("s3.endpoint", () -> "http://localhost:1");
        registry.add("twilio.account-sid", () -> "AC00000000000000000000000000000000");
        registry.add("twilio.auth-token", () -> TWILIO_AUTH_TOKEN);
        registry.add("twilio.phone-number", () -> "+48000000000");
        registry.add("twilio.api-key-sid", () -> "SK00000000000000000000000000000000");
        registry.add("twilio.api-key-secret", () -> "fake-secret");
        registry.add("twilio.twiml-app-sid", () -> "AP00000000000000000000000000000000");
        registry.add("twilio.recording-enabled", () -> "false");
        registry.add("twilio.status-callback-url", () -> "");
        registry.add("super-admin.email", () -> "be227-startup-test@example.invalid");
        registry.add("super-admin.password", () -> "Be227-startup-Test-Pa55word!");
        registry.add("websocket.hmac.secret", () -> "startup-test-hmac-secret-0123456789abcdef");
        registry.add("websocket.session.control.environment", () -> "be332-test");
        registry.add("logging.file.name", () -> "target/voicebot-multi-tenant-e2e.log");
        registry.add("app.base-url", () -> PUBLIC_BASE_URL);
        registry.add("app.encryption.secret", () -> JpaTestContext.TEST_ENCRYPTION_SECRET);
        registry.add("elevenlabs.poc.enabled", () -> "false");
        registry.add("voicebot.platform.base-urls.US", ELEVENLABS::url);
    }

    /**
     * Not under test here. It queries app_user without a tenant: under this restricted role, on a connection that
     * startup code has used for a tenant of the shared database, that fails and depends on the order of test classes.
     */
    @MockitoBean
    private SuperAdminBootstrapRunner superAdminBootstrap;
    @MockitoBean(name = "taskScheduler")
    private TaskScheduler taskScheduler;
    @MockitoSpyBean
    private TwilioTelephonyAdapter twilio;
    @Autowired
    private VoicebotSlotService slots;
    @Autowired
    private VoicebotConfigProvider configProvider;
    @Autowired
    private VoicebotPlatformProperties platform;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private JwtService jwtService;
    @Autowired
    @Qualifier("dataSource")
    private DataSource dataSource;
    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();
    /** Every HTTP answer of the application seen by the running test (body and headers). */
    private final List<String> responses = new CopyOnWriteArrayList<>();

    @BeforeAll
    static void seed() {
        superPool = PostgresTestDatabase.superuserPool(2);
        db = new JdbcTemplate(superPool);
        seedTenant(A);
        seedTenant(B);
    }

    private static void seedTenant(Tenant t) {
        db.update("INSERT INTO tenant (tenant_id, name) VALUES (?, ?)", t.id, "Tenant BE-332 " + t.name + " " + t.id);
        db.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) VALUES (?, ?, 'ADMIN', ?, ?)",
                t.admin, t.id, "admin-" + t.id + "@be332.invalid", "x".repeat(60));
        db.update("INSERT INTO queue (queue_id, tenant_id, name) VALUES (?, ?, 'Kolejka BE-332')", t.queue, t.id);
        UUID tree = UUID.randomUUID();
        db.update("INSERT INTO ivr_tree (ivr_id, tenant_id, name, definition, is_active) "
                  + "VALUES (?, ?, 'Voicebot BE-332', ?::jsonb, TRUE)", tree, t.id,
                """
                {"entry_node_id":"bot","nodes":[{"node_id":"bot","type":"VOICEBOT","prompt":"Dzien dobry",
                 "queue_id":"%s"}]}""".formatted(t.queue));
        UUID phone = UUID.randomUUID();
        db.update("INSERT INTO phone_number (phone_number_id, tenant_id, number) VALUES (?, ?, ?)",
                phone, t.id, t.number);
        db.update("INSERT INTO phone_routing_rule (tenant_id, phone_number_id, ivr_tree_id, days_of_week, "
                  + "time_start, time_end) VALUES (?, ?, ?, '{1,2,3,4,5,6,7}', '00:00', '23:59:59.999999')",
                t.id, phone, tree);
    }

    /**
     * Stops what the application talks to only AFTER its context is closed. Registered before {@code @SpringBootTest}
     * on purpose: JUnit calls the {@code afterAll} callbacks in reverse order, so this one runs after Spring has closed
     * the context ({@code @DirtiesContext}). An {@code @AfterAll} method would run before it.
     */
    static class StopFakesAfterContext implements AfterAllCallback {
        @Override
        public void afterAll(ExtensionContext context) throws IOException {
            superPool.close();
            ELEVENLABS.stop();
            redisLink.close();
        }
    }

    @BeforeEach
    void setUp() {
        ELEVENLABS.reset();
        platform.setGlobalMaxConcurrentCalls(null);
        resetRedisState();
        for (Tenant t : List.of(A, B)) {
            configure(t, null);
        }
        doNothing().when(twilio).redirectCall(any(), anyString(), anyString());
        doReturn(true).when(twilio).isCallLive(any(), anyString());
        doReturn(false).when(twilio).hasActiveConference(any(), anyString());
    }

    @AfterEach
    void cleanUp() {
        platform.setGlobalMaxConcurrentCalls(null);
        resetRedisState();
        setBypassRls("NOBYPASSRLS");
        for (Tenant t : List.of(A, B)) {
            db.update("DELETE FROM contact_transcription WHERE tenant_id = ?", t.id);
            db.update("DELETE FROM contact_event WHERE tenant_id = ?", t.id);
            db.update("DELETE FROM contact WHERE tenant_id = ?", t.id);
        }
    }

    // =========================================================================
    // Limits of two tenants and the platform ceiling, under concurrency
    // =========================================================================

    @Test
    @DisplayName("rownolegle rozmowy obu tenantow, limity 1 i 2: przyjete dokladnie 1 i 2, reszta w kolejce wlasnego tenanta")
    void parallelCallsRespectEachTenantsLimit() throws Exception {
        configure(A, 1);
        configure(B, 2);

        List<Call> calls = ringInParallel(List.of(A, A, A, B, B, B, B));

        assertThat(withBot(calls, A)).hasSize(1);
        assertThat(withBot(calls, B)).hasSize(2);
        assertThat(ELEVENLABS.registrations).hasSize(3);
        assertThat(ELEVENLABS.rejectedKeys).as("each agent was called with its own tenant's key").isEmpty();
        assertThat(slots.activeCount(A.id)).hasValue(1);
        assertThat(slots.activeCount(B.id)).hasValue(2);
        assertThat(slots.activeCountGlobal()).hasValue(3);
        for (Call call : calls) {
            Tenant other = call.tenant == A ? B : A;
            assertThat(call.twiml).doesNotContain(other.id.toString(), other.queue.toString());
            assertThat(tenantOfContact(call.contactId())).isEqualTo(call.tenant.id);
            if (!call.hasBot()) {
                assertThat(status(call.contactId())).isEqualTo("QUEUED");
                assertThat(queueOfContact(call.contactId())).isEqualTo(call.tenant.queue);
                assertThat(voicebotMetadata(call.contactId())).contains("\"CAPACITY\"");
            }
        }
        // the refused calls are counted for their own tenant only: 2 of A and 2 of B
        assertThat(slots.skippedCalls(A.id).orElseThrow().today()).isEqualTo(2);
        assertThat(slots.skippedCalls(B.id).orElseThrow().today()).isEqualTo(2);
    }

    @Test
    @DisplayName("sufit globalny 2 przy limitach 5 i 5: z 8 rownoleglych przyjete sa 2, trzecia rozmowa odrzucona")
    void globalCeilingBlocksTheThirdCallDespiteTenantLimits() throws Exception {
        configure(A, 5);
        configure(B, 5);
        platform.setGlobalMaxConcurrentCalls(2);

        List<Call> calls = ringInParallel(List.of(A, B, A, B, A, B, A, B));

        assertThat(calls).filteredOn(Call::hasBot).hasSize(2);
        assertThat(ELEVENLABS.registrations).hasSize(2);
        assertThat(slots.activeCountGlobal()).hasValue(2);
        assertThat(calls).filteredOn(c -> !c.hasBot()).allSatisfy(c -> {
            assertThat(status(c.contactId())).isEqualTo("QUEUED");
            assertThat(voicebotMetadata(c.contactId())).contains("\"CAPACITY\"");
        });
    }

    @Test
    @DisplayName("limit obnizony z 2 do 1 przy 2 aktywnych: rozmowy trwaja, nowa odrzucona az licznik spadnie ponizej 1")
    void limitLoweredBelowTheNumberOfActiveCalls() {
        configure(B, 2);
        Call first = ring(B);
        Call second = ring(B);
        assertThat(slots.activeCount(B.id)).hasValue(2);

        changeStoredConfig(B, true, 1);

        assertThat(ring(B).hasBot()).isFalse();
        assertThat(slots.activeCount(B.id)).as("calls in progress keep their slots").hasValue(2);
        assertThat(ring(A).hasBot()).as("tenant A is not affected").isTrue();
        assertThat(escalate(B, first.token, B.toolSecret)).isEqualTo("transferred");
        assertThat(ring(B).hasBot()).as("1 active = the new limit").isFalse();
        assertThat(escalate(B, second.token, B.toolSecret)).isEqualTo("transferred");
        assertThat(ring(B).hasBot()).isTrue();
    }

    // =========================================================================
    // Configuration changes while calls are in progress
    // =========================================================================

    @Test
    @DisplayName("rotacja tool secret w trakcie rozmow: stary dziala w oknie przejsciowym, po uniewaznieniu tylko nowy; B bez zmian")
    void toolSecretRotatedDuringCalls() {
        Call one = ring(A);
        Call two = ring(A);
        Call three = ring(A);
        Call other = ring(B);

        JsonNode rotated = asAdmin(1, () -> json(admin(A, "POST", "/tool-secret/rotate",
                Map.of("version", version(A)))));
        String newSecret = rotated.path("toolSecret").asString();
        assertThat(newSecret).hasSize(64).isNotEqualTo(A.toolSecret);

        assertThat(escalate(A, one.token, A.toolSecret)).as("old secret inside the window").isEqualTo("transferred");
        assertThat(escalate(A, two.token, newSecret)).isEqualTo("transferred");
        assertThat(escalateRaw(B, other.token, newSecret).statusCode()).as("A's new secret on B's route").isEqualTo(401);

        asAdmin(1, () -> assertThat(admin(A, "DELETE", "/tool-secret/previous?version=" + version(A), null)
                .statusCode()).isEqualTo(200));

        assertThat(escalateRaw(A, three.token, A.toolSecret).statusCode()).isEqualTo(401);
        assertThat(status(three.contactId())).isEqualTo("IVR");
        assertThat(escalate(A, three.token, newSecret)).isEqualTo("transferred");
        assertThat(escalate(B, other.token, B.toolSecret)).isEqualTo("transferred");
    }

    @Test
    @DisplayName("wylaczenie konfiguracji A w trakcie rozmowy: rozmowa w toku konczy sie normalnie, nowa idzie bez bota, B bez zmian")
    void configurationDisabledDuringACall() {
        Call escalating = ring(A);
        Call ending = ring(A);

        changeStoredConfig(A, false, null);

        Call later = ring(A);
        assertThat(later.twiml).contains("<Record").doesNotContain("<Connect>");
        assertThat(ELEVENLABS.registrations).hasSize(2);

        assertThat(postCall(A, escalating, A.webhookSecret).statusCode()).isEqualTo(200);
        assertThat(transcripts(escalating.contactId())).hasSize(1);
        assertThat(escalate(A, escalating.token, A.toolSecret)).isEqualTo("transferred");
        ELEVENLABS.endedByAgent(ending.conversationId);
        assertThat(streamEnd(ending)).contains("<Hangup/>");
        assertThat(status(ending.contactId())).isEqualTo("COMPLETED");
        assertThat(slots.activeCount(A.id)).hasValue(0);
        assertThat(ring(B).hasBot()).isTrue();
    }

    @Test
    @DisplayName("usuniecie konfiguracji A w trakcie rozmowy: spozniony post-call i escalate daja 401, nic nie zapisane; stream-end kolejkuje; B dziala")
    void configurationDeletedThenLatePostCall() {
        Call call = ring(A);
        Call other = ring(B);

        asAdmin(1, () -> assertThat(admin(A, "DELETE", "?version=" + version(A), null).statusCode()).isEqualTo(204));

        assertThat(db.queryForObject("SELECT count(*) FROM tenant_voicebot_config WHERE tenant_id = ?",
                Integer.class, A.id)).isZero();
        assertThat(postCall(A, call, A.webhookSecret).statusCode()).isEqualTo(401);
        assertThat(escalateRaw(A, call.token, A.toolSecret).statusCode()).isEqualTo(401);
        assertThat(transcripts(call.contactId())).isEmpty();
        assertThat(voicebotMetadata(call.contactId())).doesNotContain("cost", "termination_reason");
        verify(twilio, never()).redirectCall(any(), anyString(), anyString());

        // the caller is not lost: without a configuration the conversation cannot be read, so he is queued
        assertThat(streamEnd(call)).contains("contact-" + call.contactId());
        assertThat(status(call.contactId())).isEqualTo("QUEUED");
        assertThat(slots.activeCount(A.id)).hasValue(0);

        assertThat(postCall(B, other, B.webhookSecret).statusCode()).isEqualTo(200);
        assertThat(transcripts(other.contactId())).hasSize(1);
        assertThat(voicebotMetadata(other.contactId())).contains("cost", "termination_reason");
    }

    /** Found by BE-332: the version was bumped in memory before the repository compared it (always 409). */
    @Test
    @DisplayName("PUT istniejacej konfiguracji z aktualna wersja daje 200, z nieaktualna 409")
    void updateOfAnExistingConfigurationThroughTheApi() {
        configure(A, 2);

        asAdmin(1, () -> {
            long version = version(A);
            HttpResponse<String> response = putConfig(A, true, 1, version);
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            assertThat(putConfig(A, true, 2, version).statusCode()).isEqualTo(409);
        });
    }

    // =========================================================================
    // A session of tenant A on the addresses of tenant B
    // =========================================================================

    @Test
    @DisplayName("sesja A na adresie narzedzia B: sekret B -> 404, sekret A -> 401; brak zmian w rozmowie A")
    void sessionOfAOnTheToolRouteOfB() {
        Call call = ring(A);

        assertThat(escalateRaw(B, call.token, B.toolSecret).statusCode()).isEqualTo(404);
        assertThat(escalateRaw(B, call.token, A.toolSecret).statusCode()).isEqualTo(401);

        verify(twilio, never()).redirectCall(any(), anyString(), anyString());
        assertThat(status(call.contactId())).isEqualTo("IVR");
        assertThat(slots.activeCount(A.id)).hasValue(1);
        assertThat(escalate(A, call.token, A.toolSecret)).isEqualTo("transferred");
    }

    @Test
    @DisplayName("sesja A na webhooku post-call B: podpis B -> 200 bez zapisu i bez zwolnienia slotu, podpis A -> 401")
    void sessionOfAOnThePostCallRouteOfB() {
        Call call = ring(A);

        assertThat(postCall(B, call, B.webhookSecret).statusCode()).isEqualTo(200);
        assertThat(postCall(B, call, A.webhookSecret).statusCode()).isEqualTo(401);

        assertThat(transcripts(call.contactId())).isEmpty();
        assertThat(voicebotMetadata(call.contactId())).doesNotContain("cost", "termination_reason");
        assertThat(slots.activeCount(A.id)).hasValue(1);
        assertThat(postCall(A, call, A.webhookSecret).statusCode()).isEqualTo(200);
        assertThat(transcripts(call.contactId())).hasSize(1);
        assertThat(voicebotMetadata(call.contactId())).contains("cost", "termination_reason");
    }

    @Test
    @DisplayName("API panelu: ADMIN widzi tylko wlasna konfiguracje i wlasne liczniki")
    void adminApiIsScopedToTheTenant() {
        ring(A);
        ring(B);
        ring(B);

        asAdmin(0, () -> {
            String configA = admin(A, "GET", "", null).body();
            String configB = admin(B, "GET", "", null).body();
            assertThat(configA).contains(A.agentId, A.id.toString()).doesNotContain(B.agentId, B.id.toString());
            assertThat(configB).contains(B.agentId, B.id.toString()).doesNotContain(A.agentId, A.id.toString());
            assertThat(json(admin(A, "GET", "/usage", null)).path("activeCalls").asInt()).isEqualTo(1);
            assertThat(json(admin(B, "GET", "/usage", null)).path("activeCalls").asInt()).isEqualTo(2);
        });
    }

    // =========================================================================
    // No secret leaves: responses, logs, audit_log after a full life cycle
    // =========================================================================

    @Test
    @DisplayName("pelny cykl (zapis, rotacja, rozmowy, bledy, wylaczenie, usuniecie): zadna wartosc sekretu w odpowiedziach, logach ani audit_log")
    void noSecretInResponsesLogsOrAuditLog() {
        Set<String> secrets = new LinkedHashSet<>(List.of(A.apiKey, A.webhookSecret, B.apiKey, B.webhookSecret,
                A.toolSecret, B.toolSecret));
        for (Tenant t : List.of(A, B)) {
            db.update("DELETE FROM tenant_voicebot_config WHERE tenant_id = ?", t.id);
            configProvider.invalidate(t.id);
        }
        List<String> rotationResponses = new ArrayList<>();
        List<String> conversationTokens = new ArrayList<>();
        // the provider is hostile: its error bodies repeat the key it was given
        ELEVENLABS.echoKeyOnFailure = true;
        setBypassRls("BYPASSRLS");
        responses.clear();
        int auditBefore = auditCount();

        try (LogCapture logs = new LogCapture()) {
            for (Tenant t : List.of(A, B)) {
                assertThat(putConfig(t, false, 3, null).statusCode()).isEqualTo(200);
                HttpResponse<String> rotation = admin(t, "POST", "/tool-secret/rotate", Map.of("version", version(t)));
                assertThat(rotation.statusCode()).isEqualTo(200);
                responses.removeLast(); // the one answer that is meant to carry the secret: checked separately
                rotationResponses.add(rotation.body());
                String toolSecret = json(rotation).path("toolSecret").asString();
                secrets.add(toolSecret);
                assertThat(admin(t, "PUT", "/webhook-secret",
                        Map.of("secret", t.webhookSecret, "version", version(t))).statusCode()).isEqualTo(200);
                assertThat(putConfig(t, true, 3, version(t)).statusCode()).isEqualTo(200);

                // connection test: success, then a rejection whose body echoes the key
                assertThat(json(admin(t, "POST", "/test", null)).path("success").asBoolean()).isTrue();
                String typed = "be332typed" + t.name + UUID.randomUUID().toString().replace("-", "");
                secrets.add(typed);
                assertThat(json(admin(t, "POST", "/test", Map.of("apiKey", typed))).path("errorCode").asString())
                        .isEqualTo("UNAUTHORIZED");

                // calls: escalation, post-call, a failing register-call, a wrong secret and signature
                Call call = ring(t);
                conversationTokens.add(call.token);
                assertThat(escalateRaw(t, call.token, toolSecret + "x").statusCode()).isEqualTo(401);
                assertThat(escalate(t, call.token, toolSecret)).isEqualTo("transferred");
                assertThat(postCall(t, call, "wrong" + t.webhookSecret).statusCode()).isEqualTo(401);
                assertThat(postCall(t, call, t.webhookSecret).statusCode()).isEqualTo(200);
                ELEVENLABS.registerStatus = 401;
                assertThat(ring(t).hasBot()).isFalse();
                ELEVENLABS.registerStatus = 200;
                assertThat(admin(t, "GET", "/usage", null).statusCode()).isEqualTo(200);

                // second rotation and revocation
                HttpResponse<String> again = admin(t, "POST", "/tool-secret/rotate", Map.of("version", version(t)));
                responses.removeLast();
                rotationResponses.add(again.body());
                secrets.add(json(again).path("toolSecret").asString());
                assertThat(admin(t, "DELETE", "/tool-secret/previous?version=" + version(t), null).statusCode())
                        .isEqualTo(200);

                // rejected requests that carry secrets
                assertThat(admin(t, "PUT", "/webhook-secret",
                        Map.of("secret", t.webhookSecret, "version", 999_999)).statusCode()).isEqualTo(409);
                String tooLong = t.webhookSecret + "y".repeat(600);
                assertThat(admin(t, "PUT", "/webhook-secret", Map.of("secret", tooLong, "version", version(t)))
                        .statusCode()).isEqualTo(400);
                Map<String, Object> badKey = configBody(t, true, 3, version(t));
                badKey.put("apiKey", t.apiKey + "\n bad");
                assertThat(admin(t, "PUT", "", badKey).statusCode()).isEqualTo(400);
                // malformed JSON in which the secret is the offending token
                assertThat(adminRaw(t, "PUT", "/webhook-secret", "{\"secret\": " + t.webhookSecret + "}")
                        .statusCode()).isEqualTo(400);
                assertThat(adminRaw(t, "PUT", "", "{\"apiKey\": " + t.apiKey).statusCode()).isEqualTo(400);

                assertThat(admin(t, "GET", "", null).statusCode()).isEqualTo(200);
                assertThat(admin(t, "DELETE", "/webhook-secret?version=" + version(t), null).statusCode())
                        .isEqualTo(200);
                assertThat(putConfig(t, false, 3, version(t)).statusCode()).isEqualTo(200);
                assertThat(admin(t, "DELETE", "?version=" + version(t), null).statusCode()).isEqualTo(204);
            }

            // audit entries are written by a RabbitMQ consumer
            // per tenant 9: create, 2 rotations, webhook set + clear, enable, disable, previous revoked, delete
            Awaitility.await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
                assertThat(auditCount()).isEqualTo(auditBefore + 2 * 9);
                for (Tenant t : List.of(A, B)) {
                    assertThat(auditActions(t)).contains("VOICEBOT_CONFIG_DELETED")
                            .filteredOn(a -> a.contains("TOOL_SECRET_ROTATED")).hasSizeGreaterThanOrEqualTo(2);
                    assertThat(auditActions(t)).anyMatch(a -> a.contains("WEBHOOK_SECRET"));
                }
            });

            // positive controls: the search looks at logs, responses and audit entries that really exist
            assertThat(logs.text()).contains("[VoicebotSecrets] Tool secret rotated", "[ElevenLabs]");
            assertThat(responses).hasSizeGreaterThan(30);
            String audit = String.join("\n",
                    db.queryForList("SELECT row_to_json(a)::text FROM audit_log a", String.class));
            assertThat(audit).contains(A.id.toString(), B.id.toString(), "toolSecret");

            Set<String> forbidden = new LinkedHashSet<>(secrets);
            for (String secret : secrets) {
                byte[] digest = sha256(secret);
                forbidden.add(HexFormat.of().formatHex(digest));
                forbidden.add(Base64.getEncoder().encodeToString(digest));
            }
            assertAbsent("HTTP responses", String.join("\n", responses), forbidden);
            assertAbsent("logs", logs.text(), forbidden);
            assertAbsent("audit_log", audit, forbidden);
            assertAbsent("logs (session tokens)", logs.text(), conversationTokens);
        }

        // a rotation answer holds its own secret and no other
        for (String body : rotationResponses) {
            String own = JSON.readTree(body).path("toolSecret").asString();
            assertThat(secrets).filteredOn(body::contains).containsExactly(own);
        }
    }

    // =========================================================================
    // Redis not available
    // =========================================================================

    /**
     * OD-9 says "Redis down = queue of consultants". That holds when only the slot counter fails
     * (VoicebotSlotServiceIntegrationTest, ElevenLabsPocFlowE2ETest). In a full outage the call never reaches the bot
     * code: the IVR session itself lives in Redis, so the voice webhook apologises and hangs up, for every IVR call,
     * with or without a bot. Pinned as it is; change this test together with that behaviour.
     */
    @Test
    @DisplayName("ZNANE OGRANICZENIE: calkowity brak Redis - webhook glosowy rozlacza z przeprosinami (bez kolejki i bez bota), "
            + "escalate odpowiada 'failed', po powrocie Redis bot dziala")
    void knownLimitation_redisDownTheCallerCannotBeQueued() throws Exception {
        Call inProgress = ring(A);
        String callSid = newCallSid();
        redisLink.close();
        try {
            long started = System.nanoTime();
            String twiml = voice(B, callSid);
            assertThat(Duration.ofNanos(System.nanoTime() - started))
                    .as("Twilio waits 15 s for the voice webhook").isLessThan(Duration.ofSeconds(15));

            assertThat(twiml).contains("<Hangup/>").doesNotContain("<Connect>", "<Conference");
            assertThat(ELEVENLABS.registrations).as("the bot is not started without Redis").hasSize(1);
            assertThat(escalate(A, inProgress.token, A.toolSecret)).isEqualTo("failed");
            verify(twilio, never()).redirectCall(any(), anyString(), anyString());
        } finally {
            redisLink = new TcpForwarder(redisPort, RedisTestContainer.host(), RedisTestContainer.port());
            awaitRedis();
        }
        assertThat(ring(B).hasBot()).isTrue();
        assertThat(escalate(A, inProgress.token, A.toolSecret)).isEqualTo("transferred");
    }

    // =========================================================================
    // Known limitations
    // =========================================================================

    @Test
    @DisplayName("ZNANE OGRANICZENIE: zerwane polaczenie bez stream-end/post-call/statusu trzyma slot az do slot-ttl (45 min)")
    void knownLimitation_lostCallHoldsItsSlotUntilSlotTtl() {
        configure(A, 1);
        long before = System.currentTimeMillis();
        Call lost = ring(A);

        String member = com.contactcenter.domain.voicebot.VoicebotSlotService.member(lost.callSid, 1);
        String key = com.contactcenter.domain.voicebot.VoicebotSlotServiceImpl.TENANT_KEY_PREFIX + A.id;
        Double expiry = redis.opsForZSet().score(key, member);
        assertThat(expiry.longValue() - before)
                .isBetween(platform.getSlotTtl().toMillis(), platform.getSlotTtl().toMillis() + 60_000);
        assertThat(ring(A).hasBot()).as("nothing reported the end of the lost call").isFalse();

        // the TTL passes: the stored expiry is moved into the past instead of waiting 45 minutes
        redis.opsForZSet().add(key, member, System.currentTimeMillis() - 1);
        redis.opsForZSet().add(com.contactcenter.domain.voicebot.VoicebotSlotServiceImpl.GLOBAL_KEY, member,
                System.currentTimeMillis() - 1);

        assertThat(ring(A).hasBot()).isTrue();
    }

    // =========================================================================
    // Configuration and Redis state
    // =========================================================================

    /** A complete, enabled configuration written directly (known tool secret); {@code limit} null = unlimited. */
    private void configure(Tenant t, Integer limit) {
        EncryptedStringConverter converter = new EncryptedStringConverter(JpaTestContext.TEST_ENCRYPTION_SECRET);
        db.update("UPDATE tenant SET ai_agents_enabled = TRUE WHERE tenant_id = ?", t.id);
        db.update("DELETE FROM tenant_voicebot_config WHERE tenant_id = ?", t.id);
        db.update("INSERT INTO tenant_voicebot_config (tenant_id, region, enabled, agent_id, api_key_encrypted, "
                  + "webhook_secret_encrypted, tool_secret_sha256, tool_secret_rotated_at, max_concurrent_calls) "
                  + "VALUES (?, 'US', TRUE, ?, ?, ?, ?, now(), ?)",
                t.id, t.agentId, converter.convertToDatabaseColumn(t.apiKey),
                converter.convertToDatabaseColumn(t.webhookSecret), sha256(t.toolSecret), limit);
        configProvider.invalidate(t.id);
    }

    private void resetRedisState() {
        List<String> keys = new ArrayList<>();
        keys.add(com.contactcenter.domain.voicebot.VoicebotSlotServiceImpl.GLOBAL_KEY);
        for (Tenant t : List.of(A, B)) {
            keys.add(com.contactcenter.domain.voicebot.VoicebotSlotServiceImpl.TENANT_KEY_PREFIX + t.id);
            keys.add("voicebot:skipped:" + t.id + ":"
                     + java.time.LocalDate.now(java.time.ZoneOffset.UTC).format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE));
            keys.add("rate:voicebot:tool-secret-rotate:" + t.id);
            keys.add("rate:voicebot:connection-test:" + t.id);
        }
        redis.delete(keys);
    }

    private void awaitRedis() {
        Awaitility.await().atMost(Duration.ofSeconds(60)).ignoreExceptions()
                .until(() -> redis.hasKey("be332:ping") != null);
    }

    private void setBypassRls(String attribute) {
        db.execute("ALTER ROLE " + APP_ROLE + " " + attribute);
        try {
            dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean().softEvictConnections();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Runs admin REST requests with the database role of the deployment, then waits until the consumer has written
     * exactly {@code auditEntries} new voicebot audit entries (0 for reads and rejected requests): the role must not be
     * switched back while an entry is still on its way.
     */
    private <T> T asAdmin(int auditEntries, java.util.function.Supplier<T> requests) {
        int auditBefore = auditCount();
        setBypassRls("BYPASSRLS");
        try {
            T result = requests.get();
            Awaitility.await().atMost(Duration.ofSeconds(20)).until(() -> auditCount() == auditBefore + auditEntries);
            return result;
        } finally {
            setBypassRls("NOBYPASSRLS");
        }
    }

    private void asAdmin(int auditEntries, Runnable requests) {
        asAdmin(auditEntries, () -> {
            requests.run();
            return null;
        });
    }

    private int auditCount() {
        // voicebot entries only: calls write their own audit entries asynchronously
        return db.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id IN (?, ?) AND action LIKE 'VOICEBOT%'",
                Integer.class, A.id, B.id);
    }

    private List<String> auditActions(Tenant t) {
        return db.queryForList("SELECT action FROM audit_log WHERE tenant_id = ?", String.class, t.id);
    }

    // =========================================================================
    // Calls and webhooks
    // =========================================================================

    private final class Call {
        final Tenant tenant;
        final String callSid;
        final String twiml;
        final String token;
        final String conversationId;

        Call(Tenant tenant, String callSid, String twiml) {
            this.tenant = tenant;
            this.callSid = callSid;
            this.twiml = twiml;
            Registration own = ELEVENLABS.registrations.stream()
                    .filter(r -> twiml.contains(r.conversationId)).findFirst().orElse(null);
            this.token = own == null ? null : own.token;
            this.conversationId = own == null ? null : own.conversationId;
            if (own != null) {
                assertThat(own.agentId).isEqualTo(tenant.agentId);
            }
        }

        boolean hasBot() {
            return twiml.contains("<Connect><Stream");
        }

        UUID contactId() {
            return contactOf(callSid);
        }
    }

    private Call ring(Tenant t) {
        String callSid = newCallSid();
        return new Call(t, callSid, voice(t, callSid));
    }

    private List<Call> ringInParallel(List<Tenant> tenants) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tenants.size());
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Call>> futures = new ArrayList<>();
            for (Tenant t : tenants) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return ring(t);
                }));
            }
            start.countDown();
            List<Call> calls = new ArrayList<>();
            for (Future<Call> future : futures) {
                calls.add(future.get(60, TimeUnit.SECONDS));
            }
            return calls;
        } finally {
            pool.shutdownNow();
        }
    }

    private static List<Call> withBot(List<Call> calls, Tenant t) {
        return calls.stream().filter(c -> c.tenant == t && c.hasBot()).toList();
    }

    private static String newCallSid() {
        return "CA" + UUID.randomUUID().toString().replace("-", "");
    }

    private String voice(Tenant t, String callSid) {
        HttpResponse<String> response = twilioPost("/api/telephony/webhook/twilio/voice?tenantId=" + t.id,
                Map.of("CallSid", callSid, "From", CALLER, "To", t.number, "CallStatus", "ringing"));
        assertThat(response.statusCode()).isEqualTo(200);
        return response.body();
    }

    private String streamEnd(Call call) {
        Matcher redirect = REDIRECT.matcher(call.twiml);
        assertThat(redirect.find()).isTrue();
        String url = redirect.group(1).replace("&amp;", "&");
        HttpResponse<String> response =
                twilioPost(url.substring(PUBLIC_BASE_URL.length()), Map.of("CallSid", call.callSid));
        assertThat(response.statusCode()).isEqualTo(200);
        return response.body();
    }

    private HttpResponse<String> escalateRaw(Tenant route, String token, String secret) {
        String body = JSON.writeValueAsString(Map.of("session_token", token, "reason", "Prosi o konsultanta"));
        return send(request("/api/webhooks/elevenlabs/tools/" + route.id + "/escalate")
                .header("Content-Type", "application/json").header("X-CC-Tool-Secret", secret)
                .POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    private String escalate(Tenant route, String token, String secret) {
        HttpResponse<String> response = escalateRaw(route, token, secret);
        assertThat(response.statusCode()).isEqualTo(200);
        return json(response).path("status").asString();
    }

    private HttpResponse<String> postCall(Tenant route, Call call, String signingSecret) {
        String body = """
                {"type":"post_call_transcription","data":{"conversation_id":"%s",
                 "transcript":[{"role":"user","message":"Chcę konsultanta"}],
                 "metadata":{"call_duration_secs":42,"cost":296,"termination_reason":"Client ended call"},
                 "conversation_initiation_client_data":{"dynamic_variables":{"cc_session_token":"%s"}}}}
                """.formatted(call.conversationId, call.token);
        long timestamp = Instant.now().getEpochSecond();
        String signature = "t=" + timestamp + ",v0="
                + HexFormat.of().formatHex(hmac("HmacSHA256", signingSecret, timestamp + "." + body));
        return send(request("/api/webhooks/elevenlabs/post-call/" + route.id)
                .header("Content-Type", "application/json").header("ElevenLabs-Signature", signature)
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)));
    }

    private HttpResponse<String> twilioPost(String pathAndQuery, Map<String, String> params) {
        StringBuilder signed = new StringBuilder(PUBLIC_BASE_URL).append(pathAndQuery);
        new TreeMap<>(params).forEach((name, value) -> signed.append(name).append(value));
        String body = params.entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        return send(request(pathAndQuery).header("Content-Type", "application/x-www-form-urlencoded")
                .header("X-Twilio-Signature", Base64.getEncoder()
                        .encodeToString(hmac("HmacSHA1", TWILIO_AUTH_TOKEN, signed.toString())))
                .POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    // =========================================================================
    // Admin REST API
    // =========================================================================

    private HttpResponse<String> admin(Tenant t, String method, String suffix, Object body) {
        return adminRaw(t, method, suffix, body == null ? null : JSON.writeValueAsString(body));
    }

    private HttpResponse<String> adminRaw(Tenant t, String method, String suffix, String body) {
        String jwt = jwtService.issueAccessToken(AppUser.builder().id(t.admin).tenantId(t.id)
                .email("admin-" + t.id + "@be332.invalid").role(UserRole.ADMIN).build(), "be332", true);
        HttpRequest.Builder builder = request("/api/supervisor/voicebot-config" + suffix)
                .header("Authorization", "Bearer " + jwt)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        return send(builder);
    }

    private Map<String, Object> configBody(Tenant t, boolean enabled, Integer limit, Long version) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("enabled", enabled);
        body.put("region", "US");
        body.put("agentId", t.agentId);
        body.put("apiKey", t.apiKey);
        if (limit == null) {
            body.put("unlimited", true);
        } else {
            body.put("maxConcurrentCalls", limit);
        }
        body.put("version", version);
        return body;
    }

    private HttpResponse<String> putConfig(Tenant t, boolean enabled, Integer limit, Long version) {
        return admin(t, "PUT", "", configBody(t, enabled, limit, version));
    }

    /** The administrator's change of an existing configuration through the real PUT. */
    private void changeStoredConfig(Tenant t, boolean enabled, Integer limit) {
        asAdmin(1, () -> {
            HttpResponse<String> response = putConfig(t, enabled, limit, version(t));
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        });
    }

    private long version(Tenant t) {
        return db.queryForObject("SELECT version FROM tenant_voicebot_config WHERE tenant_id = ?", Long.class, t.id);
    }

    private HttpRequest.Builder request(String pathAndQuery) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + pathAndQuery))
                .timeout(Duration.ofSeconds(60));
    }

    private HttpResponse<String> send(HttpRequest.Builder request) {
        try {
            HttpResponse<String> response =
                    http.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            responses.add(response.headers().map() + "\n" + response.body());
            return response;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static JsonNode json(HttpResponse<String> response) {
        return JSON.readTree(response.body());
    }

    // =========================================================================
    // Database state
    // =========================================================================

    private UUID contactOf(String callSid) {
        return db.queryForObject("SELECT contact_id FROM contact WHERE channel_metadata->>'sip_call_id' = ?",
                UUID.class, callSid);
    }

    private UUID tenantOfContact(UUID contact) {
        return db.queryForObject("SELECT tenant_id FROM contact WHERE contact_id = ?", UUID.class, contact);
    }

    private UUID queueOfContact(UUID contact) {
        return db.queryForObject("SELECT queue_id FROM contact WHERE contact_id = ?", UUID.class, contact);
    }

    private String status(UUID contact) {
        return db.queryForObject("SELECT status FROM contact WHERE contact_id = ?", String.class, contact);
    }

    private String voicebotMetadata(UUID contact) {
        return String.join("\n", db.queryForList("SELECT COALESCE(metadata::text, '{}') FROM contact_event "
                + "WHERE contact_id = ? AND stage = 'VOICEBOT'", String.class, contact));
    }

    private List<String> transcripts(UUID contact) {
        return db.queryForList("SELECT content FROM contact_transcription WHERE contact_id = ?", String.class, contact);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    /** Fails with the index and the surrounding text of the leak, not with the whole haystack. */
    private static void assertAbsent(String where, String haystack, Iterable<String> forbidden) {
        List<String> leaks = new ArrayList<>();
        for (String value : forbidden) {
            int at = haystack.indexOf(value);
            if (at >= 0) {
                leaks.add(haystack.substring(Math.max(0, at - 200), Math.min(haystack.length(), at + 100)));
            }
        }
        assertThat(leaks).as("secrets found in %s", where).isEmpty();
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] hmac(String algorithm, String key, String data) {
        try {
            Mac mac = Mac.getInstance(algorithm);
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), algorithm));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Everything logged while open: root level, application at DEBUG, with exception chains. */
    private static final class LogCapture extends AppenderBase<ILoggingEvent> implements AutoCloseable {

        private final ConcurrentLinkedQueue<String> lines = new ConcurrentLinkedQueue<>();
        private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        private final Logger application = (Logger) LoggerFactory.getLogger("com.contactcenter");
        private final Level previous = application.getLevel();

        LogCapture() {
            setContext(root.getLoggerContext());
            start();
            application.setLevel(Level.DEBUG);
            root.addAppender(this);
        }

        @Override
        protected void append(ILoggingEvent event) {
            StringBuilder line = new StringBuilder(event.getLoggerName()).append(' ')
                    .append(event.getFormattedMessage()).append(' ').append(event.getMDCPropertyMap());
            for (IThrowableProxy t = event.getThrowableProxy(); t != null; t = t.getCause()) {
                line.append(' ').append(t.getClassName()).append(": ").append(t.getMessage());
            }
            lines.add(line.toString());
        }

        String text() {
            return String.join("\n", lines);
        }

        @Override
        public void close() {
            root.detachAppender(this);
            application.setLevel(previous);
            stop();
        }
    }

    // =========================================================================
    // ElevenLabs stand-in
    // =========================================================================

    private record Registration(String agentId, String token, String conversationId) {}

    private static final class Provider {

        private final HttpServer server;
        private final List<Registration> registrations = new CopyOnWriteArrayList<>();
        private final List<String> rejectedKeys = new CopyOnWriteArrayList<>();
        private final Set<String> endedByAgent = java.util.concurrent.ConcurrentHashMap.newKeySet();
        private volatile int registerStatus = 200;
        private volatile boolean echoKeyOnFailure;

        private Provider() {
            try {
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            server.setExecutor(Executors.newCachedThreadPool(r -> {
                Thread thread = new Thread(r, "be332-elevenlabs");
                thread.setDaemon(true);
                return thread;
            }));
            server.createContext("/v1/convai/twilio/register-call", this::registerCall);
            server.createContext("/v1/convai/conversations/", this::conversation);
            server.createContext("/v1/convai/agents/", this::agent);
            server.createContext("/v1/convai/analytics/live-count",
                    exchange -> respond(exchange, 200, "{\"count\":0}"));
            server.start();
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        void reset() {
            registrations.clear();
            rejectedKeys.clear();
            endedByAgent.clear();
            registerStatus = 200;
            echoKeyOnFailure = false;
        }

        void stop() {
            server.stop(0);
        }

        void endedByAgent(String conversationId) {
            endedByAgent.add(conversationId);
        }

        private static boolean keyBelongsTo(String key, String agentId) {
            return (A.agentId.equals(agentId) && A.apiKey.equals(key))
                    || (B.agentId.equals(agentId) && B.apiKey.equals(key));
        }

        private String errorBody(String key) {
            return echoKeyOnFailure ? "{\"detail\":\"rejected key " + key + "\"}" : "{}";
        }

        private void registerCall(HttpExchange exchange) throws IOException {
            JsonNode body = JSON.readTree(exchange.getRequestBody().readAllBytes());
            String agent = body.path("agent_id").asString("");
            String key = exchange.getRequestHeaders().getFirst("xi-api-key");
            if (!keyBelongsTo(key, agent)) {
                rejectedKeys.add("register " + agent);
                respond(exchange, 401, errorBody(key));
                return;
            }
            if (registerStatus != 200) {
                respond(exchange, registerStatus, errorBody(key));
                return;
            }
            String conversation = "conv_" + agent + "_" + UUID.randomUUID().toString().replace("-", "");
            registrations.add(new Registration(agent, body.path("conversation_initiation_client_data")
                    .path("dynamic_variables").path("cc_session_token").asString(""), conversation));
            respond(exchange, 200, "<Response><Connect><Stream url=\"wss://stub.invalid/stream\">"
                    + "<Parameter name=\"conversation_id\" value=\"" + conversation + "\"/></Stream></Connect></Response>");
        }

        private void conversation(HttpExchange exchange) throws IOException {
            String path = exchange.getRequestURI().getPath();
            String id = path.substring(path.lastIndexOf('/') + 1);
            String reason = endedByAgent.contains(id) ? "end_call tool was called." : "Client disconnected";
            respond(exchange, 200, "{\"status\":\"done\",\"metadata\":{\"termination_reason\":\"" + reason
                    + "\"},\"transcript\":[]}");
        }

        private void agent(HttpExchange exchange) throws IOException {
            String path = exchange.getRequestURI().getPath();
            String agent = path.substring(path.lastIndexOf('/') + 1);
            String key = exchange.getRequestHeaders().getFirst("xi-api-key");
            if (!keyBelongsTo(key, agent)) {
                respond(exchange, 401, errorBody(key));
                return;
            }
            respond(exchange, 200, "{\"agent_id\":\"" + agent + "\"}");
        }

        private static void respond(HttpExchange exchange, int status, String body) throws IOException {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        }
    }
}
