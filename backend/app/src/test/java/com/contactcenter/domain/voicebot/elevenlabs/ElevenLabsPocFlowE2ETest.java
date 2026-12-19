package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.app.ContactCenterApplication;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.telephony.TwilioTelephonyAdapter;
import com.contactcenter.domain.user.AppUser;
import com.contactcenter.domain.user.AppUser.UserRole;
import com.contactcenter.domain.voicebot.VoicebotConfigProvider;
import com.contactcenter.domain.voicebot.VoicebotSlotService;
import com.contactcenter.infrastructure.config.SuperAdminBootstrapRunner;
import com.contactcenter.infrastructure.config.RabbitMQConfig;
import com.contactcenter.infrastructure.persistence.converter.EncryptedStringConverter;
import com.contactcenter.security.JwtService;
import com.contactcenter.support.ClickHouseTestContainer;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.contactcenter.support.RabbitMqTestContainer;
import com.contactcenter.support.RedisTestContainer;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.zaxxer.hikari.HikariDataSource;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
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
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import ch.qos.logback.core.read.ListAppender;
import ch.qos.logback.classic.spi.ILoggingEvent;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * BE-309: the whole PoC path through HTTP, on the full application context (profile prod, RLS role, real security
 * filters, Redis, RabbitMQ, PostgreSQL): Twilio voice webhook, IVR, register-call, escalate, stream end, post-call.
 *
 * <p>Only the two external providers are replaced: ElevenLabs by a loopback HTTP server (so the real client is used)
 * and the three Twilio REST operations of the adapter by stubs. Webhook requests carry real signatures.
 *
 * <p>The application connects as a role subject to RLS, which proves that the PoC paths set the tenant in the database
 * themselves. The deployment connects with a BYPASSRLS role ({@code ccapp}), and the general parts of the application
 * (JWT user lookup, status write of the telephony callbacks) work only with such a role: tests that go through them
 * call {@link #useDeploymentDatabaseRole()} first.
 *
 * <p>The task scheduler is a mock, so no job runs; the retries the PoC schedules are run by hand. Lives in this
 * package to observe the handoff lock.
 */
@SpringBootTest(classes = ContactCenterApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("prod")
@Tag("startup")
// Closed after the class: its RabbitMQ listeners must not compete with later tests.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("PoC ElevenLabs: sciezka od voice webhooka do post-call (BE-309)")
class ElevenLabsPocFlowE2ETest {

    private static final String APP_ROLE = "cc_be309_app";
    private static final String PUBLIC_BASE_URL = "https://cc.test.invalid";
    private static final String TWILIO_AUTH_TOKEN = "00000000000000000000000000000000";
    private static final String TOOL_SECRET = "be309-tool-secret-0123456789abcdef0123";
    private static final String WEBHOOK_SECRET = "wsec_be309_flow_test";
    private static final String API_KEY = "be309-fake-api-key";
    private static final String CALLER = "+48600000309";
    private static final String POC_NUMBER = "+48320000309";
    private static final String OTHER_NUMBER = "+48320000310";
    private static final UUID POC_TENANT = UUID.randomUUID();
    private static final UUID OTHER_TENANT = UUID.randomUUID();
    private static final UUID POC_QUEUE = UUID.randomUUID();
    /** Admin user of each tenant, for the REST API (the JWT filter looks the user up). */
    private static final Map<UUID, UUID> ADMINS =
            Map.of(POC_TENANT, UUID.randomUUID(), OTHER_TENANT, UUID.randomUUID());
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern REDIRECT = Pattern.compile("<Redirect method=\"POST\">([^<]+)</Redirect>");

    private static final String APP_ROLE_PASSWORD;
    private static final ElevenLabsStub ELEVENLABS = new ElevenLabsStub();
    private static HikariDataSource superPool;
    private static JdbcTemplate db;

    static {
        try (HikariDataSource superuser = PostgresTestDatabase.superuserPool(1)) {
            APP_ROLE_PASSWORD = PostgresTestDatabase.createRestrictedLoginRole(new JdbcTemplate(superuser), APP_ROLE);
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
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "8");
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
        registry.add("twilio.auth-token", () -> TWILIO_AUTH_TOKEN);
        registry.add("twilio.phone-number", () -> "+48000000000");
        registry.add("twilio.api-key-sid", () -> "SK00000000000000000000000000000000");
        registry.add("twilio.api-key-secret", () -> "fake-secret");
        registry.add("twilio.twiml-app-sid", () -> "AP00000000000000000000000000000000");
        // no delayed REST lookup of recordings may outlive a test
        registry.add("twilio.recording-enabled", () -> "false");
        registry.add("twilio.status-callback-url", () -> "");
        registry.add("super-admin.email", () -> "be227-startup-test@example.invalid");
        registry.add("super-admin.password", () -> "Be227-startup-Test-Pa55word!");
        registry.add("websocket.hmac.secret", () -> "startup-test-hmac-secret-0123456789abcdef");
        registry.add("websocket.session.control.environment", () -> "be309-flow-test");
        registry.add("logging.file.name", () -> "target/elevenlabs-poc-flow-test.log");
        registry.add("app.base-url", () -> PUBLIC_BASE_URL);

        registry.add("elevenlabs.poc.enabled", () -> "true");
        // BE-324: the tenant comes from tenant_voicebot_config (seeded below), NOT from elevenlabs.poc.tenant-id
        registry.add("app.encryption.secret", () -> JpaTestContext.TEST_ENCRYPTION_SECRET);
        registry.add("elevenlabs.poc.agent-id", () -> "agent_be309");
        registry.add("elevenlabs.poc.api-key", () -> API_KEY);
        registry.add("elevenlabs.poc.tool-secret", () -> TOOL_SECRET);
        registry.add("elevenlabs.poc.webhook-secret", () -> WEBHOOK_SECRET);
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
    @MockitoSpyBean
    private ElevenLabsHandoffStore handoffStore;
    @MockitoSpyBean
    private VoicebotSlotService slots;
    @Autowired
    private VoicebotConfigProvider configProvider;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private RabbitTemplate rabbit;
    @Autowired
    private AmqpAdmin amqp;
    @Autowired
    private JwtService jwtService;
    @Autowired
    @Qualifier("dataSource")
    private DataSource dataSource;
    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();
    private String publications;

    @BeforeAll
    static void seed() {
        superPool = PostgresTestDatabase.superuserPool(2);
        db = new JdbcTemplate(superPool);
        seedTenant(POC_TENANT, POC_QUEUE, POC_NUMBER);
        seedTenant(OTHER_TENANT, UUID.randomUUID(), OTHER_NUMBER);
        seedVoicebotConfig(POC_TENANT);
    }

    /** BE-324: the bot of a tenant exists only through its row in tenant_voicebot_config + the platform permission. */
    private static void seedVoicebotConfig(UUID tenant) {
        db.update("UPDATE tenant SET ai_agents_enabled = TRUE WHERE tenant_id = ?", tenant);
        EncryptedStringConverter converter = new EncryptedStringConverter(JpaTestContext.TEST_ENCRYPTION_SECRET);
        byte[] toolSecretDigest;
        try {
            toolSecretDigest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(TOOL_SECRET.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        db.update("INSERT INTO tenant_voicebot_config (tenant_id, region, enabled, agent_id, api_key_encrypted, "
                  + "webhook_secret_encrypted, tool_secret_sha256, tool_secret_rotated_at) VALUES (?, 'US', TRUE, ?, ?, ?, ?, now())",
                tenant, "agent_be309", converter.convertToDatabaseColumn(API_KEY),
                converter.convertToDatabaseColumn(WEBHOOK_SECRET), toolSecretDigest);
    }

    /** A tenant whose number leads to a tree that is a single VOICEBOT node with an escalation queue. */
    private static void seedTenant(UUID tenant, UUID queue, String number) {
        db.update("INSERT INTO tenant (tenant_id, name) VALUES (?, ?)", tenant, "Tenant BE-309 " + tenant);
        db.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) VALUES (?, ?, 'ADMIN', ?, ?)",
                ADMINS.get(tenant), tenant, adminEmail(tenant), "x".repeat(60));
        db.update("INSERT INTO queue (queue_id, tenant_id, name) VALUES (?, ?, 'Kolejka BE-309')", queue, tenant);
        UUID tree = UUID.randomUUID();
        db.update("INSERT INTO ivr_tree (ivr_id, tenant_id, name, definition, is_active) "
                  + "VALUES (?, ?, 'Voicebot BE-309', ?::jsonb, TRUE)", tree, tenant,
                plainBotTree(queue));
        UUID phone = UUID.randomUUID();
        db.update("INSERT INTO phone_number (phone_number_id, tenant_id, number) VALUES (?, ?, ?)",
                phone, tenant, number);
        db.update("INSERT INTO phone_routing_rule (tenant_id, phone_number_id, ivr_tree_id, days_of_week, "
                  + "time_start, time_end) VALUES (?, ?, ?, '{1,2,3,4,5,6,7}', '00:00', '23:59:59.999999')",
                tenant, phone, tree);
    }

    private static String plainBotTree(UUID queue) {
        return """
                {"entry_node_id":"bot","nodes":[{"node_id":"bot","type":"VOICEBOT","prompt":"Dzien dobry",
                 "queue_id":"%s"}]}""".formatted(queue);
    }

    private static String adminEmail(UUID tenant) {
        return "admin-" + tenant + "@be309.invalid";
    }

    @AfterAll
    static void stop() {
        superPool.close();
        ELEVENLABS.stop();
    }

    @BeforeEach
    void setUp() {
        ELEVENLABS.reset();
        clearBotSlots();
        doNothing().when(twilio).redirectCall(any(), anyString(), anyString());
        doReturn(true).when(twilio).isCallLive(any(), anyString());
        doReturn(false).when(twilio).hasActiveConference(any(), anyString());
        publications = "be309." + UUID.randomUUID();
        amqp.declareQueue(new Queue(publications, false, false, false));
        amqp.declareBinding(new Binding(publications, Binding.DestinationType.QUEUE,
                RabbitMQConfig.EXCHANGE_EVENTS, "contact.queued", Map.of()));
    }

    /** Like the deployment: the role bypasses RLS for the rest of the test. */
    private void useDeploymentDatabaseRole() {
        setBypassRls("BYPASSRLS");
    }

    private void setBypassRls(String attribute) {
        db.execute("ALTER ROLE " + APP_ROLE + " " + attribute);
        try {
            // new sessions only: no plan built for the previous setting survives
            dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean().softEvictConnections();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterEach
    void cleanUp() {
        setLimit(null);
        clearBotSlots();
        setBypassRls("NOBYPASSRLS");
        amqp.deleteQueue(publications);
        for (UUID tenant : List.of(POC_TENANT, OTHER_TENANT)) {
            db.update("DELETE FROM contact_transcription WHERE tenant_id = ?", tenant);
            db.update("DELETE FROM contact_event WHERE tenant_id = ?", tenant);
            db.update("DELETE FROM contact WHERE tenant_id = ?", tenant);
        }
        // a test of the node outputs (BE-336) may have replaced the tree
        db.update("UPDATE ivr_tree SET definition = ?::jsonb WHERE tenant_id = ?",
                plainBotTree(POC_QUEUE), POC_TENANT);
    }

    // =========================================================================
    // Escalation: the main path, redeliveries, order of the post-call webhook, parallel tool calls
    // =========================================================================

    @Test
    @DisplayName("voice -> bot -> escalate -> QUEUED i jedna publikacja -> koniec strumienia -> post-call -> transkrypt")
    void fullEscalationPath() {
        BotCall call = callTheBot();

        assertThat(call.voiceTwiml).contains("<Connect><Stream url=\"wss://stub.invalid/stream\">")
                .contains("<Redirect method=\"POST\">" + PUBLIC_BASE_URL
                          + "/api/telephony/webhook/twilio/voicebot-stream-end?tenantId=" + POC_TENANT);
        assertThat(ELEVENLABS.registerCalls).hasSize(1);
        JsonNode registration = ELEVENLABS.registerCalls.getFirst();
        assertThat(registration.path("agent_id").asString()).isEqualTo("agent_be309");
        assertThat(registration.path("from_number").asString()).isEqualTo(CALLER);
        assertThat(registration.path("to_number").asString()).isEqualTo(POC_NUMBER);
        assertThat(ELEVENLABS.apiKeys).containsOnly(API_KEY);
        // the third party gets the opaque token only
        assertThat(registration.toString())
                .doesNotContain(call.contactId.toString(), POC_TENANT.toString(), call.callSid);
        assertThat(status(call.contactId)).isEqualTo("IVR");
        assertThat(openStages(call.contactId)).containsExactlyInAnyOrder("IVR", "VOICEBOT");

        assertThat(escalate(call.token)).isEqualTo("transferred");

        ArgumentCaptor<String> twiml = ArgumentCaptor.forClass(String.class);
        verify(twilio).redirectCall(eq(POC_TENANT), eq(call.callSid), twiml.capture());
        assertThat(twiml.getValue()).contains(">contact-" + call.contactId + "</Conference>",
                "recording?tenantId=" + POC_TENANT, "conference?tenantId=" + POC_TENANT);
        assertThat(status(call.contactId)).isEqualTo("QUEUED");
        assertThat(db.queryForObject("SELECT queue_id FROM contact WHERE contact_id = ?", UUID.class, call.contactId))
                .isEqualTo(POC_QUEUE);
        assertThat(published(call.contactId)).singleElement().satisfies(message -> {
            assertThat(message.path("queueId").asString()).isEqualTo(POC_QUEUE.toString());
            assertThat(message.path("tenantId").asString()).isEqualTo(POC_TENANT.toString());
        });
        assertThat(openStages(call.contactId)).containsExactly("QUEUE");
        assertThat(voicebotMetadata(call.contactId).path("outcome").asString()).isEqualTo("ESCALATED");
        assertThat(voicebotMetadata(call.contactId).path("handoff_summary").asString()).isEqualTo("Pyta o fakture");

        // Twilio may run the <Redirect> after <Connect> although the call has new TwiML (seen live)
        assertThat(streamEnd(call)).contains("contact-" + call.contactId).doesNotContain("<Hangup");
        // and the agent may repeat the tool call
        assertThat(escalate(call.token)).isEqualTo("transferred");
        verify(twilio, times(1)).redirectCall(any(), anyString(), anyString());
        assertThat(published(call.contactId)).isEmpty();

        assertThat(postCall(call).statusCode()).isEqualTo(200);
        assertThat(postCall(call).statusCode()).isEqualTo(200);

        assertThat(transcripts(call.contactId))
                .containsExactly("Bot: Dzień dobry, w czym pomóc?\nKlient: Chcę konsultanta");
        JsonNode metadata = voicebotMetadata(call.contactId);
        assertThat(metadata.path("outcome").asString()).isEqualTo("ESCALATED");
        assertThat(metadata.path("handoff_summary").asString()).isEqualTo("Pyta o fakture");
        assertThat(metadata.path("conversation_id").asString()).isEqualTo(call.conversationId);
        assertThat(metadata.path("cost").asInt()).isEqualTo(296);
        assertThat(status(call.contactId)).isEqualTo("QUEUED");
        assertThat(stages(call.contactId)).extracting(Stage::name)
                .containsExactlyInAnyOrder("IVR", "VOICEBOT", "QUEUE");

        // the caller gives up while waiting: the number's status callback, as for any call
        useDeploymentDatabaseRole();
        statusCallback(call, "completed");
        assertThat(status(call.contactId)).isEqualTo("ABANDONED");
        assertThat(openStages(call.contactId)).isEmpty();

        // the transcript is readable by this tenant only
        HttpResponse<String> own = transcriptions(call.contactId, POC_TENANT);
        assertThat(own.statusCode()).isEqualTo(200);
        assertThat(own.body()).contains("\"VOICEBOT\"", "Chcę konsultanta");
        HttpResponse<String> foreign = transcriptions(call.contactId, OTHER_TENANT);
        // authenticated, but the contact does not exist for that tenant
        assertThat(foreign.statusCode()).isEqualTo(404);
        assertThat(foreign.body()).doesNotContain("Chcę konsultanta", "Dzień dobry");
    }

    @Test
    @DisplayName("post-call przed eskalacja nie blokuje przekazania, a eskalacja nie kasuje metadanych post-call")
    void postCallBeforeEscalation() {
        BotCall call = callTheBot();

        assertThat(postCall(call).statusCode()).isEqualTo(200);
        assertThat(status(call.contactId)).isEqualTo("IVR");
        assertThat(escalate(call.token)).isEqualTo("transferred");

        assertThat(status(call.contactId)).isEqualTo("QUEUED");
        assertThat(published(call.contactId)).hasSize(1);
        assertThat(transcripts(call.contactId)).hasSize(1);
        JsonNode metadata = voicebotMetadata(call.contactId);
        assertThat(metadata.path("cost").asInt()).isEqualTo(296);
        assertThat(metadata.path("termination_reason").asString()).isEqualTo("Client ended call");
        assertThat(metadata.path("outcome").asString()).isEqualTo("ESCALATED");
        assertThat(metadata.path("handoff_reason").asString()).isEqualTo("Prosi o konsultanta");
    }

    @Test
    @DisplayName("rownolegle escalate dla jednej sesji: jedno przekierowanie, jedna publikacja, jeden etap QUEUE")
    void parallelEscalate() throws Exception {
        BotCall call = callTheBot();
        int calls = 4;
        // The redirect does not return until every request has reached the lock: they really overlap.
        doAnswer(invocation -> {
            verify(handoffStore, timeout(8_000).atLeast(calls)).tryLock(call.contactId, 1);
            return null;
        }).when(twilio).redirectCall(any(), anyString(), anyString());

        ExecutorService pool = Executors.newFixedThreadPool(calls);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < calls; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return escalate(call.token);
                }));
            }
            start.countDown();
            for (Future<String> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS)).isEqualTo("transferred");
            }
        } finally {
            pool.shutdownNow();
        }

        verify(twilio, times(1)).redirectCall(any(), anyString(), anyString());
        assertThat(published(call.contactId)).hasSize(1);
        assertThat(stages(call.contactId)).extracting(Stage::name).filteredOn("QUEUE"::equals).hasSize(1);
    }

    // =========================================================================
    // Fallback paths: provider down, stream dropped, escalation that did not go through
    // =========================================================================

    @Test
    @DisplayName("register-call zwraca 500: jedna ponowna proba, klient w kolejce, tokeny uniewaznione")
    void registerCallFails() {
        ELEVENLABS.registerStatus = 500;
        String callSid = newCallSid();

        String twiml = voice(POC_TENANT, POC_NUMBER, callSid);

        UUID contact = contactOf(callSid);
        assertThat(twiml).contains("niedostępny", "contact-" + contact).doesNotContain("<Record", "<Connect>");
        assertThat(ELEVENLABS.registerCalls).hasSize(2);
        assertThat(status(contact)).isEqualTo("QUEUED");
        assertThat(published(contact)).hasSize(1);
        assertThat(openStages(contact)).containsExactly("QUEUE");
        assertThat(voicebotMetadata(contact).path("outcome").asString()).isEqualTo("FALLBACK");
        // an abandoned attempt may still have created a conversation: its token must not move the call again
        for (JsonNode registration : ELEVENLABS.registerCalls) {
            assertThat(escalateRaw(token(registration)).statusCode()).isEqualTo(404);
        }
        verify(twilio, never()).redirectCall(any(), anyString(), anyString());
    }

    @Test
    @DisplayName("register-call 401 (zly klucz): bez ponawiania, klient w kolejce")
    void registerCallRejectsTheKey() {
        ELEVENLABS.registerStatus = 401;
        String callSid = newCallSid();

        String twiml = voice(POC_TENANT, POC_NUMBER, callSid);

        assertThat(ELEVENLABS.registerCalls).hasSize(1);
        assertThat(twiml).contains("contact-" + contactOf(callSid));
        assertThat(status(contactOf(callSid))).isEqualTo("QUEUED");
    }

    @Test
    @DisplayName("strumien zerwany bez end_call: kolejka raz, takze przy drugim zadaniu; post-call nie zmienia FALLBACK")
    void streamDropped() {
        BotCall call = callTheBot();
        ELEVENLABS.conversation(call.conversationId, "done", "Error: provider failure");

        assertThat(streamEnd(call)).contains("przerwana", "contact-" + call.contactId);
        assertThat(streamEnd(call)).contains("contact-" + call.contactId);

        assertThat(status(call.contactId)).isEqualTo("QUEUED");
        assertThat(published(call.contactId)).hasSize(1);
        assertThat(openStages(call.contactId)).containsExactly("QUEUE");

        // the agent's tool call that was still on its way must not redirect a caller who already waits
        assertThat(escalate(call.token)).isEqualTo("transferred");
        verify(twilio, never()).redirectCall(any(), anyString(), anyString());
        assertThat(postCall(call).statusCode()).isEqualTo(200);

        assertThat(published(call.contactId)).isEmpty();
        assertThat(transcripts(call.contactId)).hasSize(1);
        assertThat(voicebotMetadata(call.contactId).path("outcome").asString()).isEqualTo("FALLBACK");
    }

    @Test
    @DisplayName("odrzucone przekierowanie, potem pozegnanie bota (end_call): klient idzie do kolejki, nie jest rozlaczany")
    void failedEscalationThenGoodbye() {
        BotCall call = callTheBot();
        doThrow(new TelephonyAdapter.TelephonyException(call.callSid, "rejected"))
                .when(twilio).redirectCall(any(), anyString(), anyString());

        assertThat(escalate(call.token)).isEqualTo("failed");
        assertThat(status(call.contactId)).isEqualTo("IVR");
        assertThat(published(call.contactId)).isEmpty();

        ELEVENLABS.conversation(call.conversationId, "done", "end_call tool was called.");
        String twiml = streamEnd(call);

        assertThat(twiml).contains("contact-" + call.contactId).doesNotContain("<Hangup");
        assertThat(status(call.contactId)).isEqualTo("QUEUED");
        assertThat(published(call.contactId)).hasSize(1);
        // what the bot collected before the redirect failed is still there for the consultant
        assertThat(voicebotMetadata(call.contactId).path("handoff_summary").asString()).isEqualTo("Pyta o fakture");
        assertThat(voicebotMetadata(call.contactId).path("outcome").asString()).isEqualTo("FALLBACK");
    }

    @Test
    @DisplayName("nieznany wynik przekierowania i koniec strumienia: jedna publikacja, kontrola w tle nic nie dodaje")
    void unconfirmedRedirectThenStreamEnd() {
        BotCall call = callTheBot();
        doThrow(new TelephonyAdapter.CallStateUnknownException(call.callSid, "no answer", null))
                .when(twilio).redirectCall(any(), anyString(), anyString());

        assertThat(escalate(call.token)).isEqualTo("unconfirmed");
        assertThat(status(call.contactId)).isEqualTo("IVR");
        assertThat(published(call.contactId)).isEmpty();

        assertThat(streamEnd(call)).contains("contact-" + call.contactId);
        assertThat(published(call.contactId)).hasSize(1);

        doReturn(true).when(twilio).hasActiveConference(POC_TENANT, "contact-" + call.contactId);
        scheduledByTheEscalation().forEach(Runnable::run);

        assertThat(published(call.contactId)).isEmpty();
        assertThat(stages(call.contactId)).extracting(Stage::name).filteredOn("QUEUE"::equals).hasSize(1);
    }

    @Test
    @DisplayName("nieznany wynik, bota juz nie ma: kontrola w tle widzi konferencje i kolejkuje pod RLS")
    void unconfirmedRedirectConfirmedInBackground() {
        BotCall call = callTheBot();
        doThrow(new TelephonyAdapter.CallStateUnknownException(call.callSid, "no answer", null))
                .when(twilio).redirectCall(any(), anyString(), anyString());
        assertThat(escalate(call.token)).isEqualTo("unconfirmed");

        doReturn(true).when(twilio).hasActiveConference(POC_TENANT, "contact-" + call.contactId);
        // runs on this thread, which has no tenant of its own - like a scheduler thread
        scheduledByTheEscalation().forEach(Runnable::run);

        assertThat(status(call.contactId)).isEqualTo("QUEUED");
        assertThat(published(call.contactId)).hasSize(1);
        assertThat(voicebotMetadata(call.contactId).path("outcome").asString()).isEqualTo("ESCALATED");
        assertThat(openStages(call.contactId)).containsExactly("QUEUE");
    }

    // =========================================================================
    // Calls that end with the bot
    // =========================================================================

    @Test
    @DisplayName("bot konczy rozmowe: Hangup, COMPLETED przetrwa StatusCallback, post-call zachowuje COMPLETED_BY_BOT")
    void endedByTheBot() {
        BotCall call = callTheBot();
        ELEVENLABS.conversation(call.conversationId, "processing", "end_call tool was called.");

        assertThat(streamEnd(call)).contains("<Hangup/>").doesNotContain("<Conference");
        // already here: the status callback below closes the stages too
        assertThat(status(call.contactId)).isEqualTo("COMPLETED");
        assertThat(openStages(call.contactId)).isEmpty();
        useDeploymentDatabaseRole();
        statusCallback(call, "completed");
        assertThat(postCall(call).statusCode()).isEqualTo(200);

        assertThat(status(call.contactId)).isEqualTo("COMPLETED");
        assertThat(openStages(call.contactId)).isEmpty();
        assertThat(voicebotMetadata(call.contactId).path("outcome").asString()).isEqualTo("COMPLETED_BY_BOT");
        assertThat(transcripts(call.contactId)).hasSize(1);
        assertThat(published(call.contactId)).isEmpty();
    }

    @Test
    @DisplayName("klient rozlacza sie w trakcie bota: ABANDONED; spozniony escalate nic nie robi, post-call zapisuje transkrypt")
    void callerHangsUpDuringTheBot() {
        BotCall call = callTheBot();
        useDeploymentDatabaseRole();

        statusCallback(call, "completed");
        assertThat(status(call.contactId)).isEqualTo("ABANDONED");
        assertThat(openStages(call.contactId)).isEmpty();

        assertThat(escalate(call.token)).isEqualTo("failed");
        verify(twilio, never()).redirectCall(any(), anyString(), anyString());
        assertThat(published(call.contactId)).isEmpty();

        assertThat(postCall(call).statusCode()).isEqualTo(200);
        assertThat(transcripts(call.contactId)).hasSize(1);
        assertThat(status(call.contactId)).isEqualTo("ABANDONED");
    }

    @Test
    @DisplayName("koniec konferencji po eskalacji (porzucenie kolejki): ABANDONED, jak dla zwyklego polaczenia")
    void conferenceEndAbandonsTheEscalatedCaller() {
        BotCall call = callTheBot();
        assertThat(escalate(call.token)).isEqualTo("transferred");
        useDeploymentDatabaseRole();

        assertThat(twilioPost("/api/telephony/webhook/twilio/conference?tenantId=" + POC_TENANT, Map.of(
                "FriendlyName", "contact-" + call.contactId, "ConferenceStatus", "completed",
                "StatusCallbackEvent", "conference-end")).statusCode()).isEqualTo(204);

        assertThat(status(call.contactId)).isEqualTo("ABANDONED");
    }

    // Found by BE-309, not fixed here (latent: needs a database role that is subject to RLS).
    @Test
    @Disabled("BUG: ContactRepository#updateContactStatusIfNotTerminal does not set the tenant in the database, so "
              + "under an RLS role it fails with 'invalid input syntax for type uuid' and the rest of the status "
              + "callback (stage closing, hang-up event) is skipped. No effect with the BYPASSRLS role of the "
              + "deployment. Enable with the fix.")
    @DisplayName("BUG: StatusCallback pod rola RLS - klient rozlaczajacy sie w bocie ma byc ABANDONED")
    void statusCallbackUnderRlsRoleAbandonsTheCaller() {
        BotCall call = callTheBot();

        statusCallback(call, "completed");

        assertThat(status(call.contactId)).isEqualTo("ABANDONED");
        assertThat(openStages(call.contactId)).isEmpty();
    }

    // =========================================================================
    // Twilio repeats the voice webhook (it did not get the first answer)
    // =========================================================================

    @Test
    @DisplayName("ponowione /voice: druga odpowiedz laczy z botem, a escalate z jej sesji kolejkuje dokladnie raz")
    void repeatedVoiceWebhookStillReachesTheBot() {
        RetriedCall call = callTheBotTwice();

        assertThat(call.retry.voiceTwiml).contains("<Connect><Stream");
        assertThat(call.retry.token).isNotEqualTo(call.firstToken);
        assertThat(escalate(call.retry.token)).isEqualTo("transferred");

        verify(twilio, times(1)).redirectCall(eq(POC_TENANT), eq(call.retry.callSid), anyString());
        assertThat(status(call.retry.contactId)).isEqualTo("QUEUED");
        assertThat(published(call.retry.contactId)).hasSize(1);
    }

    @Test
    @DisplayName("ponowione /voice - jeden kontakt na CallSid, ta sama konferencja dla klienta i konsultanta")
    void repeatedVoiceWebhookKeepsOneContact() {
        RetriedCall call = callTheBotTwice();
        assertThat(escalate(call.retry.token)).isEqualTo("transferred");
        ArgumentCaptor<String> callerTwiml = ArgumentCaptor.forClass(String.class);
        verify(twilio).redirectCall(eq(POC_TENANT), eq(call.retry.callSid), callerTwiml.capture());
        // answerCall dials the consultant into the conference of the call session's contact
        UUID consultantContact = twilio.getSession(call.retry.callSid).orElseThrow().getContactId();
        useDeploymentDatabaseRole();
        statusCallback(call.retry, "completed");

        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(contactsOf(call.retry.callSid)).as("contacts of the call").hasSize(1);
            softly.assertThat(callerTwiml.getValue()).as("conference of the caller")
                    .contains(">contact-" + consultantContact + "</Conference>");
            softly.assertThat(contactsOf(call.retry.callSid)).as("statuses after the hang-up")
                    .extracting(this::status).containsOnly("ABANDONED");
        });
    }

    @Test
    @DisplayName("BE-317: rownolegle duplikaty /voice tego samego CallSid daja jeden kontakt")
    void parallelVoiceWebhooksKeepOneContact() throws Exception {
        String callSid = newCallSid();
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            List<Future<String>> twiml = new java.util.ArrayList<>();
            for (int i = 0; i < 6; i++) {
                twiml.add(pool.submit(() -> voice(POC_TENANT, POC_NUMBER, callSid)));
            }
            for (Future<String> f : twiml) {
                assertThat(f.get(30, TimeUnit.SECONDS)).contains("<Connect><Stream");
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(contactsOf(callSid)).hasSize(1);
    }

    @Test
    @DisplayName("BE-317: rozne CallSid od tego samego numeru dzwoniacego nadal daja osobne kontakty")
    void differentCallSidsOfOneCallerKeepSeparateContacts() {
        String first = newCallSid();
        String second = newCallSid();

        voice(POC_TENANT, POC_NUMBER, first);
        voice(POC_TENANT, POC_NUMBER, second);

        assertThat(contactsOf(first)).hasSize(1);
        assertThat(contactsOf(second)).hasSize(1);
        assertThat(contactsOf(first)).isNotEqualTo(contactsOf(second));
    }

    @Test
    @DisplayName("BE-317: ponowione /voice na sciezce bez bota (Record/Whisper) tez daje jeden kontakt")
    void repeatedVoiceWithoutTheBotKeepsOneContact() {
        String callSid = newCallSid();

        voice(OTHER_TENANT, OTHER_NUMBER, callSid);
        String retry = voice(OTHER_TENANT, OTHER_NUMBER, callSid);

        assertThat(retry).contains("<Record");
        assertThat(contactsOf(callSid)).hasSize(1);
    }

    /** @param retry the call as seen after the repeated request */
    private record RetriedCall(String firstToken, BotCall retry) {}

    private RetriedCall callTheBotTwice() {
        BotCall first = callTheBot();
        String twiml = voice(POC_TENANT, POC_NUMBER, first.callSid);
        assertThat(ELEVENLABS.registerCalls).hasSize(2);
        List<UUID> contacts = contactsOf(first.callSid);
        return new RetriedCall(first.token, new BotCall(first.callSid, contacts.getLast(),
                token(ELEVENLABS.registerCalls.getLast()), ELEVENLABS.lastConversationId, twiml));
    }

    // =========================================================================
    // BE-328: limit of concurrent bot calls
    // =========================================================================

    /** Limit of the PoC tenant ({@code null} = none, 0 = paused); the configuration cache is dropped at once. */
    private void setLimit(Integer limit) {
        db.update("UPDATE tenant_voicebot_config SET max_concurrent_calls = ? WHERE tenant_id = ?", limit, POC_TENANT);
        configProvider.invalidate(POC_TENANT);
    }

    /** Slots live in the Redis shared by the whole test JVM: only the PoC tenant's own and the global set are touched. */
    private void clearBotSlots() {
        redis.delete(List.of(com.contactcenter.domain.voicebot.VoicebotSlotServiceImpl.TENANT_KEY_PREFIX + POC_TENANT,
                com.contactcenter.domain.voicebot.VoicebotSlotServiceImpl.GLOBAL_KEY));
    }

    private long activeBotCalls() {
        return slots.activeCount(POC_TENANT).orElseThrow();
    }

    @Test
    @DisplayName("BE-328: limit 1, druga rozmowa: komunikat o zajetosci, kolejka (QUEUED), ZERO zadan register-call, bot_skipped_reason=CAPACITY")
    void capacityReachedQueuesTheCaller() {
        setLimit(1);
        BotCall first = callTheBot();
        assertThat(activeBotCalls()).isEqualTo(1);
        String callSid = newCallSid();

        String twiml = voice(POC_TENANT, POC_NUMBER, callSid);

        UUID contact = contactOf(callSid);
        assertThat(twiml).contains("Asystent głosowy jest teraz zajęty", "contact-" + contact)
                .doesNotContain("<Record", "<Connect>");
        assertThat(ELEVENLABS.registerCalls).as("no request to ElevenLabs for the refused call").hasSize(1);
        assertThat(status(contact)).isEqualTo("QUEUED");
        assertThat(published(contact)).hasSize(1);
        assertThat(openStages(contact)).containsExactly("QUEUE");
        JsonNode metadata = voicebotMetadata(contact);
        assertThat(metadata.path("outcome").asString()).isEqualTo("FALLBACK");
        assertThat(metadata.path("bot_skipped_reason").asString()).isEqualTo("CAPACITY");
        // the call in progress is untouched and the refused one holds no slot
        assertThat(activeBotCalls()).isEqualTo(1);
        assertThat(status(first.contactId)).isEqualTo("IVR");
        verify(twilio, never()).redirectCall(any(), anyString(), anyString());
    }

    @Test
    @DisplayName("BE-328: limit 0 (bot wstrzymany): kolejka z komunikatem neutralnym, bez register-call, bot_skipped_reason=PAUSED")
    void pausedBotQueuesEveryone() {
        setLimit(0);
        String callSid = newCallSid();

        String twiml = voice(POC_TENANT, POC_NUMBER, callSid);

        UUID contact = contactOf(callSid);
        assertThat(twiml).contains("Łączymy z konsultantem, proszę czekać.", "contact-" + contact)
                .doesNotContain("zajęty", "niedostępny", "<Record", "<Connect>");
        assertThat(ELEVENLABS.registerCalls).isEmpty();
        assertThat(status(contact)).isEqualTo("QUEUED");
        assertThat(voicebotMetadata(contact).path("bot_skipped_reason").asString()).isEqualTo("PAUSED");
        assertThat(activeBotCalls()).isZero();
    }

    @Test
    @DisplayName("BE-328: bez limitu tenanta (NULL) i bez sufitu bot obsluguje wszystkie rownolegle rozmowy jak dotad")
    void noLimitMeansNoCap() {
        setLimit(null);
        for (int i = 0; i < 3; i++) {
            String twiml = voice(POC_TENANT, POC_NUMBER, newCallSid());
            assertThat(twiml).contains("<Connect><Stream");
        }
        assertThat(ELEVENLABS.registerCalls).hasSize(3);
        assertThat(activeBotCalls()).isEqualTo(3);
    }

    @Test
    @DisplayName("BE-328: ponowione /voice tego samego CallSid nie zajmuje drugiego slotu (limit 1 nie odrzuca wlasnej rozmowy)")
    void repeatedVoiceDoesNotTakeASecondSlot() {
        setLimit(1);

        RetriedCall call = callTheBotTwice();

        assertThat(call.retry.voiceTwiml).contains("<Connect><Stream");
        assertThat(activeBotCalls()).isEqualTo(1);
    }

    @Test
    @DisplayName("BE-328: zwolnienie po zwyklym zakonczeniu (stream-end + end_call): licznik 0, nastepna rozmowa trafia do bota")
    void slotReleasedAfterNormalEnd() {
        setLimit(1);
        BotCall call = callTheBot();
        ELEVENLABS.conversation(call.conversationId, "done", "end_call tool was called.");
        assertThat(activeBotCalls()).isEqualTo(1);

        assertThat(streamEnd(call)).contains("<Hangup");

        assertThat(activeBotCalls()).isZero();
        assertThat(voice(POC_TENANT, POC_NUMBER, newCallSid())).contains("<Connect><Stream");
    }

    @Test
    @DisplayName("BE-328: zwolnienie po udanej eskalacji do konsultanta")
    void slotReleasedAfterEscalation() {
        setLimit(1);
        BotCall call = callTheBot();

        assertThat(escalate(call.token)).isEqualTo("transferred");

        assertThat(activeBotCalls()).isZero();
    }

    @Test
    @DisplayName("BE-328: zwolnienie po nieudanym register-call (500 i 401), takze gdy ponowienie tez zawiodlo")
    void slotReleasedAfterRegisterFailure() {
        setLimit(1);
        ELEVENLABS.registerStatus = 500;
        voice(POC_TENANT, POC_NUMBER, newCallSid());
        assertThat(activeBotCalls()).isZero();

        ELEVENLABS.registerStatus = 401;
        voice(POC_TENANT, POC_NUMBER, newCallSid());
        assertThat(activeBotCalls()).isZero();

        ELEVENLABS.registerStatus = 200;
        assertThat(voice(POC_TENANT, POC_NUMBER, newCallSid())).contains("<Connect><Stream");
    }

    @Test
    @DisplayName("BE-328: post-call (zabezpieczenie bez stream-end) zwalnia slot, powtorna dostawa nic nie psuje")
    void slotReleasedByPostCall() {
        setLimit(2);
        BotCall call = callTheBot();
        assertThat(activeBotCalls()).isEqualTo(1);

        assertThat(postCall(call).statusCode()).isEqualTo(200);
        assertThat(postCall(call).statusCode()).isEqualTo(200);

        assertThat(activeBotCalls()).isZero();
    }

    @Test
    @DisplayName("BE-328: status Twilio 'completed' (rozlaczenie w trakcie rozmowy z botem) zwalnia slot")
    void slotReleasedByTwilioStatus() {
        setLimit(1);
        BotCall call = callTheBot();
        useDeploymentDatabaseRole();

        statusCallback(call, "completed");

        assertThat(activeBotCalls()).isZero();
    }

    @Test
    @DisplayName("BE-328: statusy Twilio w toku (ringing, in-progress) NIE zwalniaja slotu")
    void inProgressTwilioStatusesDoNotRelease() {
        setLimit(1);
        BotCall call = callTheBot();
        useDeploymentDatabaseRole();

        statusCallback(call, "ringing");
        statusCallback(call, "in-progress");

        assertThat(activeBotCalls()).isEqualTo(1);
    }

    @Test
    @DisplayName("BE-328: status Twilio BEZ tenantId w URL nie zwalnia slotu (udokumentowana luka; zabezpieczenie: stream-end, post-call, TTL)")
    void twilioStatusWithoutTenantIdDoesNotRelease() {
        setLimit(1);
        BotCall call = callTheBot();
        useDeploymentDatabaseRole();

        twilioPost("/api/telephony/webhook/twilio", Map.of("CallSid", call.callSid, "CallStatus", "completed",
                "From", CALLER, "To", POC_NUMBER, "Direction", "inbound"));

        assertThat(activeBotCalls()).isEqualTo(1);
        // the backstops still work
        assertThat(postCall(call).statusCode()).isEqualTo(200);
        assertThat(activeBotCalls()).isZero();
    }

    @Test
    @DisplayName("BE-328: seria rozmow konczonych roznymi drogami: licznik wraca do 0")
    void counterReturnsToZeroAfterASeriesOfCalls() {
        setLimit(3);
        BotCall escalated = callTheBot();
        ELEVENLABS.registerCalls.clear();
        BotCall ended = callTheBotAgain();
        ELEVENLABS.registerCalls.clear();
        BotCall postCalled = callTheBotAgain();
        assertThat(activeBotCalls()).isEqualTo(3);

        escalate(escalated.token);
        ELEVENLABS.conversation(ended.conversationId, "done", "end_call tool was called.");
        streamEnd(ended);
        postCall(postCalled);

        assertThat(activeBotCalls()).isZero();
        assertThat(slots.activeCountGlobal()).hasValue(0);
    }

    private BotCall callTheBotAgain() {
        String callSid = newCallSid();
        String twiml = voice(POC_TENANT, POC_NUMBER, callSid);
        assertThat(ELEVENLABS.registerCalls).as("register-call, TwiML: %s", twiml).hasSize(1);
        return new BotCall(callSid, contactOf(callSid), token(ELEVENLABS.registerCalls.getFirst()),
                ELEVENLABS.lastConversationId, twiml);
    }

    @Test
    @DisplayName("BE-328: awaria Redis (licznik niedostepny): kolejka z komunikatem o niedostepnosci, bez register-call i bez 5xx dla Twilio")
    void slotServiceUnavailableGoesToTheQueue() {
        setLimit(5);
        org.mockito.Mockito.doReturn(VoicebotSlotService.Acquisition.UNAVAILABLE).when(slots)
                .acquire(any(), anyString(), any());
        String callSid = newCallSid();

        String twiml = voice(POC_TENANT, POC_NUMBER, callSid);

        UUID contact = contactOf(callSid);
        assertThat(twiml).contains("chwilowo niedostępny", "contact-" + contact).doesNotContain("<Connect>");
        assertThat(ELEVENLABS.registerCalls).isEmpty();
        assertThat(status(contact)).isEqualTo("QUEUED");
        assertThat(voicebotMetadata(contact).has("bot_skipped_reason")).isFalse();
    }

    // =========================================================================
    // Tenant isolation and authentication
    // =========================================================================

    @Test
    @DisplayName("inny tenant przy wlaczonym PoC: sciezka Record/Whisper, zadnego zadania do ElevenLabs")
    void otherTenantKeepsTheRecordPath() {
        String callSid = newCallSid();

        String twiml = voice(OTHER_TENANT, OTHER_NUMBER, callSid);

        assertThat(twiml).contains("<Record", "voicebot-recording").doesNotContain("<Connect>", "<Conference");
        assertThat(ELEVENLABS.registerCalls).isEmpty();
    }

    @Test
    @DisplayName("bez poprawnego sekretu lub podpisu nic sie nie zmienia, CallSid obcego tenanta -> przeprosiny, niepodpisany koniec strumienia -> 403")
    void unauthenticatedRequestsHaveNoEffect() {
        BotCall call = callTheBot();
        String escalateBody = escalateBody(call.token);

        assertThat(send(json("/api/webhooks/elevenlabs/tools/escalate", escalateBody)).statusCode()).isEqualTo(401);
        assertThat(send(json("/api/webhooks/elevenlabs/tools/escalate", escalateBody)
                .header("X-CC-Tool-Secret", WEBHOOK_SECRET)).statusCode()).isEqualTo(401);
        assertThat(send(json("/api/webhooks/elevenlabs/post-call", postCallBody(call))
                .header("ElevenLabs-Signature", elevenLabsSignature("another body"))).statusCode()).isEqualTo(401);
        String streamEndPath = "/api/telephony/webhook/twilio/voicebot-stream-end?tenantId=";
        // signed by Twilio, but the CallSid belongs to another tenant's session (BE-324): apology, no effect
        HttpResponse<String> foreignCall = twilioPost(streamEndPath + OTHER_TENANT, Map.of("CallSid", call.callSid));
        assertThat(foreignCall.statusCode()).isEqualTo(200);
        assertThat(foreignCall.body()).contains("<Hangup/>").doesNotContain("<Dial", "<Conference");
        assertThat(send(form(streamEndPath + POC_TENANT, "CallSid=" + call.callSid)).statusCode()).isEqualTo(403);

        verify(twilio, never()).redirectCall(any(), anyString(), anyString());
        assertThat(status(call.contactId)).isEqualTo("IVR");
        assertThat(published(call.contactId)).isEmpty();
        assertThat(transcripts(call.contactId)).isEmpty();
        assertThat(voicebotMetadata(call.contactId).has("outcome")).isFalse();
    }

    // =========================================================================
    // BE-336: outputs of the VOICEBOT node
    // =========================================================================

    /** Replaces the tenant's tree for one test: the bot node with all three outputs wired. */
    private void useTreeWithOutputs(String next, String escalate, String fallback) {
        String queueNode = "{\"node_id\":\"q\",\"type\":\"QUEUE_TRANSFER\",\"queue_id\":\"" + POC_QUEUE + "\"}";
        String definition = """
                {"entry_node_id":"bot","nodes":[
                 {"node_id":"bot","type":"VOICEBOT","prompt":"Dzien dobry","queue_id":"%s","options":[
                   {"key":"next","next_node_id":"%s"},{"key":"escalate","next_node_id":"%s"},
                   {"key":"fallback","next_node_id":"%s"}]},
                 {"node_id":"menu","type":"MENU","prompt":"Wybierz jeden","options":[
                   {"key":"1","next_node_id":"info"},{"key":"9","next_node_id":"bot"}]},
                 {"node_id":"info","type":"PLAY_AUDIO","prompt":"Komunikat","options":[
                   {"key":"next","next_node_id":"q"}]},
                 {"node_id":"bye","type":"HANGUP","prompt":"Po godzinach"},
                 {"node_id":"say","type":"PLAY_AUDIO","prompt":"Informacja","options":[
                   {"key":"next","next_node_id":"menu"}]},
                 %s]}""".formatted(POC_QUEUE, next, escalate, fallback, queueNode);
        db.update("UPDATE ivr_tree SET definition = ?::jsonb WHERE tenant_id = ?", definition, POC_TENANT);
    }

    private void endCall(BotCall call) {
        ELEVENLABS.conversation(call.conversationId, "done", "end_call tool was called.");
    }

    private String dtmf(BotCall call, String digit) {
        HttpResponse<String> response = twilioPost("/api/telephony/webhook/twilio/dtmf?tenantId=" + POC_TENANT
                + "&callId=" + call.callSid, Map.of("CallSid", call.callSid, "Digits", digit));
        assertThat(response.statusCode()).isEqualTo(200);
        return response.body();
    }

    @Test
    @DisplayName("BE-336: end_call z wyjsciem next - menu zamiast rozlaczenia, potem kolejka; powtorzenia nic nie robia")
    void nextOutput() {
        useTreeWithOutputs("menu", "info", "info");
        BotCall call = callTheBot();
        assertThat(call.voiceTwiml).contains("<Say language=\"pl-PL\">Dzien dobry</Say><Connect>");
        assertThat(redis.getExpire("ivr:session:" + call.callSid)).isGreaterThan(Duration.ofMinutes(40).toSeconds());
        endCall(call);

        String menu = streamEnd(call);

        assertThat(menu).contains("<Gather", "Wybierz jeden");
        assertThat(activeBotCalls()).isZero();
        assertThat(status(call.contactId)).isEqualTo("IVR");
        assertThat(openStages(call.contactId)).containsExactly("IVR");
        assertThat(voicebotMetadata(call.contactId).path("outcome").asString()).isEqualTo("COMPLETED_BY_BOT");
        assertThat(streamEnd(call)).isEqualTo(menu);
        // a late tool call must not take the caller out of the menu
        assertThat(escalate(call.token)).isEqualTo("transferred");
        verify(twilio, never()).redirectCall(any(), anyString(), anyString());

        useDeploymentDatabaseRole();
        String wait = dtmf(call, "1");

        assertThat(wait).contains("<Say language=\"pl-PL\">Komunikat</Say>", "contact-" + call.contactId);
        assertThat(status(call.contactId)).isEqualTo("QUEUED");
        assertThat(published(call.contactId)).hasSize(1);
        assertThat(openStages(call.contactId)).containsExactly("QUEUE");
        assertThat(stages(call.contactId)).extracting(Stage::name)
                .containsExactlyInAnyOrder("IVR", "VOICEBOT", "QUEUE");
        streamEnd(call);
        assertThat(published(call.contactId)).isEmpty();
        assertThat(postCall(call).statusCode()).isEqualTo(200);
        assertThat(transcripts(call.contactId)).hasSize(1);
        assertThat(voicebotMetadata(call.contactId).path("cost").asInt()).isEqualTo(296);
    }

    /** The session the caller was sent to by the previous answer (the TwiML carries the new register-call result). */
    private BotCall nextSession(BotCall previous, String twiml, int registerCallsSoFar) {
        assertThat(ELEVENLABS.registerCalls).as("register-call, TwiML: %s", twiml).hasSize(registerCallsSoFar);
        assertThat(twiml).contains("<Connect>");
        return new BotCall(previous.callSid, previous.contactId, token(ELEVENLABS.registerCalls.getLast()),
                ELEVENLABS.lastConversationId, twiml);
    }

    private List<JsonNode> voicebotStages(UUID contact) {
        return stages(contact).stream().filter(s -> "VOICEBOT".equals(s.name()))
                .map(s -> JSON.readTree(s.metadata())).toList();
    }

    // =========================================================================
    // BE-341: the caller hangs up in the IVR after the bot
    // =========================================================================

    @ParameterizedTest(name = "wyjscie next do wezla {0}")
    @ValueSource(strings = {"menu", "say"})
    @DisplayName("BE-341: next -> menu / komunikat -> rozlaczenie: COMPLETED (obsluzony przez bota), takze po powtorce i spoznieniu")
    void hangUpAfterNextIsHandledByTheBot(String target) {
        useTreeWithOutputs(target, "menu", "menu");
        BotCall call = callTheBot();
        endCall(call);
        assertThat(streamEnd(call)).contains("Wybierz jeden");
        useDeploymentDatabaseRole();

        statusCallback(call, "completed");

        assertThat(status(call.contactId)).isEqualTo("COMPLETED");
        assertThat(openStages(call.contactId)).isEmpty();
        assertThat(voicebotMetadata(call.contactId).path("outcome").asString()).isEqualTo("COMPLETED_BY_BOT");
        Object endedAt = endedAt(call.contactId);
        statusCallback(call, "completed");
        forgetCallSessions(call);
        statusCallback(call, "completed");
        assertThat(status(call.contactId)).isEqualTo("COMPLETED");
        assertThat(endedAt(call.contactId)).isEqualTo(endedAt);
        assertThat(published(call.contactId)).isEmpty();
    }

    @Test
    @DisplayName("BE-341: pierwszy status dopiero po wygasnieciu sesji w Redis - rozstrzyga baza: next obsluzony, escalate porzucony")
    void lateStatusCallbackWithoutSessions() {
        useTreeWithOutputs("menu", "menu", "menu");
        BotCall handled = callTheBot();
        endCall(handled);
        streamEnd(handled);
        ELEVENLABS.reset();
        BotCall escalated = callTheBot();
        assertThat(escalate(escalated.token)).isEqualTo("transferred");
        streamEnd(escalated);
        forgetCallSessions(handled);
        forgetCallSessions(escalated);
        useDeploymentDatabaseRole();

        statusCallback(handled, "completed");
        statusCallback(escalated, "completed");

        assertThat(status(handled.contactId)).isEqualTo("COMPLETED");
        assertThat(status(escalated.contactId)).isEqualTo("ABANDONED");
        statusCallback(escalated, "completed");
        assertThat(status(escalated.contactId)).isEqualTo("ABANDONED");
    }

    @ParameterizedTest(name = "wyjscie escalate do wezla {0}")
    @ValueSource(strings = {"menu", "say"})
    @DisplayName("BE-341: escalate -> menu / komunikat -> rozlaczenie: ABANDONED")
    void hangUpAfterEscalateIsAbandoned(String target) {
        useTreeWithOutputs("menu", target, "menu");
        BotCall call = callTheBot();
        assertThat(escalate(call.token)).isEqualTo("transferred");
        assertThat(streamEnd(call)).contains("Wybierz jeden");
        useDeploymentDatabaseRole();

        statusCallback(call, "completed");
        statusCallback(call, "completed");

        assertThat(status(call.contactId)).isEqualTo("ABANDONED");
    }

    @Test
    @DisplayName("BE-341: next -> bot ponownie -> escalate -> rozlaczenie: ABANDONED")
    void escalationAfterNextIsAbandoned() {
        useTreeWithOutputs("menu", "menu", "menu");
        BotCall first = callTheBot();
        endCall(first);
        streamEnd(first);
        useDeploymentDatabaseRole();
        BotCall second = nextSession(first, dtmf(first, "9"), 2);
        assertThat(escalate(second.token)).isEqualTo("transferred");
        assertThat(streamEnd(second)).contains("Wybierz jeden");

        statusCallback(second, "completed");

        assertThat(status(second.contactId)).isEqualTo("ABANDONED");
    }

    @Test
    @DisplayName("BE-341: escalate -> bot ponownie -> next -> rozlaczenie: COMPLETED")
    void nextAfterEscalationIsHandled() {
        useTreeWithOutputs("menu", "menu", "menu");
        BotCall first = callTheBot();
        assertThat(escalate(first.token)).isEqualTo("transferred");
        streamEnd(first);
        useDeploymentDatabaseRole();
        BotCall second = nextSession(first, dtmf(first, "9"), 2);
        endCall(second);
        assertThat(streamEnd(second)).contains("Wybierz jeden");

        statusCallback(second, "completed");

        assertThat(status(second.contactId)).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("BE-341: rozlaczenie w trakcie drugiej sesji bota (po next): ABANDONED, ostatnia sesja nie ma wyjscia")
    void hangUpDuringTheSecondSessionIsAbandoned() {
        useTreeWithOutputs("menu", "menu", "menu");
        BotCall first = callTheBot();
        endCall(first);
        streamEnd(first);
        useDeploymentDatabaseRole();
        BotCall second = nextSession(first, dtmf(first, "9"), 2);

        statusCallback(second, "completed");

        assertThat(status(second.contactId)).isEqualTo("ABANDONED");
    }

    @Test
    @DisplayName("BE-341: fallback -> menu -> rozlaczenie: ABANDONED, jak dotad")
    void hangUpAfterFallbackIsUnchanged() {
        useTreeWithOutputs("menu", "menu", "menu");
        BotCall call = callTheBot();
        ELEVENLABS.conversation(call.conversationId, "done", "Error: provider failure");
        assertThat(streamEnd(call)).contains("Wybierz jeden");
        useDeploymentDatabaseRole();

        statusCallback(call, "completed");

        assertThat(status(call.contactId)).isEqualTo("ABANDONED");
    }

    @ParameterizedTest(name = "bot pominiety: {0}")
    @CsvSource({"TENANT_LIMIT, CAPACITY", "PAUSED, PAUSED"})
    @DisplayName("BE-341: next -> bot pominiety (limit / pauza) -> fallback -> rozlaczenie: ABANDONED, mimo wczesniejszego next")
    void hangUpAfterASkippedBotIsAbandoned(VoicebotSlotService.Acquisition refusal, String reason) {
        useTreeWithOutputs("menu", "menu", "menu");
        BotCall call = callTheBot();
        endCall(call);
        streamEnd(call);
        useDeploymentDatabaseRole();
        doReturn(refusal).when(slots).acquire(any(), anyString(), any());
        assertThat(dtmf(call, "9")).contains("Wybierz jeden").doesNotContain("<Connect>");
        assertThat(ELEVENLABS.registerCalls).hasSize(1);
        assertThat(voicebotStages(call.contactId)).extracting(stage -> stage.path("bot_skipped_reason").asString(""))
                .contains(reason);
        assertThat(status(call.contactId)).isEqualTo("IVR");

        statusCallback(call, "completed");

        assertThat(status(call.contactId)).isEqualTo("ABANDONED");
    }

    @Test
    @DisplayName("BE-341: next -> menu -> kolejka -> rozlaczenie: porzucenie w kolejce bez zmian")
    void queueAbandonmentAfterNextIsUnchanged() {
        useTreeWithOutputs("menu", "info", "info");
        BotCall call = callTheBot();
        endCall(call);
        streamEnd(call);
        useDeploymentDatabaseRole();
        assertThat(dtmf(call, "1")).contains("contact-" + call.contactId);

        statusCallback(call, "completed");

        assertThat(status(call.contactId)).isEqualTo("ABANDONED");
    }

    /** As after the TTL of the Redis keys: the late status callback finds neither the call nor the IVR session. */
    private void forgetCallSessions(BotCall call) {
        redis.delete(List.of("call-session:" + call.callSid, "ivr:session:" + call.callSid));
    }

    private Object endedAt(UUID contact) {
        return db.queryForObject("SELECT ended_at FROM contact WHERE contact_id = ?", Object.class, contact);
    }

    @Test
    @DisplayName("BE-339: powrot do bota przez menu - druga i trzecia sesja, czwarte wejscie idzie do kolejki bez register-call")
    void backToTheBotStartsNewSessions() {
        useTreeWithOutputs("menu", "info", "info");
        BotCall first = callTheBot();
        endCall(first);
        assertThat(streamEnd(first)).contains("Wybierz jeden");
        useDeploymentDatabaseRole();

        BotCall second = nextSession(first, dtmf(first, "9"), 2);
        assertThat(second.voiceTwiml).contains("session=2");
        assertThat(activeBotCalls()).isEqualTo(1);
        endCall(second);
        assertThat(streamEnd(second)).contains("Wybierz jeden");
        assertThat(activeBotCalls()).isZero();

        BotCall third = nextSession(second, dtmf(second, "9"), 3);
        assertThat(third.voiceTwiml).contains("session=3");
        endCall(third);
        assertThat(streamEnd(third)).contains("Wybierz jeden");

        assertThat(dtmf(third, "9")).contains("contact-" + first.contactId).doesNotContain("<Connect>", "<Record");
        assertThat(ELEVENLABS.registerCalls).hasSize(3);
        assertThat(status(first.contactId)).isEqualTo("QUEUED");
        assertThat(published(first.contactId)).hasSize(1);
        assertThat(voicebotStages(first.contactId)).extracting(n -> n.path("bot_session").asInt())
                .containsExactlyInAnyOrder(1, 2, 3);
        assertThat(activeBotCalls()).isZero();
    }

    @Test
    @DisplayName("BE-339: spozniona koniec-strumienia, escalate i save_data sesji 1 nie ruszaja sesji 2")
    void lateRequestsOfAnEarlierSession() {
        useTreeWithOutputs("menu", "info", "info");
        BotCall first = callTheBot();
        endCall(first);
        streamEnd(first);
        useDeploymentDatabaseRole();
        BotCall second = nextSession(first, dtmf(first, "9"), 2);

        // a late retry of the first stream end must not take the second session's slot or move the call
        String late = streamEnd(first);
        assertThat(late).doesNotContain("<Conference", "contact-" + first.contactId);
        assertThat(activeBotCalls()).isEqualTo(1);

        assertThat(escalate(first.token)).isEqualTo("ignored");
        assertThat(saveData(first, Map.of("numer", "X-1"))).isEqualTo("ignored");
        verify(twilio, never()).redirectCall(any(), anyString(), anyString());
        assertThat(status(first.contactId)).isEqualTo("IVR");

        // the second session still ends normally
        endCall(second);
        assertThat(streamEnd(second)).contains("Wybierz jeden");
        assertThat(activeBotCalls()).isZero();
    }

    @Test
    @DisplayName("BE-339: transkrypcje sesji sa osobne, uporzadkowane i nie dubluja sie przy ponowieniu webhooka")
    void transcriptsPerSession() {
        useTreeWithOutputs("menu", "info", "info");
        BotCall first = callTheBot();
        endCall(first);
        streamEnd(first);
        useDeploymentDatabaseRole();
        BotCall second = nextSession(first, dtmf(first, "9"), 2);
        endCall(second);
        streamEnd(second);

        assertThat(postCall(second).statusCode()).isEqualTo(200);
        assertThat(postCall(first).statusCode()).isEqualTo(200);
        assertThat(postCall(first).statusCode()).isEqualTo(200);
        assertThat(postCall(second).statusCode()).isEqualTo(200);

        assertThat(transcripts(first.contactId)).hasSize(2);
        List<JsonNode> stages = voicebotStages(first.contactId);
        assertThat(stages).hasSize(2);
        assertThat(stages).allSatisfy(n -> assertThat(n.path("cost").asInt()).isEqualTo(296));
    }

    @Test
    @DisplayName("BE-339: fallback do bota bez wejscia rozmowcy - kolejka; po wyborze z menu bot startuje ponownie")
    void fallbackBackToTheBot() {
        useTreeWithOutputs("bye", "bye", "bot");
        ELEVENLABS.registerStatus = 401;
        String callSid = newCallSid();
        assertThat(voice(POC_TENANT, POC_NUMBER, callSid)).contains("contact-" + contactOf(callSid))
                .doesNotContain("<Connect>");
        // the failed attempt counted as the first session, the bot is not tried again without input
        assertThat(ELEVENLABS.registerCalls).hasSize(1);
        assertThat(status(contactOf(callSid))).isEqualTo("QUEUED");

        ELEVENLABS.reset();
        useTreeWithOutputs("bye", "bye", "menu");
        BotCall dropped = callTheBot();
        ELEVENLABS.conversation(dropped.conversationId, "done", "Error: provider failure");
        assertThat(streamEnd(dropped)).contains("Wybierz jeden");
        useDeploymentDatabaseRole();

        BotCall again = nextSession(dropped, dtmf(dropped, "9"), 2);
        assertThat(again.voiceTwiml).contains("session=2");
    }

    @Test
    @DisplayName("BE-339: pominiecie bota (limit 0) nie zuzywa sesji")
    void skippedBotDoesNotConsumeASession() {
        useTreeWithOutputs("menu", "info", "info");
        setLimit(0);
        String callSid = newCallSid();
        assertThat(voice(POC_TENANT, POC_NUMBER, callSid)).contains("contact-" + contactOf(callSid));
        assertThat(ELEVENLABS.registerCalls).isEmpty();
        assertThat(voicebotMetadata(contactOf(callSid)).path("bot_skipped_reason").asString()).isEqualTo("PAUSED");
    }

    @Test
    @DisplayName("BE-336: escalate z wyjsciem - redirect na koniec strumienia, kolejka dopiero w QUEUE_TRANSFER, raz")
    void escalateOutput() {
        useTreeWithOutputs("menu", "info", "info");
        BotCall call = callTheBot();

        assertThat(escalate(call.token)).isEqualTo("transferred");
        assertThat(escalate(call.token)).isEqualTo("transferred");

        ArgumentCaptor<String> redirect = ArgumentCaptor.forClass(String.class);
        verify(twilio, times(1)).redirectCall(eq(POC_TENANT), eq(call.callSid), redirect.capture());
        assertThat(redirect.getValue()).contains(PUBLIC_BASE_URL
                + "/api/telephony/webhook/twilio/voicebot-stream-end?tenantId=" + POC_TENANT)
                .doesNotContain("<Conference");
        assertThat(status(call.contactId)).isEqualTo("IVR");
        assertThat(published(call.contactId)).isEmpty();

        String wait = streamEnd(call);

        assertThat(wait).contains("<Say language=\"pl-PL\">Komunikat</Say>", "contact-" + call.contactId);
        assertThat(streamEnd(call)).isEqualTo(wait);
        assertThat(escalate(call.token)).isEqualTo("transferred");
        assertThat(published(call.contactId)).hasSize(1);
        assertThat(status(call.contactId)).isEqualTo("QUEUED");
        assertThat(openStages(call.contactId)).containsExactly("QUEUE");
        JsonNode metadata = voicebotMetadata(call.contactId);
        assertThat(metadata.path("outcome").asString()).isEqualTo("ESCALATED");
        assertThat(metadata.path("handoff_summary").asString()).isEqualTo("Pyta o fakture");
        assertThat(metadata.path("collected_data").path("numer_zamowienia").asString()).isEqualTo("A-309");
    }

    @Test
    @DisplayName("BE-336: nieznany wynik redirectu na wyjsciu escalate - koniec strumienia i tak obsluguje klienta")
    void escalateOutputWithUnknownRedirect() {
        useTreeWithOutputs("menu", "info", "info");
        BotCall call = callTheBot();
        doThrow(new TelephonyAdapter.CallStateUnknownException(call.callSid, "no answer", null))
                .when(twilio).redirectCall(any(), anyString(), anyString());

        assertThat(escalate(call.token)).isEqualTo("unconfirmed");
        endCall(call);
        assertThat(streamEnd(call)).contains("contact-" + call.contactId).doesNotContain("<Hangup");

        assertThat(escalate(call.token)).isEqualTo("transferred");
        verify(twilio, times(1)).redirectCall(any(), anyString(), anyString());
        assertThat(published(call.contactId)).hasSize(1);
    }

    @Test
    @DisplayName("BE-336: ponowione DTMF z menu do bota - ten sam TwiML agenta, bez kolejki, jedna sesja")
    void repeatedDtmfIntoTheBot() {
        String definition = """
                {"entry_node_id":"menu","nodes":[
                 {"node_id":"menu","type":"MENU","prompt":"Wybierz jeden","options":[
                   {"key":"9","next_node_id":"bot"}]},
                 {"node_id":"bot","type":"VOICEBOT","prompt":"Dzien dobry","queue_id":"%s"}]}""".formatted(POC_QUEUE);
        db.update("UPDATE ivr_tree SET definition = ?::jsonb WHERE tenant_id = ?", definition, POC_TENANT);
        useDeploymentDatabaseRole();
        BotCall menu = new BotCall(newCallSid(), null, null, null, null);
        assertThat(voice(POC_TENANT, POC_NUMBER, menu.callSid)).contains("<Gather");

        String agent = dtmf(menu, "9");

        assertThat(agent).contains("<Connect>");
        assertThat(dtmf(menu, "9")).isEqualTo(agent);
        assertThat(ELEVENLABS.registerCalls).hasSize(1);
        UUID contact = contactOf(menu.callSid);
        assertThat(status(contact)).isEqualTo("IVR");
        assertThat(published(contact)).isEmpty();
        assertThat(activeBotCalls()).isEqualTo(1);
    }

    @Test
    @DisplayName("BE-336: odrzucony redirect na wyjsciu escalate - nic w kolejce, koniec strumienia idzie wyjsciem")
    void escalateOutputWithRejectedRedirect() {
        useTreeWithOutputs("menu", "info", "info");
        BotCall call = callTheBot();
        doThrow(new TelephonyAdapter.TelephonyException(call.callSid, "rejected"))
                .when(twilio).redirectCall(any(), anyString(), anyString());

        assertThat(escalate(call.token)).isEqualTo("failed");
        assertThat(status(call.contactId)).isEqualTo("IVR");
        assertThat(published(call.contactId)).isEmpty();

        endCall(call);
        assertThat(streamEnd(call))
                .contains("<Say language=\"pl-PL\">Komunikat</Say>", "contact-" + call.contactId);
        assertThat(published(call.contactId)).hasSize(1);
        assertThat(voicebotMetadata(call.contactId).path("outcome").asString()).isEqualTo("ESCALATED");
    }

    @Test
    @DisplayName("BE-336: powtorka po awarii za QUEUE_TRANSFER (brak znacznika) - konferencja, nigdy <Hangup/>")
    void retryAfterAPartialFailure() {
        useTreeWithOutputs("q", "info", "info");
        BotCall call = callTheBot();
        endCall(call);
        doThrow(new IllegalStateException("redis down")).when(handoffStore).markResumed(any(), anyInt(), anyString());
        assertThat(streamEnd(call)).contains("contact-" + call.contactId);

        String again = streamEnd(call);

        assertThat(again).contains("contact-" + call.contactId + "</Conference>").doesNotContain("<Hangup");
        assertThat(status(call.contactId)).isEqualTo("QUEUED");
        assertThat(published(call.contactId)).hasSize(1);
    }

    @Test
    @DisplayName("BE-336: dwa rownolegle konce strumienia po escalate - wezel wykonany raz, jedna publikacja")
    void parallelStreamEnd() throws Exception {
        useTreeWithOutputs("menu", "info", "info");
        BotCall call = callTheBot();
        assertThat(escalate(call.token)).isEqualTo("transferred");

        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return streamEnd(call);
                }));
            }
            start.countDown();
            for (Future<String> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS)).contains("contact-" + call.contactId);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(published(call.contactId)).hasSize(1);
        assertThat(stages(call.contactId)).extracting(Stage::name).filteredOn("QUEUE"::equals).hasSize(1);
    }

    @Test
    @DisplayName("BE-336: jawny HANGUP po escalate - rozlaczenie, escalation_unfulfilled, bez kolejki")
    void escalationEndsAtHangup() {
        useTreeWithOutputs("menu", "bye", "info");
        BotCall call = callTheBot();
        assertThat(escalate(call.token)).isEqualTo("transferred");

        assertThat(streamEnd(call)).contains("Po godzinach", "<Hangup/>");

        assertThat(voicebotMetadata(call.contactId).path("escalation_unfulfilled").asBoolean()).isTrue();
        assertThat(status(call.contactId)).isEqualTo("COMPLETED");
        assertThat(published(call.contactId)).isEmpty();
        assertThat(openStages(call.contactId)).isEmpty();
    }

    @Test
    @DisplayName("BE-336: zerwany strumien i nieczytelna rozmowa ida wyjsciem fallback, bez komunikatu o konsultancie")
    void fallbackOutputAfterTheBot() {
        useTreeWithOutputs("bye", "bye", "menu");
        BotCall dropped = callTheBot();
        ELEVENLABS.conversation(dropped.conversationId, "done", "Error: provider failure");

        assertThat(streamEnd(dropped)).contains("Wybierz jeden").doesNotContain("przerwana", "<Conference");

        assertThat(voicebotMetadata(dropped.contactId).path("outcome").asString()).isEqualTo("FALLBACK");
        assertThat(published(dropped.contactId)).isEmpty();

        ELEVENLABS.reset();
        BotCall unreadable = callTheBot();
        assertThat(streamEnd(unreadable)).contains("Wybierz jeden");
    }

    @Test
    @DisplayName("BE-336: blad register-call i limit 0 ida wyjsciem fallback; fallback do bota - kolejka")
    void fallbackOutputAtStart() {
        useTreeWithOutputs("bye", "bye", "menu");
        ELEVENLABS.registerStatus = 401;
        String callSid = newCallSid();

        assertThat(voice(POC_TENANT, POC_NUMBER, callSid)).contains("Wybierz jeden")
                .doesNotContain("Dzien dobry", "niedost", "<Conference", "<Connect>");

        UUID contact = contactOf(callSid);
        assertThat(status(contact)).isEqualTo("IVR");
        assertThat(openStages(contact)).containsExactly("IVR");
        assertThat(published(contact)).isEmpty();

        setLimit(0);
        useTreeWithOutputs("bye", "bye", "bot");
        String loopSid = newCallSid();
        assertThat(voice(POC_TENANT, POC_NUMBER, loopSid)).contains("contact-" + contactOf(loopSid));
        assertThat(voicebotMetadata(contactOf(loopSid)).path("bot_skipped_reason").asString()).isEqualTo("PAUSED");
        assertThat(published(contactOf(loopSid))).hasSize(1);
        assertThat(ELEVENLABS.registerCalls).hasSize(1);
    }

    @Test
    @DisplayName("BE-336: wezel VOICEBOT usuniety w trakcie rozmowy, end_call: kolejka zamiast rozlaczenia")
    void treeChangedDuringTheCall() {
        useTreeWithOutputs("menu", "info", "info");
        BotCall call = callTheBot();
        db.update("UPDATE ivr_tree SET definition = ?::jsonb WHERE tenant_id = ?",
                "{\"entry_node_id\":\"x\",\"nodes\":[{\"node_id\":\"x\",\"type\":\"HANGUP\"}]}", POC_TENANT);
        endCall(call);

        assertThat(streamEnd(call)).contains("contact-" + call.contactId).doesNotContain("<Hangup");

        assertThat(published(call.contactId)).hasSize(1);
        assertThat(status(call.contactId)).isEqualTo("QUEUED");
    }

    @Test
    @DisplayName("BE-337: dane z escalate jako bot_* po nieznanym redirect i stream-end; nie w logach ani w kolejce")
    void botDataAfterEscalation() {
        String definition = """
                {"entry_node_id":"bot","nodes":[
                 {"node_id":"bot","type":"VOICEBOT","queue_id":"%1$s",
                  "bot_variables":["segment","numer_zamowienia","lista"],
                  "options":[{"key":"escalate","next_node_id":"copy"}]},
                 {"node_id":"copy","type":"SET","variable_name":"kopia","value":"${bot_segment}",
                  "options":[{"key":"next","next_node_id":"sw"}]},
                 {"node_id":"sw","type":"SWITCH","variable_name":"bot_segment",
                  "options":[{"key":"vip","next_node_id":"say"},{"key":"default","next_node_id":"q"}]},
                 {"node_id":"say","type":"PLAY_AUDIO",
                  "prompt":"Zamowienie ${bot_numer_zamowienia} [${bot_lista}] ${bot_summary}",
                  "options":[{"key":"next","next_node_id":"q"}]},
                 {"node_id":"q","type":"QUEUE_TRANSFER","queue_id":"%1$s"}]}""".formatted(POC_QUEUE);
        db.update("UPDATE ivr_tree SET definition = ?::jsonb WHERE tenant_id = ?", definition, POC_TENANT);
        BotCall call = callTheBot();
        doThrow(new TelephonyAdapter.CallStateUnknownException(call.callSid, "no answer", null))
                .when(twilio).redirectCall(any(), anyString(), anyString());
        // the application's own logs: wire-level logs of Redis or HTTP libraries are not ours to filter
        ch.qos.logback.classic.Logger application =
                (ch.qos.logback.classic.Logger) LoggerFactory.getLogger("com.contactcenter");
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        application.addAppender(logs);
        try {
            String body = JSON.writeValueAsString(Map.of("session_token", call.token, "reason", "powod",
                    "summary", "Streszczenie-S337", "collected_data", Map.of("Segment", "vip",
                            "numer_zamowienia", "ZAM-S337", "lista", List.of("L-S337"), "inne", "I-S337")));
            HttpResponse<String> escalated = send(json("/api/webhooks/elevenlabs/tools/escalate", body)
                    .header("X-CC-Tool-Secret", TOOL_SECRET));
            assertThat(escalated.body()).contains("unconfirmed");
            endCall(call);

            assertThat(streamEnd(call))
                    .contains("<Say language=\"pl-PL\">Zamowienie ZAM-S337 [] Streszczenie-S337</Say>");

            List<JsonNode> published = published(call.contactId);
            assertThat(published).hasSize(1);
            assertThat(published.getFirst().toString()).doesNotContain("S337", "vip", "bot_", "kopia");
            assertThat(new ArrayList<>(logs.list)).extracting(ILoggingEvent::getFormattedMessage)
                    .noneMatch(line -> line.contains("S337"));
        } finally {
            application.detachAppender(logs);
        }
        // the consultant still sees everything the agent collected
        JsonNode collected = voicebotMetadata(call.contactId).path("collected_data");
        assertThat(collected.path("inne").asString()).isEqualTo("I-S337");
        assertThat(collected.path("lista").asString()).contains("L-S337");
    }

    // =========================================================================
    // BE-338: tool save_data
    // =========================================================================

    private HttpResponse<String> saveData(UUID tenant, String secret, String token, Map<String, ?> collected) {
        return send(json("/api/webhooks/elevenlabs/tools/" + tenant + "/save-data",
                JSON.writeValueAsString(Map.of("session_token", token, "collected_data", collected)))
                .header("X-CC-Tool-Secret", secret));
    }

    /** @return the status the agent's LLM reads */
    private String saveData(BotCall call, Map<String, ?> collected) {
        HttpResponse<String> response = saveData(POC_TENANT, TOOL_SECRET, call.token, collected);
        assertThat(response.statusCode()).isEqualTo(200);
        return JSON.readTree(response.body()).path("status").asString();
    }

    /** All three outputs play the bot variables and then queue; "next" may instead stop in a menu. */
    private void useTreeReadingBotData(String next) {
        String definition = """
                {"entry_node_id":"bot","nodes":[
                 {"node_id":"bot","type":"VOICEBOT","queue_id":"%1$s","bot_variables":["numer","segment"],
                  "options":[{"key":"next","next_node_id":"%2$s"},{"key":"escalate","next_node_id":"say"},
                             {"key":"fallback","next_node_id":"say"}]},
                 {"node_id":"say","type":"PLAY_AUDIO",
                  "prompt":"Dane [${bot_numer}] [${bot_segment}] [${bot_reason}] [${bot_summary}]",
                  "options":[{"key":"next","next_node_id":"q"}]},
                 {"node_id":"menu","type":"MENU","prompt":"Menu [${bot_numer}]",
                  "options":[{"key":"1","next_node_id":"say"}]},
                 {"node_id":"q","type":"QUEUE_TRANSFER","queue_id":"%1$s"}]}""".formatted(POC_QUEUE, next);
        db.update("UPDATE ivr_tree SET definition = ?::jsonb WHERE tenant_id = ?", definition, POC_TENANT);
    }

    private boolean anyBotDataStored(UUID contact) {
        return botDataStored(contact) || redis.hasKey("elevenlabs:poc:handoff:collected:" + contact + "#1");
    }

    @Test
    @DisplayName("BE-338: save_data + end_call + next: zmienne bot_* w wezle docelowym, bot_reason i bot_summary puste")
    void savedDataReachesTheNextOutput() {
        useDeploymentDatabaseRole();
        useTreeReadingBotData("say");
        BotCall call = callTheBot();
        ch.qos.logback.classic.Logger application =
                (ch.qos.logback.classic.Logger) LoggerFactory.getLogger("com.contactcenter");
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        application.addAppender(logs);
        try {
            assertThat(saveData(call, Map.of("Numer", "stary-S338"))).isEqualTo("saved");
            assertThat(saveData(call, Map.of("numer", "N-S338", "segment", "vip-S338", "inne", "I-S338")))
                    .isEqualTo("saved");
            // the tool moves and queues nothing
            assertThat(status(call.contactId)).isEqualTo("IVR");
            assertThat(published(call.contactId)).isEmpty();
            verify(twilio, never()).redirectCall(any(), anyString(), anyString());
            endCall(call);

            assertThat(streamEnd(call))
                    .contains("<Say language=\"pl-PL\">Dane [N-S338] [vip-S338] [] []</Say>");

            assertThat(published(call.contactId)).singleElement()
                    .satisfies(message -> assertThat(message.toString()).doesNotContain("S338", "bot_"));
            assertThat(new ArrayList<>(logs.list)).extracting(ILoggingEvent::getFormattedMessage)
                    .noneMatch(line -> line.contains("S338"));
        } finally {
            application.detachAppender(logs);
        }
        assertThat(voicebotMetadata(call.contactId).path("collected_data").path("inne").asString())
                .isEqualTo("I-S338");
        assertThat(anyBotDataStored(call.contactId)).isFalse();
    }

    @Test
    @DisplayName("BE-340: register-call dostaje ivr_* z bot_input_variables i bot_*; druga sesja ma dane z pierwszej")
    void dynamicVariablesOfTheSessions() {
        useDeploymentDatabaseRole();
        String definition = """
                {"entry_node_id":"secret","nodes":[
                 {"node_id":"secret","type":"SET","variable_name":"niezadeklarowana","value":"jawna-wartosc",
                  "options":[{"key":"next","next_node_id":"collect"}]},
                 {"node_id":"collect","type":"COLLECT_DTMF","variable_name":"numer_klienta","max_digits":8,
                  "options":[{"key":"success","next_node_id":"bot"}]},
                 {"node_id":"bot","type":"VOICEBOT","queue_id":"%s","bot_variables":["numer"],
                  "bot_input_variables":["numer_klienta","brakujaca"],
                  "options":[{"key":"next","next_node_id":"menu"}]},
                 {"node_id":"menu","type":"MENU","prompt":"Menu",
                  "options":[{"key":"9","next_node_id":"bot"}]}]}""".formatted(POC_QUEUE);
        db.update("UPDATE ivr_tree SET definition = ?::jsonb WHERE tenant_id = ?", definition, POC_TENANT);
        ch.qos.logback.classic.Logger application =
                (ch.qos.logback.classic.Logger) LoggerFactory.getLogger("com.contactcenter");
        ch.qos.logback.classic.Level previous = application.getLevel();
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        application.setLevel(ch.qos.logback.classic.Level.TRACE);
        application.addAppender(logs);
        try {
            String callSid = newCallSid();
            assertThat(voice(POC_TENANT, POC_NUMBER, callSid)).contains("<Gather");
            BotCall gathering = new BotCall(callSid, contactOf(callSid), null, null, null);
            BotCall first = nextSession(gathering, dtmf(gathering, "73401234"), 1);

            assertThat(dynamicVariables(0)).containsOnly(
                    entry("ivr_numer_klienta", "73401234"), entry("ivr_brakujaca", ""),
                    entry("bot_reason", ""), entry("bot_summary", ""), entry("bot_numer", ""),
                    entry("cc_session_token", first.token));

            assertThat(saveData(first, Map.of("numer", "N-S340", "inne", "I-S340"))).isEqualTo("saved");
            endCall(first);
            assertThat(streamEnd(first)).contains("Menu");
            BotCall second = nextSession(first, dtmf(first, "9"), 2);

            assertThat(dynamicVariables(1)).containsOnly(
                    entry("ivr_numer_klienta", "73401234"), entry("ivr_brakujaca", ""),
                    entry("bot_reason", ""), entry("bot_summary", ""), entry("bot_numer", "N-S340"),
                    entry("cc_session_token", second.token));
            assertThat(new ArrayList<>(logs.list)).extracting(ILoggingEvent::getFormattedMessage)
                    .noneMatch(line -> line.contains("73401234") || line.contains("S340"));
        } finally {
            application.detachAppender(logs);
            application.setLevel(previous);
        }
    }

    private Map<String, String> dynamicVariables(int registration) {
        Map<String, String> variables = new HashMap<>();
        ELEVENLABS.registerCalls.get(registration).path("conversation_initiation_client_data")
                .path("dynamic_variables").properties()
                .forEach(property -> variables.put(property.getKey(), property.getValue().asString()));
        return variables;
    }

    @Test
    @DisplayName("BE-338: bez wywolania save_data zmienne sa puste, a przeplyw dziala")
    void nextOutputWithoutSavedData() {
        useDeploymentDatabaseRole();
        useTreeReadingBotData("say");
        BotCall call = callTheBot();
        endCall(call);

        assertThat(streamEnd(call)).contains("<Say language=\"pl-PL\">Dane [] [] [] []</Say>",
                "contact-" + call.contactId);
    }

    @Test
    @DisplayName("BE-338: dane zapisane przed zerwaniem rozmowy sa dostepne na fallback")
    void savedDataReachesTheFallbackOutput() {
        useDeploymentDatabaseRole();
        useTreeReadingBotData("say");
        BotCall call = callTheBot();
        assertThat(saveData(call, Map.of("numer", "F-1"))).isEqualTo("saved");
        ELEVENLABS.conversation(call.conversationId, "done", "Error: provider failure");

        assertThat(streamEnd(call)).contains("<Say language=\"pl-PL\">Dane [F-1] [] [] []</Say>");
    }

    @Test
    @DisplayName("BE-338: escalate ma pierwszenstwo przed save_data, takze gdy save_data przyjdzie pozniej")
    void escalateWinsOverSavedData() {
        useDeploymentDatabaseRole();
        useTreeReadingBotData("say");
        BotCall call = callTheBot();
        assertThat(saveData(call, Map.of("numer", "z-save", "segment", "vip"))).isEqualTo("saved");
        assertThat(JSON.readTree(send(json("/api/webhooks/elevenlabs/tools/" + POC_TENANT + "/escalate",
                JSON.writeValueAsString(Map.of("session_token", call.token, "reason", "R", "summary", "S",
                        "collected_data", Map.of("Numer", "z-escalate"))))
                .header("X-CC-Tool-Secret", TOOL_SECRET)).body()).path("status").asString())
                .isEqualTo("transferred");
        assertThat(saveData(call, Map.of("numer", "po-fakcie"))).isEqualTo("saved");

        assertThat(streamEnd(call)).contains("<Say language=\"pl-PL\">Dane [z-escalate] [vip] [R] [S]</Say>");

        JsonNode collected = voicebotMetadata(call.contactId).path("collected_data");
        assertThat(collected.path("Numer").asString()).isEqualTo("z-escalate");
        assertThat(collected.has("numer")).isFalse();
        assertThat(collected.path("segment").asString()).isEqualTo("vip");
    }

    @Test
    @DisplayName("BE-338: rownolegle save_data na prawdziwej bazie nie gubia kluczy na etapie VOICEBOT")
    void parallelSaveDataLosesNothing() throws Exception {
        useTreeReadingBotData("say");
        BotCall call = callTheBot();
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<String>> answers = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                String key = "pole_" + i;
                answers.add(pool.submit(() -> saveData(call, Map.of(key, "x"))));
            }
            for (Future<String> answer : answers) {
                assertThat(answer.get(30, TimeUnit.SECONDS)).isEqualTo("saved");
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(voicebotMetadata(call.contactId).path("collected_data").size()).isEqualTo(8);
    }

    @Test
    @DisplayName("BE-338: spoznione save_data po wznowieniu IVR nie zmienia zmiennych i nie odtwarza danych w Redis")
    void lateSaveDataChangesNothing() {
        useDeploymentDatabaseRole();
        useTreeReadingBotData("menu");
        BotCall call = callTheBot();
        assertThat(saveData(call, Map.of("numer", "przed"))).isEqualTo("saved");
        endCall(call);
        assertThat(streamEnd(call)).contains("Menu [przed]");
        // the short-lived "resumed" mark is gone and the contact is still in IVR
        redis.delete("elevenlabs:poc:handoff:resumed:" + call.contactId + "#1");
        assertThat(status(call.contactId)).isEqualTo("IVR");

        assertThat(saveData(call, Map.of("numer", "po", "segment", "po"))).isEqualTo("ignored");

        assertThat(anyBotDataStored(call.contactId)).isFalse();
        assertThat(dtmf(call, "1")).contains("<Say language=\"pl-PL\">Dane [przed] [] [] []</Say>");
        assertThat(saveData(call, Map.of("numer", "po"))).isEqualTo("ignored");
        assertThat(anyBotDataStored(call.contactId)).isFalse();
        assertThat(voicebotMetadata(call.contactId).path("collected_data").path("numer").asString())
                .isEqualTo("przed");
    }

    @Test
    @DisplayName("BE-338: zly sekret i nieznany tenant = identyczne 401; sesja innego tenanta jak nieznana (404)")
    void saveDataAuthentication() {
        BotCall call = callTheBot();
        Map<String, String> data = Map.of("numer", "1");

        HttpResponse<String> wrongSecret = saveData(POC_TENANT, "zly-sekret", call.token, data);
        HttpResponse<String> unknownTenant = saveData(UUID.randomUUID(), TOOL_SECRET, call.token, data);
        HttpResponse<String> noConfiguration = saveData(OTHER_TENANT, TOOL_SECRET, call.token, data);

        assertThat(List.of(wrongSecret, unknownTenant, noConfiguration)).allSatisfy(response -> {
            assertThat(response.statusCode()).isEqualTo(401);
            assertThat(response.body()).isEmpty();
        });
        seedVoicebotConfig(OTHER_TENANT);
        try {
            configProvider.invalidate(OTHER_TENANT);
            assertThat(saveData(OTHER_TENANT, TOOL_SECRET, call.token, data).statusCode()).isEqualTo(404);
        } finally {
            db.update("DELETE FROM tenant_voicebot_config WHERE tenant_id = ?", OTHER_TENANT);
            db.update("UPDATE tenant SET ai_agents_enabled = FALSE WHERE tenant_id = ?", OTHER_TENANT);
            configProvider.invalidate(OTHER_TENANT);
        }
        assertThat(anyBotDataStored(call.contactId)).isFalse();
    }

    @Test
    @DisplayName("BE-338: wylaczona konfiguracja jak escalate - zly sekret 401, poprawny zapisuje (rozmowa w toku)")
    void saveDataWithDisabledConfiguration() {
        BotCall call = callTheBot();
        db.update("UPDATE tenant_voicebot_config SET enabled = FALSE WHERE tenant_id = ?", POC_TENANT);
        try {
            configProvider.invalidate(POC_TENANT);
            assertThat(saveData(POC_TENANT, "zly-sekret", call.token, Map.of("numer", "1")).statusCode())
                    .isEqualTo(401);
            assertThat(saveData(call, Map.of("numer", "1"))).isEqualTo("saved");
        } finally {
            db.update("UPDATE tenant_voicebot_config SET enabled = TRUE WHERE tenant_id = ?", POC_TENANT);
            configProvider.invalidate(POC_TENANT);
        }
    }

    private boolean botDataStored(UUID contact) {
        return redis.hasKey("elevenlabs:poc:handoff:bot-data:" + contact + "#1");
    }

    @Test
    @DisplayName("BE-337: brak powrotu do IVR (hangup po next, kolejka po zerwaniu, koniec rozmowy) usuwa dane")
    void botDataRemovedWhenTheIvrDoesNotResume() {
        useDeploymentDatabaseRole();
        BotCall call = callTheBot();
        doThrow(new TelephonyAdapter.TelephonyException(call.callSid, "rejected"))
                .when(twilio).redirectCall(any(), anyString(), anyString());
        assertThat(escalate(call.token)).isEqualTo("failed");
        assertThat(botDataStored(call.contactId)).as("a retry or the stream end may need it").isTrue();

        // escalation was requested, so the end of the stream queues the caller
        endCall(call);
        assertThat(streamEnd(call)).contains("contact-" + call.contactId);

        assertThat(botDataStored(call.contactId)).isFalse();
        assertThat(voicebotMetadata(call.contactId).path("collected_data").path("numer_zamowienia").asString())
                .isEqualTo("A-309");
    }

    @Test
    @DisplayName("BE-337: koniec rozmowy zgloszony przez Twilio usuwa dane nieudanej eskalacji")
    void botDataRemovedWhenTheCallerHangsUp() {
        useDeploymentDatabaseRole();
        BotCall call = callTheBot();
        doThrow(new TelephonyAdapter.TelephonyException(call.callSid, "rejected"))
                .when(twilio).redirectCall(any(), anyString(), anyString());
        assertThat(escalate(call.token)).isEqualTo("failed");

        statusCallback(call, "completed");

        assertThat(botDataStored(call.contactId)).isFalse();
    }

    @Test
    @DisplayName("BE-337: /api/ivr zachowuje bot_variables, odrzuca bledne (400), drzewo bez pola bez zmian")
    void botVariablesThroughTheApi() {
        useDeploymentDatabaseRole();
        String jwt = jwtService.issueAccessToken(AppUser.builder().id(ADMINS.get(POC_TENANT)).tenantId(POC_TENANT)
                .email(adminEmail(POC_TENANT)).role(UserRole.ADMIN).build(), "be337", true);
        String tree = """
                {"name":"BE-337 %s","definition":{"entry_node_id":"bot","nodes":[
                 {"node_id":"bot","type":"VOICEBOT"%s}]}}""";

        HttpResponse<String> created = send(json("/api/ivr", tree.formatted(UUID.randomUUID(),
                ",\"bot_variables\":[\"numer\"]")).header("Authorization", "Bearer " + jwt));
        HttpResponse<String> plain = send(json("/api/ivr", tree.formatted(UUID.randomUUID(), ""))
                .header("Authorization", "Bearer " + jwt));
        HttpResponse<String> invalid = send(json("/api/ivr", tree.formatted(UUID.randomUUID(),
                ",\"bot_variables\":[\"reason\"]")).header("Authorization", "Bearer " + jwt));

        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        String id = JSON.readTree(created.body()).path("ivr_id").asString();
        HttpResponse<String> read = send(request("/api/ivr/" + id).header("Authorization", "Bearer " + jwt).GET());
        assertThat(JSON.readTree(read.body()).at("/definition/nodes/0/bot_variables/0").asString())
                .isEqualTo("numer");
        assertThat(plain.statusCode()).isEqualTo(201);
        assertThat(plain.body()).doesNotContain("bot_variables");
        assertThat(invalid.statusCode()).isEqualTo(400);
        assertThat(JSON.readTree(invalid.body()).path("errors").path("nodes.bot.bot_variables").asString())
                .contains("zarezerwowane");
        HttpResponse<String> patched = send(request("/api/ivr/" + id)
                .header("Authorization", "Bearer " + jwt).header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString("""
                        {"definition":{"entry_node_id":"bot","nodes":[
                         {"node_id":"bot","type":"VOICEBOT","bot_variables":["a","a"]}]}}""")));
        assertThat(patched.statusCode()).isEqualTo(400);
        db.update("DELETE FROM ivr_tree WHERE tenant_id = ? AND name LIKE 'BE-337 %'", POC_TENANT);
    }

    @Test
    @DisplayName("BE-336: GET /api/ivr/voicebot-mode - SUPERVISOR i ADMIN 200, AGENT 403, bez tokenu 401, per tenant")
    void voicebotModeEndpoint() {
        useDeploymentDatabaseRole();

        for (UserRole role : List.of(UserRole.ADMIN, UserRole.SUPERVISOR)) {
            HttpResponse<String> own = voicebotMode(POC_TENANT, role);
            assertThat(own.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(own.body()).path("botMode").asString()).isEqualTo("ELEVENLABS_AGENT");
            assertThat(own.body()).doesNotContain("agent_be309", API_KEY);
            assertThat(JSON.readTree(voicebotMode(OTHER_TENANT, role).body()).path("botMode").asString())
                    .isEqualTo("ASR_NLU");
        }
        assertThat(voicebotMode(POC_TENANT, UserRole.AGENT).statusCode()).isEqualTo(403);
        assertThat(send(request("/api/ivr/voicebot-mode").GET()).statusCode()).isEqualTo(401);
    }

    private HttpResponse<String> voicebotMode(UUID tenant, UserRole role) {
        UUID user = ADMINS.get(tenant);
        if (role != UserRole.ADMIN) {
            user = UUID.randomUUID();
            db.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) VALUES (?, ?, ?, ?, ?)",
                    user, tenant, role.name(), user + "@be336.invalid", "x".repeat(60));
        }
        String email = role == UserRole.ADMIN ? adminEmail(tenant) : user + "@be336.invalid";
        String jwt = jwtService.issueAccessToken(AppUser.builder().id(user).tenantId(tenant)
                .email(email).role(role).build(), "be336", true);
        return send(request("/api/ivr/voicebot-mode").header("Authorization", "Bearer " + jwt).GET());
    }

    // =========================================================================
    // Requests
    // =========================================================================

    private record BotCall(String callSid, UUID contactId, String token, String conversationId, String voiceTwiml) {}

    /** An inbound call of the PoC tenant that reached the agent. */
    private BotCall callTheBot() {
        String callSid = newCallSid();
        String twiml = voice(POC_TENANT, POC_NUMBER, callSid);
        assertThat(ELEVENLABS.registerCalls).as("register-call, TwiML: %s", twiml).hasSize(1);
        return new BotCall(callSid, contactOf(callSid), token(ELEVENLABS.registerCalls.getFirst()),
                ELEVENLABS.lastConversationId, twiml);
    }

    private static String newCallSid() {
        return "CA" + UUID.randomUUID().toString().replace("-", "");
    }

    private static String token(JsonNode registration) {
        return registration.path("conversation_initiation_client_data").path("dynamic_variables")
                .path("cc_session_token").asString();
    }

    private String voice(UUID tenant, String number, String callSid) {
        HttpResponse<String> response = twilioPost("/api/telephony/webhook/twilio/voice?tenantId=" + tenant,
                Map.of("CallSid", callSid, "From", CALLER, "To", number, "CallStatus", "ringing"));
        assertThat(response.statusCode()).isEqualTo(200);
        return response.body();
    }

    /** Follows the redirect the application put after the stream, exactly as Twilio would. */
    private String streamEnd(BotCall call) {
        Matcher redirect = REDIRECT.matcher(call.voiceTwiml);
        assertThat(redirect.find()).isTrue();
        String url = redirect.group(1).replace("&amp;", "&");
        HttpResponse<String> response =
                twilioPost(url.substring(PUBLIC_BASE_URL.length()), Map.of("CallSid", call.callSid));
        assertThat(response.statusCode()).isEqualTo(200);
        return response.body();
    }

    private void statusCallback(BotCall call, String callStatus) {
        assertThat(twilioPost("/api/telephony/webhook/twilio?tenantId=" + POC_TENANT, Map.of(
                "CallSid", call.callSid, "CallStatus", callStatus, "From", CALLER, "To", POC_NUMBER,
                "Direction", "inbound")).statusCode()).isEqualTo(204);
    }

    private static String escalateBody(String token) {
        return JSON.writeValueAsString(Map.of("session_token", token, "reason", "Prosi o konsultanta",
                "summary", "Pyta o fakture", "collected_data", Map.of("numer_zamowienia", "A-309")));
    }

    private HttpResponse<String> escalateRaw(String token) {
        return send(json("/api/webhooks/elevenlabs/tools/escalate", escalateBody(token))
                .header("X-CC-Tool-Secret", TOOL_SECRET));
    }

    /** @return the status the agent's LLM reads */
    private String escalate(String token) {
        HttpResponse<String> response = escalateRaw(token);
        assertThat(response.statusCode()).isEqualTo(200);
        return JSON.readTree(response.body()).path("status").asString();
    }

    private static String postCallBody(BotCall call) {
        return """
                {"type":"post_call_transcription","data":{"conversation_id":"%s",
                 "transcript":[{"role":"agent","message":"Dzień dobry, w czym pomóc?"},
                               {"role":"user","message":"Chcę konsultanta"}],
                 "metadata":{"call_duration_secs":42,"cost":296,"termination_reason":"Client ended call"},
                 "conversation_initiation_client_data":{"dynamic_variables":{"cc_session_token":"%s"}}}}
                """.formatted(call.conversationId, call.token);
    }

    private HttpResponse<String> postCall(BotCall call) {
        String body = postCallBody(call);
        return send(json("/api/webhooks/elevenlabs/post-call", body)
                .header("ElevenLabs-Signature", elevenLabsSignature(body)));
    }

    private HttpResponse<String> transcriptions(UUID contact, UUID tenant) {
        String jwt = jwtService.issueAccessToken(AppUser.builder().id(ADMINS.get(tenant)).tenantId(tenant)
                .email(adminEmail(tenant)).role(UserRole.ADMIN).build(), "be309", true);
        return send(request("/api/contacts/" + contact + "/transcriptions")
                .header("Authorization", "Bearer " + jwt).GET());
    }

    private HttpRequest.Builder request(String pathAndQuery) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + pathAndQuery));
    }

    private HttpRequest.Builder json(String path, String body) {
        return request(path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
    }

    private HttpRequest.Builder form(String pathAndQuery, String body) {
        return request(pathAndQuery).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
    }

    /** Signed with the platform auth token over the public URL, as Twilio signs. */
    private HttpResponse<String> twilioPost(String pathAndQuery, Map<String, String> params) {
        StringBuilder signed = new StringBuilder(PUBLIC_BASE_URL).append(pathAndQuery);
        new TreeMap<>(params).forEach((name, value) -> signed.append(name).append(value));
        String body = params.entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        return send(form(pathAndQuery, body).header("X-Twilio-Signature", Base64.getEncoder()
                .encodeToString(hmac("HmacSHA1", TWILIO_AUTH_TOKEN, signed.toString()))));
    }

    private static String elevenLabsSignature(String body) {
        long timestamp = Instant.now().getEpochSecond();
        return "t=" + timestamp + ",v0="
               + HexFormat.of().formatHex(hmac("HmacSHA256", WEBHOOK_SECRET, timestamp + "." + body));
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

    private HttpResponse<String> send(HttpRequest.Builder request) {
        try {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    // =========================================================================
    // State
    // =========================================================================

    private UUID contactOf(String callSid) {
        return db.queryForObject("SELECT contact_id FROM contact WHERE channel_metadata->>'sip_call_id' = ?",
                UUID.class, callSid);
    }

    /** Oldest first. */
    private List<UUID> contactsOf(String callSid) {
        return db.queryForList("SELECT contact_id FROM contact WHERE channel_metadata->>'sip_call_id' = ? "
                + "ORDER BY created_at", UUID.class, callSid);
    }

    private String status(UUID contact) {
        return db.queryForObject("SELECT status FROM contact WHERE contact_id = ?", String.class, contact);
    }

    private record Stage(String name, boolean open, String metadata) {}

    private List<Stage> stages(UUID contact) {
        return db.query("SELECT stage, ended_at IS NULL AS open, metadata::text AS metadata FROM contact_event "
                        + "WHERE contact_id = ? AND tenant_id = ? ORDER BY started_at",
                (rs, row) -> new Stage(rs.getString("stage"), rs.getBoolean("open"), rs.getString("metadata")),
                contact, POC_TENANT);
    }

    private List<String> openStages(UUID contact) {
        return stages(contact).stream().filter(Stage::open).map(Stage::name).toList();
    }

    /** Fails when there is not exactly one VOICEBOT stage. */
    private JsonNode voicebotMetadata(UUID contact) {
        List<Stage> voicebot = stages(contact).stream().filter(s -> "VOICEBOT".equals(s.name())).toList();
        assertThat(voicebot).hasSize(1);
        return JSON.readTree(voicebot.getFirst().metadata());
    }

    private List<String> transcripts(UUID contact) {
        return db.queryForList("SELECT content FROM contact_transcription WHERE contact_id = ? AND tenant_id = ?",
                String.class, contact, POC_TENANT);
    }

    /** The contact.queued messages of this contact that have arrived since the previous call. */
    private List<JsonNode> published(UUID contact) {
        List<JsonNode> messages = new ArrayList<>();
        // Publishing happens before the HTTP answer; the wait only covers the broker's delivery.
        for (Message message = rabbit.receive(publications, 1_000); message != null;
             message = rabbit.receive(publications, 300)) {
            JsonNode body = JSON.readTree(message.getBody());
            if (contact.toString().equals(body.path("contactId").asString())) {
                messages.add(body);
            }
        }
        return messages;
    }

    private List<Runnable> scheduledByTheEscalation() {
        ArgumentCaptor<Runnable> tasks = ArgumentCaptor.forClass(Runnable.class);
        verify(taskScheduler, atLeastOnce()).schedule(tasks.capture(), any(Instant.class));
        List<Runnable> own = tasks.getAllValues().stream()
                .filter(task -> task.getClass().getName().startsWith(ElevenLabsEscalationService.class.getName()))
                .toList();
        assertThat(own).isNotEmpty();
        return own;
    }

    // =========================================================================
    // ElevenLabs stub
    // =========================================================================

    private static final class ElevenLabsStub {

        private final HttpServer server;
        private final List<JsonNode> registerCalls = new CopyOnWriteArrayList<>();
        private final List<String> apiKeys = new CopyOnWriteArrayList<>();
        private final Map<String, String> conversations = new ConcurrentHashMap<>();
        private volatile int registerStatus = 200;
        private volatile String lastConversationId;

        private ElevenLabsStub() {
            try {
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            server.createContext("/v1/convai/twilio/register-call", this::registerCall);
            server.createContext("/v1/convai/conversations/", this::getConversation);
            server.start();
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        void reset() {
            registerCalls.clear();
            apiKeys.clear();
            conversations.clear();
            registerStatus = 200;
            lastConversationId = null;
        }

        void stop() {
            server.stop(0);
        }

        void conversation(String id, String status, String terminationReason) {
            conversations.put(id, JSON.writeValueAsString(Map.of("status", status,
                    "metadata", Map.of("termination_reason", terminationReason), "transcript", List.of())));
        }

        private void registerCall(HttpExchange exchange) throws IOException {
            apiKeys.add(exchange.getRequestHeaders().getFirst("xi-api-key"));
            registerCalls.add(JSON.readTree(exchange.getRequestBody().readAllBytes()));
            if (registerStatus != 200) {
                respond(exchange, registerStatus, "{}");
                return;
            }
            lastConversationId = "conv_" + UUID.randomUUID().toString().replace("-", "");
            respond(exchange, 200, "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response><Connect>"
                    + "<Stream url=\"wss://stub.invalid/stream\"><Parameter name=\"conversation_id\" value=\""
                    + lastConversationId + "\"/></Stream></Connect></Response>");
        }

        private void getConversation(HttpExchange exchange) throws IOException {
            apiKeys.add(exchange.getRequestHeaders().getFirst("xi-api-key"));
            String path = exchange.getRequestURI().getPath();
            String body = conversations.get(path.substring(path.lastIndexOf('/') + 1));
            respond(exchange, body == null ? 404 : 200, body == null ? "{}" : body);
        }

        private static void respond(HttpExchange exchange, int status, String body) throws IOException {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        }
    }
}
