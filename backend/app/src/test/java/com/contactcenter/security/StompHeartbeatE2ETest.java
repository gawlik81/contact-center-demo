package com.contactcenter.security;

import com.contactcenter.domain.presence.AgentPresenceRegistry;
import com.contactcenter.infrastructure.config.WebSocketConfig;
import com.contactcenter.api.websocket.WebSocketController;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.autoconfigure.websocket.servlet.WebSocketServletAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;

import java.net.URI;
import java.util.ArrayList;

/**
 * BE-274: heartbeat STOMP serwera (SimpleBroker) end-to-end: prawdziwy Tomcat, prawdziwa {@link WebSocketConfig},
 * surowy klient WebSocket (ramki tekstowe), zeby widziec dokladnie to, co idzie po drucie (CONNECTED, "\n", ERROR, close).
 * Wartosci skrocone: serwer 200/300 ms (tick = 200 ms), wiec cisza klienta z cx=300 jest karana po 3 x max(300,300) = 900 ms.
 */
@SpringBootTest(classes = StompHeartbeatE2ETest.TestApp.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"websocket.heartbeat.server-outgoing-ms=200", "websocket.heartbeat.server-incoming-ms=300"})
@DisplayName("STOMP heartbeat serwera end-to-end (BE-274)")
class StompHeartbeatE2ETest {

    static final UUID T1 = UUID.fromString("11111111-1111-1111-1111-111111111111");
    static final UUID AGENT1 = UUID.fromString("a1a1a1a1-a1a1-a1a1-a1a1-a1a1a1a1a1a1");

