package com.contactcenter.domain.voicebot.elevenlabs;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.voicebot.VoicebotConfigProvider;
import com.contactcenter.domain.voicebot.VoicebotPlatformProperties;
import com.contactcenter.domain.voicebot.VoicebotRegion;
import com.contactcenter.domain.voicebot.VoicebotRuntimeConfig;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * BE-324 end to end (no Twilio, no ElevenLabs): the real voicebot, client, session store and stream-end service work
 * for two tenants at once, each with its own agent and API key, against a local stand-in of ElevenLabs that rejects a
 * request whose key does not belong to the agent's tenant. Sessions and CallSids never mix, and a session that exists
 * finishes its call after the tenant's configuration was disabled or deleted.
 */
@DisplayName("ElevenLabs - dwa tenanty rownolegle: sesje, klucze i CallSid nie mieszaja sie (BE-324)")
class ElevenLabsTwoTenantsFlowTest {

    private static final UUID TENANT_A = UUID.randomUUID();
    private static final UUID TENANT_B = UUID.randomUUID();
    private static final String KEY_A = "key-of-tenant-A-0001";
    private static final String KEY_B = "key-of-tenant-B-0002";
    private static final String AGENT_A = "agent_A";
    private static final String AGENT_B = "agent_B";
    private static final String CALL_A = "CA0123456789abcdef0123456789abcdef";
    private static final String CALL_B = "CAfedcba9876543210fedcba9876543210";
    private static final String BASE = "https://cc.example.com";

    private final JsonMapperHolder json = new JsonMapperHolder();
    private final Map<String, String> redisData = new ConcurrentHashMap<>();
    private final Map<String, VoicebotRuntimeConfig> configs = new ConcurrentHashMap<>();
    private final Map<String, String> keyOfAgent = Map.of(AGENT_A, KEY_A, AGENT_B, KEY_B);
    private final List<String> unauthorized = new CopyOnWriteArrayList<>();
    private final Map<String, String> tokenOfAgent = new ConcurrentHashMap<>();
    private HttpServer server;
    private ElevenLabsVoicebot voicebot;
    private ElevenLabsStreamEndService streamEnd;
    private ElevenLabsEscalationService escalation;
    private ElevenLabsBotSessionStore store;
    private VoicebotPlatformProperties platformProperties;
    private VoicebotConfigProvider configProvider;
    private ElevenLabsClient elevenLabsClient;
    private TelephonyAdapter telephonyAdapter;

