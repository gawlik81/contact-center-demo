package com.contactcenter.domain.voicebot.elevenlabs;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.contactcenter.domain.voicebot.VoicebotConnectionProbe.AgentSettings;
import com.contactcenter.domain.voicebot.VoicebotConnectionProbe.Outcome;
import com.contactcenter.domain.voicebot.VoicebotConnectionProbe.Result;
import com.contactcenter.domain.voicebot.VoicebotPlatformProperties;
import com.contactcenter.domain.voicebot.VoicebotRegion;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("BE-330: ElevenLabsConnectionProbe - GET agent, mapowanie wynikow, brak klucza i ciala w logach")
class ElevenLabsConnectionProbeTest {

    private static final String KEY = "secret-key-of-the-form-0001";
    private static final String AGENT = "agent_0123-abc";
    private static final String PRIVATE = "SYSTEM-PROMPT-AND-OWNER-DATA";

    private record Seen(String method, String rawUri, String apiKey) {}

    private final List<Seen> seen = new CopyOnWriteArrayList<>();
    private final CountDownLatch release = new CountDownLatch(1);
    private volatile int status = 200;
    private volatile String body = agent("\"wh_1\"", "[\"transcript\"]", -1, false, false);
    private volatile boolean stall;
    private HttpServer server;
    private ListAppender<ILoggingEvent> logs;
    private Logger logger;
    private Level previousLevel;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            seen.add(new Seen(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                    exchange.getRequestHeaders().getFirst("xi-api-key")));
            if (stall) {
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Location", "http://example.invalid/");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        logger = (Logger) LoggerFactory.getLogger("com.contactcenter.domain.voicebot");
        previousLevel = logger.getLevel();
        logger.setLevel(Level.TRACE);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        release.countDown();
        server.stop(0);
        logger.detachAppender(logs);
        logger.setLevel(previousLevel);
    }

    private static String agent(String webhookId, String events, int limit, boolean burst, boolean queueing) {
        return """
                {"agent_id":"agent_0123-abc","name":"%s","conversation_config":{"prompt":"%s"},
                 "platform_settings":{"workspace_overrides":{"webhooks":{"post_call_webhook_id":%s,"events":%s}},
                   "call_limits":{"agent_concurrency_limit":%d,"bursting_enabled":%s,"daily_limit":100000},
                   "queueing_config":{"enabled":%s,"wait_timeout_seconds":180}}}
                """.formatted(PRIVATE, PRIVATE, webhookId, events, limit, burst, queueing);
    }

    private ElevenLabsConnectionProbe probe(String baseUrl) {
        VoicebotPlatformProperties platform = new VoicebotPlatformProperties();
        platform.setBaseUrls(Map.of(VoicebotRegion.US, baseUrl, VoicebotRegion.EU, baseUrl,
                VoicebotRegion.IN, baseUrl, VoicebotRegion.SG, baseUrl));
        platform.setReadTimeout(Duration.ofMillis(700));
        JsonMapper mapper = JsonMapper.builder().build();
        return new ElevenLabsConnectionProbe(new ElevenLabsClient(platform, mapper), mapper);
    }

    private Result probe() {
        return probe("http://127.0.0.1:" + server.getAddress().getPort()).probe(VoicebotRegion.US, KEY, AGENT);
    }

    private void assertNothingLeaked() {
        assertThat(logs.list).allSatisfy(event -> {
            String text = event.getFormattedMessage()
                    + (event.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(event.getThrowableProxy()));
            assertThat(text).doesNotContain(KEY, PRIVATE);
        });
    }

    @Test
    @DisplayName("200: jeden GET /v1/convai/agents/{id} z xi-api-key, odczyt waskich pol")
    void ok() {
        Result result = probe();

        assertThat(result.outcome()).isEqualTo(Outcome.OK);
        assertThat(result.agent()).isEqualTo(new AgentSettings(true, true, false, false, null));
        assertThat(seen).containsExactly(new Seen("GET", "/v1/convai/agents/" + AGENT, KEY));
        assertThat(result.toString()).doesNotContain(PRIVATE);
        assertNothingLeaked();
    }

    @Test
    @DisplayName("200: burst, kolejka, limit agenta, brak zdarzenia transcript")
    void settings() {
        body = agent("\"wh_1\"", "[\"audio\"]", 3, true, true);

        assertThat(probe().agent()).isEqualTo(new AgentSettings(true, false, true, true, 3));
    }

    @ParameterizedTest
    @ValueSource(strings = {"99999999999", "-99999999999", "99999999999999999999999", "-1", "1.5", "\"3\""})
    @DisplayName("agent_concurrency_limit spoza int albo nie-liczba: brak limitu, bez wyjatku")
    void unusableConcurrencyLimit(String value) {
        body = "{\"agent_id\":\"a\",\"platform_settings\":{\"call_limits\":{\"agent_concurrency_limit\":" + value + "}}}";

        Result result = probe();

        assertThat(result.outcome()).isEqualTo(Outcome.OK);
        assertThat(result.agent().agentConcurrencyLimit()).isNull();
    }

