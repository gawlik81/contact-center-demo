package com.contactcenter.domain.voicebot.elevenlabs;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.voicebot.VoicebotPlatformProperties;
import com.contactcenter.domain.voicebot.VoicebotProviderType;
import com.contactcenter.domain.voicebot.VoicebotRegion;
import com.contactcenter.domain.voicebot.VoicebotRuntimeConfig;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * BE-323: the client works on the credentials of the tenant of the call; the address comes from the platform's region
 * map; every failure of register-call ends in the queue fallback; the API key never reaches logs or exceptions.
 */
@SuppressWarnings("deprecation")
@DisplayName("ElevenLabsClient - wielu tenantow, regiony, fallback i brak klucza w logach (BE-323)")
class ElevenLabsMultiTenantClientTest {

    private static final String KEY_A = "key-of-tenant-A-0001";
    private static final String KEY_B = "key-of-tenant-B-0002";
    private static final UUID TENANT_A = UUID.randomUUID();
    private static final UUID TENANT_B = UUID.randomUUID();
    private static final String TWIML = "<Response><Connect><Stream url=\"wss://api.elevenlabs.io/v1/convai/conversation\">"
            + "<Parameter name=\"conversation_id\" value=\"conv_abc\" /></Stream></Connect></Response>";
    private static final String CALL = "CA0123456789abcdef0123456789abcdef";

    private record Seen(String method, String path, String apiKey, String agentId) {}

    /** Local stand-in of one ElevenLabs region. */
    private static final class Region implements AutoCloseable {
        final List<Seen> seen = new CopyOnWriteArrayList<>();
        final CountDownLatch release = new CountDownLatch(1);
        volatile int status = 200;
        volatile String body = TWIML;
        volatile boolean stall;
        private final HttpServer server;
        private final ObjectMapper mapper = JsonMapper.builder().build();