    @Configuration
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebSocketServletAutoConfiguration.class, WebMvcAutoConfiguration.class,
            JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class})
    @Import({WebSocketConfig.class, WebSocketAuthInterceptor.class,
            StompDestinationAuthorizationInterceptor.class, WebSocketController.class,
            com.contactcenter.infrastructure.websocket.WebSocketSessionRegistry.class,
            com.contactcenter.infrastructure.websocket.WebSocketSessionProperties.class,
            com.contactcenter.infrastructure.websocket.WebSocketSessionCloser.class})
    static class TestApp {
        @Bean
        JwtParser jwtParser() {
            JwtParser parser = Mockito.mock(JwtParser.class);
            Mockito.when(parser.parse(anyString())).thenAnswer(inv -> new JwtParser.JwtClaims(T1, AGENT1, "AGENT",
                    AGENT1.toString(), Instant.now().plusSeconds(600)));
            return parser;
        }

        @Bean
        TokenBlacklistService tokenBlacklistService() {
            return Mockito.mock(TokenBlacklistService.class);
        }

        @Bean
        TokenRevocationService tokenRevocationService() {
            return Mockito.mock(TokenRevocationService.class);
        }

        @Bean
        com.contactcenter.domain.tenant.TenantStatusGate tenantStatusGate() {
            return Mockito.mock(com.contactcenter.domain.tenant.TenantStatusGate.class);
        }

        @Bean
        AgentPresenceRegistry agentPresenceRegistry() {
            return Mockito.mock(AgentPresenceRegistry.class);
        }

        @Bean
        MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }
    }

    @LocalServerPort
    int port;

    @Autowired
    SimpleBrokerMessageHandler brokerHandler;

    @Autowired
    MeterRegistry meters;

    /** Surowy klient: zapisuje ramki z timestampami i status zamkniecia. */
    private static final class RawClient extends TextWebSocketHandler {
        record Frame(long atNanos, String text) { }

        final BlockingQueue<Frame> frames = new LinkedBlockingQueue<>();
        final CountDownLatch closed = new CountDownLatch(1);
        volatile CloseStatus closeStatus;
        volatile long connectSentNanos;
        WebSocketSession ws;

        @Override
        protected void handleTextMessage(WebSocketSession session, TextMessage message) {
            frames.add(new Frame(System.nanoTime(), message.getPayload()));
        }

        @Override
        public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
            closeStatus = status;
            closed.countDown();
        }

        Frame next(long timeoutMs) throws InterruptedException {
            return frames.poll(timeoutMs, TimeUnit.MILLISECONDS);
        }
    }

    private RawClient connect(String heartBeat) throws Exception {
        RawClient client = new RawClient();
        client.ws = new StandardWebSocketClient()
                .execute(client, new WebSocketHttpHeaders(), URI.create("ws://localhost:" + port + "/ws-native"))
                .get(10, TimeUnit.SECONDS);
        client.connectSentNanos = System.nanoTime();
        client.ws.sendMessage(new TextMessage("CONNECT\naccept-version:1.2\nheart-beat:" + heartBeat
                + "\nAuthorization:Bearer any\n\n\0"));
        return client;
    }

    private double timeouts() {
        var c = meters.find(StompErrorCodeHandler.METRIC_HEARTBEAT_TIMEOUT).counter();
        return c == null ? 0 : c.count();
    }

    @Test
    @DisplayName("(a) CONNECTED zwraca heart-beat serwera sx,sy")
    void connectedAdvertisesServerHeartbeat() throws Exception {
        RawClient c = connect("0,0");
        try {
            RawClient.Frame f = c.next(10_000);
            assertThat(f).isNotNull();
            assertThat(f.text()).startsWith("CONNECTED").contains("heart-beat:200,300");
            // brak heartbeatow po obu stronach => nic poza CONNECTED i sesja zyje
            assertThat(c.next(900)).isNull();
            assertThat(c.ws.isOpen()).isTrue();
        } finally {
            c.ws.close();
        }
    }

    @Test
    @DisplayName("(b) klient z heart-beat:0,200 dostaje ramki heartbeat (\\n) w oczekiwanym odstepie")
    void serverSendsHeartbeatFrames() throws Exception {
        RawClient c = connect("0,200");
        try {
            assertThat(c.next(10_000).text()).startsWith("CONNECTED");
            List<Long> at = new ArrayList<>();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (at.size() < 5 && System.nanoTime() < deadline) {
                RawClient.Frame f = c.next(1000);
                if (f != null) {
                    assertThat(f.text()).as("heartbeat to sam EOL").isEqualTo("\n");
                    at.add(f.atNanos());
                }
            }
            assertThat(at).hasSizeGreaterThanOrEqualTo(5);
            for (int i = 1; i < at.size(); i++) {
                long gapMs = TimeUnit.NANOSECONDS.toMillis(at.get(i) - at.get(i - 1));
                // interwal = max(cy=200, sx=200) ale sprawdzany co tick (200 ms) => 200..~450 ms
                assertThat(gapMs).as("odstep heartbeatow #" + i).isBetween(150L, 1500L);
            }
        } finally {
            c.ws.close();
        }
    }

    @Test
    @DisplayName("negocjacja: cy=1000 > sx => pierwszy heartbeat nie wczesniej niz max(cy, sx); potem co tick brokera")
    void negotiatedServerWriteIntervalIsMaxOfClientAndServer() throws Exception {
        RawClient c = connect("0,1000");
        try {
            assertThat(c.next(10_000).text()).startsWith("CONNECTED");
            RawClient.Frame first = c.next(3000);
            RawClient.Frame second = c.next(3000);
            assertThat(first).isNotNull();
            assertThat(second).isNotNull();
            assertThat(TimeUnit.NANOSECONDS.toMillis(first.atNanos() - c.connectSentNanos)).as("1. heartbeat po >= max(cy, sx)")
                    .isGreaterThanOrEqualTo(900L);
            // Artefakt Spring 6.1: lastWriteTime nie jest odswiezany po wyslaniu heartbeatu, wiec kolejne ida co tick
            // (min(sx, sy)), nie co negocjowane max(cy, sx). Nie asertujemy tego odstepu (zachowanie Springa moze sie
            // zmienic w poprawce) - tylko ze kolejne heartbeaty w ogole przychodza.
            assertThat(second.text()).isEqualTo("\n");
        } finally {
            c.ws.close();
        }
    }

    @Test
    @DisplayName("(c) klient z cx>0 milczy => serwer zamyka sesje: ERROR 'Session closed.' code=WS_INTERNAL + close 1002/WS_INTERNAL")
    void silentClientIsDisconnected() throws Exception {
        double timeoutsBefore = timeouts();
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(StompErrorCodeHandler.class);
        var appender = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        RawClient c;
        try {
            c = connect("300,0");
            assertThat(c.next(10_000).text()).startsWith("CONNECTED");
            assertThat(c.closed.await(10, TimeUnit.SECONDS)).as("serwer zamknal sesje").isTrue();
            // BE-275: the timeout log carries a real sessionId (not null/unknown) and no "0 more suppressed" suffix.
            // Relies on this being the ONLY heartbeat timeout of this Spring context within 10 s: the log is rate
            // limited to 1 / 10 s per handler instance, so a second timeout would be suppressed (and a suffix could appear).
            assertThat(appender.list).anySatisfy(e -> assertThat(e.getFormattedMessage())
                    .matches("(?s).*\\[WS-Heartbeat\\] Session (?!null\\b|unknown\\b)\\S+ closed .*")
                    .doesNotContain("suppressed"));
        } finally {
            logger.detachAppender(appender);
        }
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - c.connectSentNanos);

        // 3 x max(300,300) = 900 ms + max. jeden tick (200 ms) + zapas na CI
        assertThat(elapsedMs).isBetween(800L, 3500L);
        assertThat(timeouts()).as("licznik ws.heartbeat.timeout").isEqualTo(timeoutsBefore + 1);
        assertThat(c.closeStatus.getCode()).isEqualTo(1002);
        assertThat(c.closeStatus.getReason()).isEqualTo("WS_INTERNAL");
        List<String> texts = new ArrayList<>();
        c.frames.forEach(f -> texts.add(f.text()));
        assertThat(texts).anySatisfy(t -> {
            assertThat(t).startsWith("ERROR").contains("message:Session closed.");
            assertThat(t).contains("code:WS_INTERNAL"); // brak kodu z rejestru BE-268 -> WS_INTERNAL (FE: reconnect z backoffem)
        });
    }

    @Test
    @DisplayName("negatyw: DISCONNECT z receipt i zwykle zamkniecie transportu NIE zwiekszaja ws.heartbeat.timeout")
    void regularCloseAndDisconnectWithReceiptAreNotCountedAsTimeouts() throws Exception {
        double before = timeouts();

        RawClient graceful = connect("0,0");
        assertThat(graceful.next(10_000).text()).startsWith("CONNECTED");
        graceful.ws.sendMessage(new TextMessage("DISCONNECT\nreceipt:bye-1\n\n\0"));
        RawClient.Frame receipt = graceful.next(5_000);
        assertThat(receipt).isNotNull();
        assertThat(receipt.text()).startsWith("RECEIPT").contains("receipt-id:bye-1");
        graceful.ws.close();

        RawClient abrupt = connect("0,0");
        assertThat(abrupt.next(10_000).text()).startsWith("CONNECTED");
        abrupt.ws.close(); // transport zamkniety bez ramki DISCONNECT
        assertThat(abrupt.closed.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(graceful.closed.await(5, TimeUnit.SECONDS)).isTrue();

        Thread.sleep(500); // zapas na ewentualne spoznione ramki ERROR po stronie serwera
        assertThat(timeouts()).as("ws.heartbeat.timeout bez zmian").isEqualTo(before);
    }

    @Test
    @DisplayName("klient wysylajacy heartbeaty co 150 ms utrzymuje sesje dluzej niz limit ciszy")
    void clientHeartbeatsKeepSessionAlive() throws Exception {
        RawClient c = connect("300,0");
        try {
            assertThat(c.next(10_000).text()).startsWith("CONNECTED");
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(2500); // > 2 x limit 900 ms
            while (System.nanoTime() < deadline) {
                c.ws.sendMessage(new TextMessage("\n"));
                Thread.sleep(150);
            }
            assertThat(c.ws.isOpen()).as("sesja zyje mimo uplywu limitu ciszy").isTrue();
            assertThat(c.closed.getCount()).isEqualTo(1);
        } finally {
            c.ws.close();
        }
    }

    @Test
    @DisplayName("heartbeat serwera jest zarzadzany przez dedykowany scheduler, nie przez domyslny")
    void brokerUsesDedicatedScheduler() {
        assertThat(brokerHandler.getHeartbeatValue()).containsExactly(200L, 300L);
        assertThat(brokerHandler.getTaskScheduler()).isInstanceOf(ThreadPoolTaskScheduler.class);
        assertThat(((ThreadPoolTaskScheduler) brokerHandler.getTaskScheduler()).getThreadNamePrefix())
                .isEqualTo("cc-ws-heartbeat-");
    }
}
