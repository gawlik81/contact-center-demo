package com.contactcenter.domain.voicebot.elevenlabs;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.contactcenter.domain.voicebot.VoicebotPlatformProperties;
import com.contactcenter.domain.voicebot.VoicebotProviderType;
import com.contactcenter.domain.voicebot.VoicebotRegion;
import com.contactcenter.domain.voicebot.VoicebotRuntimeConfig;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/** BE-329: live count against a local stand-in of ElevenLabs (no real call). */
@DisplayName("BE-329: ElevenLabsLiveCount")
class ElevenLabsLiveCountTest {

    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final AtomicLong nanos = new AtomicLong();
    private volatile int status = 200;
    private volatile String body = "{\"count\": 4}";
    private volatile long delayMillis;
    private final ExecutorService serverThreads = Executors.newCachedThreadPool();
    private HttpServer server;
    private ElevenLabsLiveCount liveCount;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestURI() + " " + exchange.getRequestHeaders().getFirst("xi-api-key"));
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        // requests must not queue behind each other: a second upstream request has to be visible to the test
        server.setExecutor(serverThreads);
        server.start();
        VoicebotPlatformProperties platform = new VoicebotPlatformProperties();
        platform.setBaseUrls(Map.of(VoicebotRegion.US, "http://127.0.0.1:" + server.getAddress().getPort()));
        platform.setReadTimeout(Duration.ofSeconds(1));
        liveCount = new ElevenLabsLiveCount(
                new ElevenLabsClient(platform, JsonMapper.builder().build()), nanos::get);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
        serverThreads.shutdownNow();
    }

    private static VoicebotRuntimeConfig config(UUID tenant, long version) {
        return config(tenant, version, "agent 1&x");
    }

    private static VoicebotRuntimeConfig config(UUID tenant, long version, String agentId) {
        return new VoicebotRuntimeConfig(tenant, VoicebotProviderType.ELEVENLABS, VoicebotRegion.US, true,
                agentId, "key-123", null, new byte[32], null, null, null, 3, version);
    }

    @Test
    @DisplayName("liczba dla agenta tenanta, cache 15 s, nowa wersja konfiguracji pyta od razu")
    void countedAndCached() {
        UUID tenant = UUID.randomUUID();

        assertThat(liveCount.liveCalls(config(tenant, 1))).hasValue(4);
        assertThat(liveCount.liveCalls(config(tenant, 1))).hasValue(4);
        assertThat(requests).containsExactly("/v1/convai/analytics/live-count?agent_id=agent+1%26x key-123");

        liveCount.liveCalls(config(tenant, 2));
        liveCount.liveCalls(config(UUID.randomUUID(), 1));
        assertThat(requests).hasSize(3);

        nanos.addAndGet(ElevenLabsLiveCount.TTL.plusSeconds(1).toNanos());
        liveCount.liveCalls(config(tenant, 2));
        assertThat(requests).hasSize(4);
    }

    @Test
    @DisplayName("401, 500, nie-JSON, brak pola i liczba ujemna: pusto, blad tez cache'owany")
    void failuresAreEmptyAndCached() {
        for (String[] answer : new String[][]{{"401", "{}"}, {"500", "x"}, {"200", "not json"},
                {"200", "{}"}, {"200", "{\"count\":\"7\"}"}, {"200", "{\"count\":-1}"}}) {
            status = Integer.parseInt(answer[0]);
            body = answer[1];
            assertThat(liveCount.liveCalls(config(UUID.randomUUID(), 1))).as(answer[1]).isEqualTo(OptionalLong.empty());
        }
        VoicebotRuntimeConfig failing = config(UUID.randomUUID(), 1);
        status = 401;
        int before = requests.size();
        liveCount.liveCalls(failing);
        liveCount.liveCalls(failing);
        assertThat(requests).hasSize(before + 1);
    }

    @Test
    @DisplayName("timeout: pusto")
    void timeout() {
        delayMillis = 2500;
        VoicebotRuntimeConfig config = config(UUID.randomUUID(), 1);

        assertThat(liveCount.liveCalls(config)).isEmpty();
        assertThat(liveCount.liveCalls(config)).isEmpty();

        assertThat(requests).hasSize(1);
    }

    @Test
    @DisplayName("single flight: 16 rownoleglych odczytow przy wolnej odpowiedzi to 1 zadanie i ten sam wynik")
    void concurrentReadsShareOneRequest() throws Exception {
        delayMillis = 400;
        VoicebotRuntimeConfig config = config(UUID.randomUUID(), 1);
        ExecutorService callers = Executors.newFixedThreadPool(16);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<OptionalLong>> results = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                results.add(callers.submit(() -> {
                    go.await();
                    return liveCount.liveCalls(config);
                }));
            }
            go.countDown();
            for (Future<OptionalLong> result : results) {
                assertThat(result.get(5, TimeUnit.SECONDS)).hasValue(4);
            }
        } finally {
            callers.shutdownNow();
        }

        assertThat(requests).hasSize(1);
    }

    @Test
    @DisplayName("ta sama wersja, inny agent (usunieta i utworzona od nowa konfiguracja): bez starej wartosci")
    void recreatedConfigurationDoesNotReuseTheValue() {
        UUID tenant = UUID.randomUUID();

        liveCount.liveCalls(config(tenant, 0));
        body = "{\"count\": 9}";

        assertThat(liveCount.liveCalls(config(tenant, 0, "agent_2"))).hasValue(9);
    }

    @Test
    @DisplayName("klucz API nie trafia do logow (DEBUG): sukces, 401 z kluczem w tresci, zla odpowiedz, timeout")
    void apiKeyIsNeverLogged() {
        // appender on the package logger itself: com.contactcenter may not be additive to the root one
        Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        Logger own = (Logger) LoggerFactory.getLogger("com.contactcenter.domain.voicebot.elevenlabs");
        Level previous = own.getLevel();
        Level previousRoot = root.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        own.setLevel(Level.DEBUG);
        root.setLevel(Level.DEBUG); // HTTP client libraries must not log the key either
        root.addAppender(appender);
        own.addAppender(appender);
        try {
            liveCount.liveCalls(config(UUID.randomUUID(), 1));
            status = 401;
            body = "{\"detail\": \"bad key key-123\"}";
            liveCount.liveCalls(config(UUID.randomUUID(), 1));
            status = 200;
            body = "key-123 is not json";
            liveCount.liveCalls(config(UUID.randomUUID(), 1));
            delayMillis = 2500;
            liveCount.liveCalls(config(UUID.randomUUID(), 1));
        } finally {
            root.detachAppender(appender);
            own.detachAppender(appender);
            own.setLevel(previous);
            root.setLevel(previousRoot);
        }

        assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(message -> message.contains("HTTP 401"));
        assertThat(appender.list).allSatisfy(event -> {
            assertThat(event.getFormattedMessage()).doesNotContain("key-123");
            assertThat(event.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(event.getThrowableProxy()))
                    .doesNotContain("key-123");
        });
    }
}