    /** Plain holder so the test does not depend on a shared mapper instance. */
    private static final class JsonMapperHolder {
        final tools.jackson.databind.ObjectMapper mapper = JsonMapper.builder().build();
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/v1/convai/twilio/register-call", exchange -> {
            JsonNode body = json.mapper.readTree(new String(exchange.getRequestBody().readAllBytes(),
                    StandardCharsets.UTF_8));
            String agent = body.path("agent_id").asString("");
            String key = exchange.getRequestHeaders().getFirst("xi-api-key");
            if (!key.equals(keyOfAgent.get(agent))) {
                unauthorized.add("register " + agent);
                exchange.sendResponseHeaders(401, -1);
                exchange.close();
                return;
            }
            tokenOfAgent.put(agent, body.path("conversation_initiation_client_data").path("dynamic_variables")
                    .path(ElevenLabsVoicebot.SESSION_TOKEN_VARIABLE).asString(""));
            byte[] twiml = ("<Response><Connect><Stream url=\"wss://api.elevenlabs.io/s\">"
                    + "<Parameter name=\"conversation_id\" value=\"conv_" + agent + "\"/></Stream></Connect></Response>")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, twiml.length);
            exchange.getResponseBody().write(twiml);
            exchange.close();
        });
        server.createContext("/v1/convai/conversations/", exchange -> {
            String conversation = exchange.getRequestURI().getPath().substring("/v1/convai/conversations/".length());
            String key = exchange.getRequestHeaders().getFirst("xi-api-key");
            String agent = conversation.substring("conv_".length());
            if (!key.equals(keyOfAgent.get(agent))) {
                unauthorized.add("conversation " + conversation);
                exchange.sendResponseHeaders(401, -1);
                exchange.close();
                return;
            }
            byte[] reply = ("{\"status\":\"done\",\"transcript\":[{\"tool_calls\":[{\"tool_name\":\"end_call\"}]}]}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, reply.length);
            exchange.getResponseBody().write(reply);
            exchange.close();
        });
        server.start();

        VoicebotPlatformProperties platform = new VoicebotPlatformProperties();
        platform.getBaseUrls().put(VoicebotRegion.US, "http://127.0.0.1:" + server.getAddress().getPort());
        platform.validate();

        configs.put(TENANT_A.toString(), PocBridgeFixtures.config(TENANT_A, AGENT_A, KEY_A, true));
        configs.put(TENANT_B.toString(), PocBridgeFixtures.config(TENANT_B, AGENT_B, KEY_B, true));
        VoicebotConfigProvider provider = mock(VoicebotConfigProvider.class);
        when(provider.find(any())).thenAnswer(i -> Optional.ofNullable(configs.get(i.<UUID>getArgument(0).toString())));

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        doAnswer(i -> redisData.put(i.getArgument(0), i.getArgument(1)))
                .when(ops).set(anyString(), anyString(), any(Duration.class));
        when(ops.get(anyString())).thenAnswer(i -> redisData.get(i.<String>getArgument(0)));
        when(redis.delete(anyString())).thenAnswer(i -> redisData.remove(i.<String>getArgument(0)) != null);
        store = new ElevenLabsBotSessionStore(redis, json.mapper);

        TelephonyAdapter telephony = mock(TelephonyAdapter.class);
        when(telephony.getSession(CALL_A)).thenReturn(Optional.of(call(CALL_A, TENANT_A)));
        when(telephony.getSession(CALL_B)).thenReturn(Optional.of(call(CALL_B, TENANT_B)));

        ElevenLabsClient client = new ElevenLabsClient(platform, json.mapper);
        platformProperties = platform;
        configProvider = provider;
        elevenLabsClient = client;
        telephonyAdapter = telephony;
        voicebot = new ElevenLabsVoicebot(provider, platform, PocBridgeFixtures.slots(), new SimpleMeterRegistry(), client, store, telephony,
                mock(ContactEventService.class), BASE);
        escalation = mock(ElevenLabsEscalationService.class);
        streamEnd = new ElevenLabsStreamEndService(provider, store, client, escalation,
                mock(ElevenLabsHandoffStore.class), PocBridgeFixtures.slots(), BASE);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private static CallSession call(String callSid, UUID tenant) {
        return CallSession.builder().callId(callSid).tenantId(tenant).contactId(UUID.randomUUID())
                .from("+48111111111").to("+48222222222").build();
    }

    private Optional<String> connect(UUID tenant, String callSid) {
        return voicebot.connect(new ElevenLabsVoicebot.Handoff(tenant, UUID.randomUUID(), callSid, UUID.randomUUID(),
                UUID.randomUUID(), "IVR")).twiml();
    }

    private void connectBothInParallel() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            Future<Optional<String>> a = pool.submit(() -> {
                start.await();
                return connect(TENANT_A, CALL_A);
            });
            Future<Optional<String>> b = pool.submit(() -> {
                start.await();
                return connect(TENANT_B, CALL_B);
            });
            start.countDown();
            assertThat(a.get(10, TimeUnit.SECONDS)).isPresent().get().asString()
                    .contains("?tenantId=" + TENANT_A).doesNotContain(TENANT_B.toString());
            assertThat(b.get(10, TimeUnit.SECONDS)).isPresent().get().asString()
                    .contains("?tenantId=" + TENANT_B).doesNotContain(TENANT_A.toString());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("rownolegle polaczenia dwoch tenantow: wlasny agent i klucz, sesje i CallSid osobno, stream-end kazdego")
    void twoTenantsInParallel() throws Exception {
        connectBothInParallel();

        assertThat(unauthorized).as("every request used the key of the agent's own tenant").isEmpty();
        ElevenLabsBotSession a = store.findByCall(CALL_A).orElseThrow();
        ElevenLabsBotSession b = store.findByCall(CALL_B).orElseThrow();
        assertThat(a.tenantId()).isEqualTo(TENANT_A);
        assertThat(a.conversationId()).isEqualTo("conv_" + AGENT_A);
        assertThat(b.tenantId()).isEqualTo(TENANT_B);
        assertThat(b.conversationId()).isEqualTo("conv_" + AGENT_B);
        // the token each agent received opens only the session of its own tenant and call
        assertThat(store.find(tokenOfAgent.get(AGENT_A)).orElseThrow().callSid()).isEqualTo(CALL_A);
        assertThat(store.find(tokenOfAgent.get(AGENT_B)).orElseThrow().callSid()).isEqualTo(CALL_B);
        assertThat(tokenOfAgent.get(AGENT_A)).isNotEqualTo(tokenOfAgent.get(AGENT_B));

        assertThat(streamEnd.twimlAfterStream(TENANT_A, CALL_A, 0, 0, false))
                .isEqualTo(ElevenLabsStreamEndService.HANGUP_TWIML);
        assertThat(streamEnd.twimlAfterStream(TENANT_B, CALL_B, 0, 0, false))
                .isEqualTo(ElevenLabsStreamEndService.HANGUP_TWIML);
        verify(escalation).completeEndedByBot(a);
        verify(escalation).completeEndedByBot(b);
        assertThat(unauthorized).isEmpty();
    }

    @Test
    @DisplayName("stream-end tenanta B z CallSid tenanta A: przeprosiny, bez odczytu rozmowy i bez kolejkowania")
    void callSidOfAnotherTenantIsRefused() throws Exception {
        connectBothInParallel();

        assertThat(streamEnd.twimlAfterStream(TENANT_B, CALL_A, 0, 0, false))
                .isEqualTo(ElevenLabsStreamEndService.UNAVAILABLE_TWIML);
        verifyNoInteractions(escalation);
        assertThat(unauthorized).isEmpty();
    }

    @Test
    @DisplayName("wylaczenie konfiguracji tenanta A w trakcie rozmowy: jej stream-end konczy sie normalnie, "
            + "nowa rozmowa A idzie do kolejki, tenant B bez zmian")
    void disableAffectsOnlyNewCalls() throws Exception {
        connectBothInParallel();
        configs.put(TENANT_A.toString(), PocBridgeFixtures.config(TENANT_A, AGENT_A, KEY_A, false));

        ElevenLabsBotSession a = store.findByCall(CALL_A).orElseThrow();
        assertThat(streamEnd.twimlAfterStream(TENANT_A, CALL_A, 0, 0, false))
                .isEqualTo(ElevenLabsStreamEndService.HANGUP_TWIML);
        verify(escalation).completeEndedByBot(a);

        assertThat(connect(TENANT_A, CALL_A)).as("new call of the disabled tenant is not handed to the bot").isEmpty();
        assertThat(connect(TENANT_B, CALL_B)).isPresent();
        assertThat(unauthorized).isEmpty();
    }

    @Test
    @DisplayName("BE-328 (prawdziwy Redis): limit 1 tenanta A nie wplywa na B; rozmowa A+1 omija register-call, stream-end A zwalnia slot")
    void tenantLimitDoesNotAffectTheOtherTenant() {
        configs.put(TENANT_A.toString(), withLimit(PocBridgeFixtures.config(TENANT_A, AGENT_A, KEY_A, true), 1));
        configs.put(TENANT_B.toString(), withLimit(PocBridgeFixtures.config(TENANT_B, AGENT_B, KEY_B, true), 1));
        VoicebotPlatformProperties limits = platformProperties;
        com.contactcenter.domain.voicebot.VoicebotSlotServiceImpl realSlots =
                new com.contactcenter.domain.voicebot.VoicebotSlotServiceImpl(
                        com.contactcenter.support.RedisTestContainer.stringTemplate(), limits,
                        new io.micrometer.core.instrument.simple.SimpleMeterRegistry());
        // the global set is shared by the whole test JVM; this test starts from a clean one
        com.contactcenter.support.RedisTestContainer.stringTemplate().delete(com.contactcenter.domain.voicebot.VoicebotSlotServiceImpl.GLOBAL_KEY);
        ElevenLabsVoicebot limited = new ElevenLabsVoicebot(configProvider, limits, realSlots,
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry(), elevenLabsClient, store,
                telephonyAdapter, mock(ContactEventService.class), BASE);
        String callA2 = "CA00000000000000000000000000000a02";
        when(telephonyAdapter.getSession(callA2)).thenReturn(Optional.of(call(callA2, TENANT_A)));
        ElevenLabsStreamEndService limitedStreamEnd = new ElevenLabsStreamEndService(configProvider, store,
                elevenLabsClient, escalation, mock(ElevenLabsHandoffStore.class), realSlots, BASE);

        assertThat(limited.connect(handoff(TENANT_A, CALL_A)).twiml()).isPresent();
        ElevenLabsVoicebot.ConnectResult refused = limited.connect(handoff(TENANT_A, callA2));
        assertThat(limited.connect(handoff(TENANT_B, CALL_B)).twiml()).as("B has its own limit").isPresent();

        assertThat(refused.twiml()).isEmpty();
        assertThat(refused.fallbackReason())
                .isEqualTo(ElevenLabsEscalationService.FallbackReason.CAPACITY_REACHED);
        assertThat(tokenOfAgent).as("the refused call never reached ElevenLabs").hasSize(2);
        assertThat(realSlots.activeCount(TENANT_A)).hasValue(1);
        assertThat(realSlots.activeCount(TENANT_B)).hasValue(1);

        limitedStreamEnd.twimlAfterStream(TENANT_A, CALL_A, 0, 0, false);

        assertThat(realSlots.activeCount(TENANT_A)).hasValue(0);
        assertThat(realSlots.activeCount(TENANT_B)).hasValue(1);
        assertThat(limited.connect(handoff(TENANT_A, callA2)).twiml()).isPresent();
        realSlots.release(TENANT_A, callA2);
        realSlots.release(TENANT_B, CALL_B);
    }

    private static VoicebotRuntimeConfig withLimit(VoicebotRuntimeConfig c, Integer limit) {
        return new VoicebotRuntimeConfig(c.tenantId(), c.provider(), c.region(), c.enabled(), c.agentId(), c.apiKey(),
                c.webhookSecret(), c.toolSecretSha256(), c.toolSecretRotatedAt(), c.toolSecretPreviousSha256(),
                c.toolSecretPreviousExpiresAt(), limit, c.version());
    }

    private static ElevenLabsVoicebot.Handoff handoff(UUID tenant, String callSid) {
        return new ElevenLabsVoicebot.Handoff(tenant, UUID.randomUUID(), callSid, UUID.randomUUID(), UUID.randomUUID(), "IVR");
    }
}