        Region() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newCachedThreadPool());
            server.createContext("/", exchange -> {
                String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                JsonNode json = request.isEmpty() ? null : mapper.readTree(request);
                seen.add(new Seen(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                        exchange.getRequestHeaders().getFirst("xi-api-key"),
                        json == null ? null : json.path("agent_id").asString(null)));
                if (stall) {
                    try {
                        release.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
                if (bytes.length > 0) {
                    exchange.getResponseBody().write(bytes);
                }
                exchange.close();
            });
            server.start();
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        @Override
        public void close() {
            release.countDown();
            server.stop(0);
        }
    }

    private final ObjectMapper objectMapper = JsonMapper.builder().build();
    private Region us;
    private Region eu;
    private ElevenLabsClient client;
    private VoicebotPlatformProperties platform;
    private ListAppender<ILoggingEvent> logs;
    private Logger rootLogger;
    private Level previousRootLevel;

    @BeforeEach
    void setUp() throws IOException {
        us = new Region();
        eu = new Region();
        platform = new VoicebotPlatformProperties();
        platform.getBaseUrls().put(VoicebotRegion.US, us.url());
        platform.getBaseUrls().put(VoicebotRegion.EU, eu.url());
        platform.setReadTimeout(Duration.ofMillis(800));
        platform.validate();
        client = new ElevenLabsClient(platform, objectMapper);

        rootLogger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        logs = new ListAppender<>();
        logs.start();
        rootLogger.addAppender(logs);
        previousRootLevel = rootLogger.getLevel();
        rootLogger.setLevel(Level.DEBUG);
    }

    @AfterEach
    void tearDown() {
        rootLogger.detachAppender(logs);
        rootLogger.setLevel(previousRootLevel); // a leaked DEBUG root floods the whole test JVM
        us.close();
        eu.close();
    }

    private static VoicebotRuntimeConfig config(UUID tenant, VoicebotRegion region, String key, String agent) {
        return new VoicebotRuntimeConfig(tenant, VoicebotProviderType.ELEVENLABS, region, true, agent, key, null,
                new byte[32], null, null, null, null, 1L);
    }

    private ElevenLabsClient.RegisteredCall register(VoicebotRuntimeConfig config) {
        return client.registerCall(config, "+48111111111", "+48222222222", Map.of("cc_session_token", "tok"),
                Duration.ofMillis(800));
    }

    private String everythingLogged() {
        StringBuilder text = new StringBuilder();
        for (ILoggingEvent event : new ArrayList<>(logs.list)) {
            text.append(event.getFormattedMessage()).append('\n');
            if (event.getThrowableProxy() != null) {
                text.append(ThrowableProxyUtil.asString(event.getThrowableProxy())).append('\n');
            }
        }
        return text.toString();
    }

    @Test
    @DisplayName("dwaj tenanci na jednym regionie: xi-api-key i agent_id zgodne z tenantem wywolania")
    void twoTenantsSameRegionUseTheirOwnKeyAndAgent() {
        register(config(TENANT_A, VoicebotRegion.US, KEY_A, "agent_A"));
        register(config(TENANT_B, VoicebotRegion.US, KEY_B, "agent_B"));
        register(config(TENANT_A, VoicebotRegion.US, KEY_A, "agent_A"));

        assertThat(us.seen).extracting(Seen::apiKey, Seen::agentId).containsExactly(
                org.assertj.core.groups.Tuple.tuple(KEY_A, "agent_A"),
                org.assertj.core.groups.Tuple.tuple(KEY_B, "agent_B"),
                org.assertj.core.groups.Tuple.tuple(KEY_A, "agent_A"));
        assertThat(us.seen).extracting(Seen::path).containsOnly("/v1/convai/twilio/register-call");
        assertThat(eu.seen).isEmpty();
    }

    @Test
    @DisplayName("region tenanta wybiera adres z mapy platformy: US i EU trafiaja do osobnych hostow")
    void regionSelectsBaseUrlFromPlatformMap() {
        register(config(TENANT_A, VoicebotRegion.US, KEY_A, "agent_A"));
        register(config(TENANT_B, VoicebotRegion.EU, KEY_B, "agent_B"));

        assertThat(us.seen).extracting(Seen::apiKey, Seen::agentId)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(KEY_A, "agent_A"));
        assertThat(eu.seen).extracting(Seen::apiKey, Seen::agentId)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(KEY_B, "agent_B"));
    }

    @Test
    @DisplayName("odczyt rozmowy tez na kluczu i regionie tenanta")
    void fetchConversationUsesTenantCredentials() {
        eu.body = "{\"status\":\"done\",\"transcript\":[]}";

        client.fetchConversation(config(TENANT_B, VoicebotRegion.EU, KEY_B, "agent_B"), "conv_abc");

        assertThat(eu.seen).singleElement().satisfies(s -> {
            assertThat(s.method()).isEqualTo("GET");
            assertThat(s.path()).isEqualTo("/v1/convai/conversations/conv_abc");
            assertThat(s.apiKey()).isEqualTo(KEY_B);
        });
        assertThat(us.seen).isEmpty();
    }

    @Test
    @DisplayName("region bez adresu w mapie albo bez regionu w konfiguracji: wyjatek, zadne zadanie nie wychodzi")
    void unusableConfigurationSendsNothing() {
        platform.getBaseUrls().remove(VoicebotRegion.IN);

        assertThatThrownBy(() -> register(config(TENANT_A, VoicebotRegion.IN, KEY_A, "agent_A")))
                .isInstanceOf(ElevenLabsException.class).hasMessageNotContaining(KEY_A);
        assertThatThrownBy(() -> register(config(TENANT_A, null, KEY_A, "agent_A")))
                .isInstanceOf(ElevenLabsException.class);
        assertThatThrownBy(() -> register(config(TENANT_A, VoicebotRegion.US, KEY_A, " ")))
                .isInstanceOf(ElevenLabsException.class);
        assertThatThrownBy(() -> register(null)).isInstanceOf(ElevenLabsException.class);
        assertThat(us.seen).isEmpty();
        assertThat(eu.seen).isEmpty();
    }

    @Test
    @DisplayName("klucz z niedozwolonym znakiem lub brak klucza: wyjatek bez klucza, brak zadania")
    void unusableKeyIsNeverEchoed() {
        for (String key : new String[] {"ab\u0001cd-secret-key", "has space-secret-key", "", null}) {
            assertThatThrownBy(() -> register(config(TENANT_A, VoicebotRegion.US, key, "agent_A")))
                    .isInstanceOf(ElevenLabsException.class)
                    .hasMessageNotContaining("secret-key");
        }
        assertThat(us.seen).isEmpty();
    }

    @Test
    @DisplayName("klucz API nie trafia do wyjatkow, logow, toString klienta ani konfiguracji (takze przy bledzie HTTP)")
    void keyNeverLeaks() {
        us.status = 500;
        us.body = "{\"detail\":\"echo " + KEY_A + "\"}";
        VoicebotRuntimeConfig config = config(TENANT_A, VoicebotRegion.US, KEY_A, "agent_A");

        assertThatThrownBy(() -> register(config)).isInstanceOfSatisfying(ElevenLabsException.class, e -> {
            assertThat(e.getMessage()).doesNotContain(KEY_A);
            assertThat(e.toString()).doesNotContain(KEY_A);
        });
        assertThatThrownBy(() -> client.fetchConversation(config, "conv_abc")).isInstanceOf(ElevenLabsException.class)
                .hasMessageNotContaining(KEY_A);
        assertThatThrownBy(() -> register(config(TENANT_A, VoicebotRegion.US, "ab\u0001" + KEY_A, "agent_A")))
                .hasMessageNotContaining(KEY_A);
        // unreachable host: the JDK's own exception must not carry the header either
        platform.getBaseUrls().put(VoicebotRegion.SG, "http://127.0.0.1:1");
        assertThatThrownBy(() -> register(config(TENANT_A, VoicebotRegion.SG, KEY_A, "agent_A")))
                .isInstanceOfSatisfying(ElevenLabsException.class, e -> {
                    assertThat(e.getMessage()).doesNotContain(KEY_A);
                    assertThat(e.getCause() == null ? "" : e.getCause().toString()).doesNotContain(KEY_A);
                });

        assertThat(client.toString()).doesNotContain(KEY_A);
        assertThat(config.toString()).doesNotContain(KEY_A);
        assertThat(everythingLogged()).doesNotContain(KEY_A);
    }

    // ---------------------------------------------------------------------------- fallback of the whole handoff

    private ElevenLabsVoicebot voicebot(ContactEventService events, ElevenLabsBotSessionStore store) {
        return voicebot(events, store, TENANT_A);
    }

    private ElevenLabsVoicebot voicebot(ContactEventService events, ElevenLabsBotSessionStore store,
                                        UUID callTenant) {
        TelephonyAdapter telephony = mock(TelephonyAdapter.class);
        when(telephony.getSession(CALL)).thenReturn(Optional.of(CallSession.builder()
                .callId(CALL).tenantId(callTenant).contactId(UUID.randomUUID()).from("+48111111111").to("+48222222222")
                .build()));
        return new ElevenLabsVoicebot(PocBridgeFixtures.provider(
                PocBridgeFixtures.config(TENANT_A, PocBridgeFixtures.AGENT_ID, KEY_A, true)), platform, PocBridgeFixtures.slots(), new SimpleMeterRegistry(), client, store, telephony, events,
                "https://cc.example.com");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "400|{\"detail\":\"bad\"}",
            "401|{\"detail\":\"wrong region or key\"}",
            "404|not found",
            "422|{}",
            "429|{\"detail\":\"limit\"}",
            "500|oops",
            "503|",
            "200|not xml at all",
            "200|<Response><Dial>+48700000000</Dial></Response>",
            "200|{\"twiml\":\"x\"}"})
    @DisplayName("kazdy nie-2xx i kazde nie-TwiML z register-call: przekazanie nieudane (pusty wynik = kolejka), "
            + "sesja bota usunieta, klucz poza logami")
    void registerCallFailureFallsBackToQueue(int status, String body) {
        us.status = status;
        us.body = body == null ? "" : body;
        ContactEventService events = mock(ContactEventService.class);
        ElevenLabsBotSessionStore store = mock(ElevenLabsBotSessionStore.class);
        when(store.newToken()).thenReturn("tok");

        Optional<String> twiml = voicebot(events, store).connect(
                new ElevenLabsVoicebot.Handoff(TENANT_A, UUID.randomUUID(), CALL, UUID.randomUUID(), UUID.randomUUID(), "IVR")).twiml();

        assertThat(twiml).isEmpty();
        verifyNoInteractions(events);
        verify(store, org.mockito.Mockito.atLeastOnce()).delete("tok");
        assertThat(everythingLogged()).doesNotContain(KEY_A);
    }

    @Test
    @DisplayName("timeout register-call: przekazanie nieudane (kolejka) w budzecie czasu, klucz poza logami")
    void registerCallTimeoutFallsBackToQueue() {
        us.stall = true;
        platform.setReadTimeout(Duration.ofMillis(600));
        ElevenLabsBotSessionStore store = mock(ElevenLabsBotSessionStore.class);
        when(store.newToken()).thenReturn("tok");
        long start = System.nanoTime();

        Optional<String> twiml = voicebot(mock(ContactEventService.class), store).connect(
                new ElevenLabsVoicebot.Handoff(TENANT_A, UUID.randomUUID(), CALL, UUID.randomUUID(), UUID.randomUUID(), "IVR")).twiml();

        assertThat(twiml).isEmpty();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
        assertThat(everythingLogged()).doesNotContain(KEY_A);
    }

    @Test
    @DisplayName("tenant bez konfiguracji: przekazanie nieudane bez zadnego zadania HTTP")
    void tenantWithoutConfigurationFallsBack() {
        ElevenLabsBotSessionStore store = mock(ElevenLabsBotSessionStore.class);
        ElevenLabsVoicebot voicebot = voicebot(mock(ContactEventService.class), store, TENANT_B);

        Optional<String> twiml = voicebot.connect(
                new ElevenLabsVoicebot.Handoff(TENANT_B, UUID.randomUUID(), CALL, UUID.randomUUID(), UUID.randomUUID(), "IVR")).twiml();

        assertThat(twiml).isEmpty();
        assertThat(us.seen).isEmpty();
        verify(store, org.mockito.Mockito.never()).save(anyString(), any());
    }
}