    @Test
    @DisplayName("cialo ponad limit 2 MB: UNKNOWN; tuz ponizej limitu: OK")
    void responseSizeLimit() {
        String head = "{\"agent_id\":\"a\",\"name\":\"";
        String tail = "\"}";
        int free = ElevenLabsClient.MAX_RESPONSE_BYTES - head.length() - tail.length();

        body = head + "x".repeat(free) + tail;
        assertThat(probe().outcome()).isEqualTo(Outcome.OK);

        body = head + "x".repeat(free + 1) + tail;
        assertThat(probe()).isEqualTo(Result.failed(Outcome.UNKNOWN));

        body = head + "x".repeat(3 * ElevenLabsClient.MAX_RESPONSE_BYTES) + tail;
        assertThat(probe()).isEqualTo(Result.failed(Outcome.UNKNOWN));
        assertNothingLeaked();
    }

    @Test
    @DisplayName("200 bez webhooka i bez platform_settings: webhook=false")
    void noWebhook() {
        body = agent("null", "[]", -1, false, false);
        assertThat(probe().agent().postCallWebhook()).isFalse();

        body = "{\"agent_id\":\"agent_0123-abc\"}";
        assertThat(probe().agent()).isEqualTo(new AgentSettings(false, false, false, false, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"<html>SYSTEM-PROMPT-AND-OWNER-DATA</html>", "{\"x\":\"SYSTEM-PROMPT-AND-OWNER-DATA\"", "[]", ""})
    @DisplayName("200 z cialem, ktore nie jest agentem: UNKNOWN, cialo nie trafia do logow")
    void notAnAgent(String response) {
        body = response;

        assertThat(probe()).isEqualTo(Result.failed(Outcome.UNKNOWN));
        assertNothingLeaked();
    }

    @ParameterizedTest
    @CsvSource({"401,UNAUTHORIZED", "403,UNAUTHORIZED", "404,AGENT_NOT_FOUND", "429,RATE_LIMITED",
            "302,UNKNOWN", "422,UNKNOWN", "500,UNKNOWN", "503,UNREACHABLE"})
    @DisplayName("statusy HTTP: kod wyniku, jedna proba, bez przekierowan i bez ciala w logach")
    void statuses(int http, Outcome expected) {
        status = http;
        body = "{\"detail\":{\"status\":\"missing_permissions\",\"message\":\"" + PRIVATE + " " + KEY + "\"}}";

        assertThat(probe()).isEqualTo(Result.failed(expected));
        assertThat(seen).hasSize(1);
        assertNothingLeaked();
    }

    @Test
    @DisplayName("adres wynika z regionu: inny region = inny host z mapy platformy")
    void regionPicksTheHost() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        String closed = "http://127.0.0.1:" + closedPort;
        VoicebotPlatformProperties platform = new VoicebotPlatformProperties();
        platform.setBaseUrls(Map.of(VoicebotRegion.US, closed, VoicebotRegion.IN, closed, VoicebotRegion.SG, closed,
                VoicebotRegion.EU, "http://127.0.0.1:" + server.getAddress().getPort()));
        JsonMapper mapper = JsonMapper.builder().build();
        ElevenLabsConnectionProbe probe =
                new ElevenLabsConnectionProbe(new ElevenLabsClient(platform, mapper), mapper);

        assertThat(probe.probe(VoicebotRegion.US, KEY, AGENT).outcome()).isEqualTo(Outcome.UNREACHABLE);
        assertThat(seen).isEmpty();
        assertThat(probe.probe(VoicebotRegion.EU, KEY, AGENT).outcome()).isEqualTo(Outcome.OK);
        assertThat(seen).hasSize(1);
    }

    @Test
    @DisplayName("brak odpowiedzi w limicie: TIMEOUT")
    void timeout() {
        stall = true;

        assertThat(probe()).isEqualTo(Result.failed(Outcome.TIMEOUT));
        assertNothingLeaked();
    }

    @Test
    @DisplayName("odmowa polaczenia: UNREACHABLE")
    void unreachable() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }

        assertThat(probe("http://127.0.0.1:" + port).probe(VoicebotRegion.US, KEY, AGENT))
                .isEqualTo(Result.failed(Outcome.UNREACHABLE));
        assertNothingLeaked();
    }

    @ParameterizedTest
    @ValueSource(strings = {"../user", "a/b", "a?x=1", "a#b", "..", "a%2F", "a b", "@evil.example", ""})
    @DisplayName("agentId mogacy zmienic sciezke lub host: zadne zadanie nie wychodzi")
    void unsafeAgentId(String agentId) {
        Result result = probe("http://127.0.0.1:" + server.getAddress().getPort())
                .probe(VoicebotRegion.US, KEY, agentId);

        assertThat(result.outcome()).isEqualTo(Outcome.UNKNOWN);
        assertThat(seen).isEmpty();
        assertNothingLeaked();
    }
}
