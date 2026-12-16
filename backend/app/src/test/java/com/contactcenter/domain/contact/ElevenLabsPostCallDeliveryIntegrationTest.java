package com.contactcenter.domain.contact;

import com.contactcenter.api.voicebot.ElevenLabsPostCallController;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsBotSession;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsBotSessionStore;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsPocProperties;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsPostCallService;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsWebhookSignature;
import com.contactcenter.infrastructure.json.JsonMappers;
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
import org.mockito.Mockito;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Signed request down to PostgreSQL under RLS: real controller, signature check, post-call service, contact and stage
 * services. Only the Redis session store is a mock. Lives in this package because the repositories are not public.
 */
@DisplayName("Post-call ElevenLabs: podpisane zadanie az do bazy (BE-307)")
class ElevenLabsPostCallDeliveryIntegrationTest {

    private static final String SECRET = "wsec_delivery_test";

    private static HikariDataSource superPool;
    private static HikariDataSource appPool;
    private static JdbcTemplate superJdbc;
    private static AnnotationConfigApplicationContext ctx;

    private final ElevenLabsBotSessionStore sessions = mock(ElevenLabsBotSessionStore.class);
    private MockMvc mockMvc;
    private UUID tenant;
    private UUID contact;

    @BeforeAll
    static void start() {
        superPool = PostgresTestDatabase.superuserPool(2);
        superJdbc = new JdbcTemplate(superPool);
        String role = "be307_delivery";
        String password = PostgresTestDatabase.createRestrictedLoginRole(superJdbc, role);
        appPool = PostgresTestDatabase.pool(role, password, 2);
        JdbcTemplate appJdbc = new JdbcTemplate(appPool);
        ctx = JpaTestContext.create(appPool, new Class<?>[]{Contact.class, ContactEvent.class},
                new Class<?>[]{ContactRepository.class, ContactTranscriptionRepository.class,
                        ContactEventRepository.class, ContactEventServiceImpl.class},
                c -> {
                    c.getBeanFactory().registerSingleton("jdbcTemplate", appJdbc);
                    c.getBeanFactory().registerSingleton("objectMapper", JsonMappers.legacy());
                });
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        appPool.close();
        superPool.close();
    }

    /** The only constructor of the class: arguments by type, a mock for everything not given. */
    private static <T> T construct(Class<T> type, Object... real) throws ReflectiveOperationException {
        @SuppressWarnings("unchecked")
        Constructor<T> constructor = (Constructor<T>) type.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        Object[] arguments = Arrays.stream(constructor.getParameterTypes())
                .map(parameter -> Arrays.stream(real).filter(parameter::isInstance).findFirst()
                        .orElseGet(() -> Mockito.mock(parameter)))
                .toArray();
        return constructor.newInstance(arguments);
    }

    @BeforeEach
    void setUp() throws Exception {
        tenant = PostgresTestDatabase.insertTenant(superJdbc, "Tenant BE-307 delivery " + UUID.randomUUID());
        contact = UUID.randomUUID();
        ElevenLabsPocProperties properties = new ElevenLabsPocProperties();
        properties.setEnabled(true);
        properties.setTenantId(tenant.toString());
        properties.setAgentId("agent_1");
        properties.setApiKey("fake-api-key-123");
        properties.setToolSecret("0123456789abcdef0123456789abcdef");
        properties.setWebhookSecret(SECRET);
        ContactEventService events = ctx.getBean(ContactEventService.class);
        ContactService contacts = construct(ContactServiceImpl.class, ctx.getBean(ContactRepository.class),
                ctx.getBean(ContactTranscriptionRepository.class), events);
        ElevenLabsPostCallService service = construct(ElevenLabsPostCallService.class,
                sessions, contacts, events, JsonMappers.legacy());
        mockMvc = MockMvcBuilders.standaloneSetup(construct(ElevenLabsPostCallController.class,
                construct(ElevenLabsWebhookSignature.class, properties), service)).build();
        when(sessions.find("tok")).thenReturn(Optional.of(
                new ElevenLabsBotSession(tenant, contact, "CA1", null, "conv_1")));
    }

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
        superJdbc.update("DELETE FROM contact_transcription WHERE tenant_id = ?", tenant);
        superJdbc.update("DELETE FROM contact_event WHERE tenant_id = ?", tenant);
        superJdbc.update("DELETE FROM contact WHERE tenant_id = ?", tenant);
    }

    private void insertContact(String channelMetadata) {
        Timestamp started = Timestamp.from(Instant.now().minus(5, ChronoUnit.MINUTES));
        superJdbc.update("""
                        INSERT INTO contact (contact_id, tenant_id, channel, direction, status, started_at,
                                             created_at, channel_metadata)
                        VALUES (?, ?, 'PHONE', 'INBOUND', 'COMPLETED', ?, ?, ?::jsonb)
                        """,
                contact, tenant, started, started, channelMetadata);
        TenantContext.setTenantId(tenant);
        ctx.getBean(ContactEventService.class)
                .openVoicebot(contact, tenant, null, null, Map.of("outcome", "COMPLETED_BY_BOT"));
        TenantContext.clear();
    }

    private void deliver() throws Exception {
        byte[] body = """
                {"type":"post_call_transcription","data":{"conversation_id":"conv_1",
                 "transcript":[{"role":"agent","message":"Dzień dobry"}],
                 "metadata":{"call_duration_secs":42,"cost":296},
                 "conversation_initiation_client_data":{"dynamic_variables":{"cc_session_token":"tok"}}}}
                """.getBytes(StandardCharsets.UTF_8);
        long timestamp = Instant.now().getEpochSecond();
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(post(ElevenLabsPostCallController.PATH).contentType(MediaType.APPLICATION_JSON)
                        .header(ElevenLabsPostCallController.SIGNATURE_HEADER,
                                "t=" + timestamp + ",v0=" + HexFormat.of().formatHex(mac.doFinal(body)))
                        .content(body))
                .andExpect(status().isOk());
    }

    private int transcripts() {
        return superJdbc.queryForObject("SELECT count(*) FROM contact_transcription WHERE tenant_id = ?",
                Integer.class, tenant);
    }

    private String stageMetadata() {
        return superJdbc.queryForObject("SELECT metadata::text FROM contact_event WHERE tenant_id = ?",
                String.class, tenant);
    }

    @Test
    @DisplayName("dwie dostawy: jeden transkrypt, metadane scalone, outcome bez zmian")
    void twoDeliveries() throws Exception {
        insertContact("{\"sip_call_id\":\"CA1\"}");

        deliver();
        deliver();

        assertThat(transcripts()).isEqualTo(1);
        assertThat(superJdbc.queryForObject("SELECT content FROM contact_transcription WHERE tenant_id = ?",
                String.class, tenant)).isEqualTo("Bot: Dzień dobry");
        assertThat(stageMetadata()).contains("\"cost\": 296", "\"call_duration_secs\": 42",
                "\"outcome\": \"COMPLETED_BY_BOT\"");
    }

    @Test
    @DisplayName("kontakt zanonimizowany (anonymized_at, BE-314): 200 i nic nie wraca do bazy")
    void anonymised() throws Exception {
        // The marker decides, not channel_metadata: a late StatusCallback may have filled it again.
        insertContact("{\"sip_call_id\":\"CA1\"}");
        superJdbc.update("UPDATE contact SET anonymized_at = now() WHERE contact_id = ?", contact);

        deliver();

        assertThat(transcripts()).isZero();
        assertThat(stageMetadata()).doesNotContain("cost");
    }
}
