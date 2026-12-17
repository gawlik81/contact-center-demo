package com.contactcenter.security;

import com.contactcenter.domain.presence.AgentPresenceRegistry;
import com.contactcenter.support.StompConnectedSendTracker;
import com.contactcenter.infrastructure.config.WebSocketConfig;
import com.contactcenter.api.websocket.WebSocketController;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.messaging.converter.StringMessageConverter;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.broker.DefaultSubscriptionRegistry;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.CloseStatus;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import java.lang.reflect.Type;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;

/**
 * BE-229: end-to-end autoryzacji SUBSCRIBE/SEND na prawdziwym serwerze (Tomcat, RANDOM_PORT),
 * prawdziwym {@link WebSocketStompClient}, prawdziwej {@link WebSocketConfig} i SimpleBrokerze.
 * Podmieniony jest wylacznie {@link JwtParser} (tokeny testowe) i rejestr obecnosci.
 */
@SpringBootTest(classes = StompSubscribeAuthorizationE2ETest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DisplayName("STOMP SUBSCRIBE/SEND - autoryzacja end-to-end (BE-229)")
class StompSubscribeAuthorizationE2ETest {

    static final UUID T1 = UUID.fromString("11111111-1111-1111-1111-111111111111");
    static final UUID T2 = UUID.fromString("22222222-2222-2222-2222-222222222222");
    static final UUID AGENT1 = UUID.fromString("a1a1a1a1-a1a1-a1a1-a1a1-a1a1a1a1a1a1");
    static final UUID AGENT2 = UUID.fromString("a2a2a2a2-a2a2-a2a2-a2a2-a2a2a2a2a2a2");
    static final UUID SUPER = UUID.fromString("c1c1c1c1-c1c1-c1c1-c1c1-c1c1c1c1c1c1");
    static final UUID SUP1 = UUID.fromString("b1b1b1b1-b1b1-b1b1-b1b1-b1b1b1b1b1b1");
    static final UUID SUP2 = UUID.fromString("b2b2b2b2-b2b2-b2b2-b2b2-b2b2b2b2b2b2");

    @Configuration
    @ImportAutoConfiguration({TomcatServletWebServerAutoConfiguration.class, DispatcherServletAutoConfiguration.class, WebMvcAutoConfiguration.class,
            JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class})
    @Import({WebSocketConfig.class, WebSocketAuthInterceptor.class,
            StompDestinationAuthorizationInterceptor.class, WebSocketController.class,
            com.contactcenter.infrastructure.websocket.WebSocketSessionRegistry.class, com.contactcenter.infrastructure.websocket.WebSocketSessionProperties.class,
            com.contactcenter.infrastructure.websocket.WebSocketSessionCloser.class,
            StompConnectedSendTracker.class})
    static class TestApp {
        @Bean
        JwtParser jwtParser() {
            JwtParser parser = Mockito.mock(JwtParser.class);
            Mockito.when(parser.parse(anyString())).thenAnswer(inv -> switch ((String) inv.getArgument(0)) {
                case "agent1" -> claims(T1, AGENT1, "AGENT");
                case "agent2" -> claims(T2, AGENT2, "AGENT");
                case "sup1" -> claims(T1, SUP1, "SUPERVISOR");
                case "sup2" -> claims(T2, SUP2, "SUPERVISOR");
                case "super" -> claims(null, SUPER, "SUPER_ADMIN");
                case "expired" -> throw new JwtParser.JwtValidationException("Token JWT wygasl",
                        new io.jsonwebtoken.ExpiredJwtException(null, null, "expired"));
                case "boom" -> throw new IllegalStateException("secret-internal-detail jdbc:postgresql://db/secret");
                default -> throw new JwtParser.JwtValidationException("bad token");
            });
            return parser;
        }

        private static JwtParser.JwtClaims claims(UUID tenant, UUID user, String role) {
            return new JwtParser.JwtClaims(tenant, user, role, user.toString(), Instant.now().plusSeconds(600));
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

    /** Rejestr subskrypcji brokera, ktory zapisuje kazda destynacje, jaka NAPRAWDE do niego dotarla. */
    static final class RecordingRegistry extends DefaultSubscriptionRegistry {
        final List<String> registered = new CopyOnWriteArrayList<>();

        @Override
        protected void addSubscriptionInternal(String sessionId, String subscriptionId, String destination,
                Message<?> message) {
            registered.add(destination);
            super.addSubscriptionInternal(sessionId, subscriptionId, destination, message);
        }
    }

    private static final RecordingRegistry REGISTRY = new RecordingRegistry();

    @LocalServerPort
    int port;

    @Autowired
    SimpMessagingTemplate broker;

    @Autowired
    SimpleBrokerMessageHandler brokerHandler;

    @Autowired
    MeterRegistry meters;

    @Autowired
    StompConnectedSendTracker connectTracker;

    @Autowired
    com.contactcenter.infrastructure.websocket.WebSocketSessionCloser sessionCloser;

    private final List<StompSession> sessions = new CopyOnWriteArrayList<>();

    @BeforeEach
    void installRecordingRegistry() {
        if (brokerHandler.getSubscriptionRegistry() != REGISTRY) {
            brokerHandler.setSubscriptionRegistry(REGISTRY);
        }
        REGISTRY.registered.clear();
    }

    @AfterEach
    void closeSessions() {
        sessions.forEach(s -> {
            if (s.isConnected()) {
                s.disconnect();
            }
        });
    }

    /** Polaczona sesja plus kolejka odebranych wiadomosci. */
    private final class Client {
        final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        StompSession session;

        Client(String token) throws Exception {
            WebSocketStompClient stomp = new WebSocketStompClient(new StandardWebSocketClient());
            stomp.setMessageConverter(new StringMessageConverter());
            ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
            scheduler.initialize();
            stomp.setTaskScheduler(scheduler);
            StompHeaders connect = new StompHeaders();
            connect.add("Authorization", "Bearer " + token);
            session = stomp.connectAsync("ws://localhost:" + port + "/ws-native", new WebSocketHttpHeaders(), connect,
                    new StompSessionHandlerAdapter() { }).get(10, TimeUnit.SECONDS);
            sessions.add(session);
        }

        /** Subskrybuje bez czekania na potwierdzenie. */
        void subscribe(String destination) {
            session.subscribe(destination, new StompFrameHandler() {
                @Override
                public Type getPayloadType(StompHeaders headers) {
                    return String.class;
                }

                @Override
                public void handleFrame(StompHeaders headers, Object payload) {
                    messages.add((String) payload);
                }
            });
        }

        /**
         * Subskrybuje i czeka, az subskrypcja pojawi sie w rejestrze brokera. SimpleBroker nie wysyla RECEIPT
         * dla SUBSCRIBE (tylko dla DISCONNECT), wiec synchronizujemy sie na rzeczywistym stanie rejestru.
         */
        void subscribeAndAwaitReceipt(String destination) throws InterruptedException {
            subscribe(destination);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!REGISTRY.registered.contains(destination) && System.nanoTime() < deadline) {
                Thread.sleep(20);
            }
            assertThat(REGISTRY.registered).as("broker zarejestrowal " + destination).contains(destination);
        }
    }

    private double count(String command, String reason) {
        var c = meters.find(StompDestinationAuthorizationInterceptor.METRIC_REJECTED)
                .tags("command", command, "reason", reason).counter();
        return c == null ? 0 : c.count();
    }

    /** Odrzucenie: sesja zamknieta, licznik z oczekiwanym powodem urosl o 1, a broker nie zarejestrowal destynacji. */
    private void assertRejected(Client c, String command, String reason, double before, String destination)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (c.session.isConnected() && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(c.session.isConnected()).as("sesja zamknieta po odrzuceniu").isFalse();
        assertThat(count(command, reason)).as("licznik reason=" + reason).isEqualTo(before + 1);
        if (destination != null) {
            assertThat(REGISTRY.registered).as("broker nie zarejestrowal " + destination).doesNotContain(destination);
        }
    }

    /** Pewny koniec testu negatywnego: wlasciciel dostaje sentinel, a nic innego nie dotarlo wczesniej. */
    private void assertOnlySentinel(Client owner, String topic) throws InterruptedException {
        broker.convertAndSend(topic, "sentinel");
        assertThat(owner.messages.poll(10, TimeUnit.SECONDS)).isEqualTo("sentinel");
        assertThat(owner.messages.poll(300, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    @DisplayName("wlasne destynacje dzialaja: user dla AGENT; agents i supervisor dla SUPERVISOR; brak odrzucen")
    void ownSubscriptionsReceiveEvents() throws Exception {
        double before = totalRejected();
        Client agent = new Client("agent1");
        Client sup = new Client("sup1");
        agent.subscribeAndAwaitReceipt("/topic/user/" + AGENT1 + "/events");
        sup.subscribeAndAwaitReceipt("/topic/tenant/" + T1 + "/agents");
        sup.subscribeAndAwaitReceipt("/topic/tenant/" + T1 + "/supervisor");

        broker.convertAndSend("/topic/user/" + AGENT1 + "/events", "u1");
        broker.convertAndSend("/topic/tenant/" + T1 + "/agents", "a1");
        broker.convertAndSend("/topic/tenant/" + T1 + "/supervisor", "s1");

        assertThat(agent.messages.poll(10, TimeUnit.SECONDS)).isEqualTo("u1");
        assertThat(agent.messages.poll(300, TimeUnit.MILLISECONDS)).isNull();
        List<String> got = List.of(sup.messages.poll(10, TimeUnit.SECONDS), sup.messages.poll(10, TimeUnit.SECONDS));
        assertThat(got).containsExactlyInAnyOrder("a1", "s1");
        assertThat(agent.session.isConnected()).isTrue();
        assertThat(totalRejected()).isEqualTo(before);
        assertThat(REGISTRY.registered).contains("/topic/user/" + AGENT1 + "/events", "/topic/tenant/" + T1 + "/agents");
    }

    @Test
    @DisplayName("agent tenanta 1 subskrybuje agents tenanta 2 -> odrzucone (foreign_tenant), brak rejestracji w brokerze")
    void foreignTenantSubscriptionRejected() throws Exception {
        String foreign = "/topic/tenant/" + T2 + "/agents";
        Client owner = new Client("sup2");
        owner.subscribeAndAwaitReceipt(foreign);
        REGISTRY.registered.clear();

        double before = count("SUBSCRIBE", "foreign_tenant");
        Client intruder = new Client("agent1");
        intruder.subscribe(foreign);

        assertRejected(intruder, "SUBSCRIBE", "foreign_tenant", before, foreign);
        assertOnlySentinel(owner, foreign);
        assertThat(intruder.messages).isEmpty();
    }

    @Test
    @DisplayName("wildcardy -> destination_not_allowed, cudzy user -> foreign_user, /user/** -> destination_not_allowed")
    void wildcardsAndForeignUserRejected() throws Exception {
        Client owner = new Client("agent2");
        new Client("sup2").subscribeAndAwaitReceipt("/topic/tenant/" + T2 + "/agents");
        owner.subscribeAndAwaitReceipt("/topic/user/" + AGENT2 + "/events");

        String[][] cases = {
                {"/topic/**", "destination_not_allowed"}, {"/topic/tenant/*/agents", "destination_not_allowed"},
                {"/topic/#", "destination_not_allowed"}, {"/user/events", "destination_not_allowed"},
                {"/topic/user/" + AGENT2 + "/events", "foreign_user"}};
        for (String[] c : cases) {
            REGISTRY.registered.clear();
            double before = count("SUBSCRIBE", c[1]);
            Client intruder = new Client("agent1");
            intruder.subscribe(c[0]);
            assertRejected(intruder, "SUBSCRIBE", c[1], before, c[0]);
            assertThat(intruder.messages).as(c[0]).isEmpty();
        }
        broker.convertAndSend("/topic/user/" + AGENT2 + "/events", "own");
        assertThat(owner.messages.poll(10, TimeUnit.SECONDS)).isEqualTo("own");
    }

    @Test
    @DisplayName("AGENT nie moze subskrybowac supervisor wlasnego tenanta (insufficient_role)")
    void agentCannotSubscribeSupervisorTopic() throws Exception {
        String topic = "/topic/tenant/" + T1 + "/supervisor";
        Client sup = new Client("sup1");
        sup.subscribeAndAwaitReceipt(topic);
        REGISTRY.registered.clear();
        double before = count("SUBSCRIBE", "insufficient_role");

        Client agent = new Client("agent1");
        agent.subscribe(topic);

        assertRejected(agent, "SUBSCRIBE", "insufficient_role", before, topic);
        assertOnlySentinel(sup, topic);
        assertThat(agent.messages).isEmpty();
    }

    @Test
    @DisplayName("BE-235: AGENT nie moze subskrybowac agents wlasnego tenanta (insufficient_role), broker nie rejestruje")
    void agentCannotSubscribeAgentsTopic() throws Exception {
        String topic = "/topic/tenant/" + T1 + "/agents";
        Client sup = new Client("sup1");
        sup.subscribeAndAwaitReceipt(topic);
        REGISTRY.registered.clear();
        double before = count("SUBSCRIBE", "insufficient_role");

        Client agent = new Client("agent1");
        agent.subscribe(topic);

        assertRejected(agent, "SUBSCRIBE", "insufficient_role", before, topic);
        assertOnlySentinel(sup, topic);
        assertThat(agent.messages).isEmpty();
    }

    @Test
    @DisplayName("BE-235: AGENT subskrybuje queue wlasnego tenanta, cudzego - odrzucone (foreign_tenant)")
    void agentSubscribesOwnQueueTopicOnly() throws Exception {
        String own = "/topic/tenant/" + T1 + "/queue";
        Client agent = new Client("agent1");
        agent.subscribeAndAwaitReceipt(own);
        broker.convertAndSend(own, "q1");
        assertThat(agent.messages.poll(10, TimeUnit.SECONDS)).isEqualTo("q1");

        String foreign = "/topic/tenant/" + T2 + "/queue";
        double before = count("SUBSCRIBE", "foreign_tenant");
        Client intruder = new Client("agent1");
        intruder.subscribe(foreign);
        assertRejected(intruder, "SUBSCRIBE", "foreign_tenant", before, foreign);
    }

    @Test
    @DisplayName("SEND wprost na /topic jest odrzucony (destination_not_allowed) i nie dociera do subskrybentow")
    void sendToTopicRejected() throws Exception {
        String topic = "/topic/tenant/" + T2 + "/agents";
        Client victim = new Client("sup2");
        victim.subscribeAndAwaitReceipt(topic);
        Client attacker = new Client("agent1");
        double before = count("SEND", "destination_not_allowed");

        attacker.session.send(topic, "spoofed");

        assertRejected(attacker, "SEND", "destination_not_allowed", before, null);
        assertOnlySentinel(victim, topic); // jedyna wiadomosc to sentinel, spoof nie dotarl
    }

    @Test
    @DisplayName("SUPER_ADMIN bez tenanta laczy sie (brak NPE), ma wlasny user topic, ale nie topiki tenanta")
    void superAdminWithoutTenant() throws Exception {
        Client superAdmin = new Client("super");
        superAdmin.subscribeAndAwaitReceipt("/topic/user/" + SUPER + "/events");
        broker.convertAndSend("/topic/user/" + SUPER + "/events", "hi");
        assertThat(superAdmin.messages.poll(10, TimeUnit.SECONDS)).isEqualTo("hi");

        double before = count("SUBSCRIBE", "foreign_tenant");
        superAdmin.subscribe("/topic/tenant/" + T1 + "/agents");
        assertRejected(superAdmin, "SUBSCRIBE", "foreign_tenant", before, "/topic/tenant/" + T1 + "/agents");
    }

    @Test
    @DisplayName("SEND /app/ping oraz legacy /app/agent/status nie zrywaja sesji; legacy liczone w ws.stomp.dropped")
    void pingAndLegacyStatusKeepSessionOpen() throws Exception {
        double dropped = droppedCount();
        Client agent = new Client("agent1");
        agent.session.send("/app/ping", "{}");
        agent.session.send("/app/agent/status", "{\"status\":\"AVAILABLE\"}");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (droppedCount() == dropped && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(droppedCount()).isEqualTo(dropped + 1);
        agent.subscribeAndAwaitReceipt("/topic/user/" + AGENT1 + "/events"); // sesja nadal zyje i dziala
        assertThat(agent.session.isConnected()).isTrue();
    }

    @Test
    @DisplayName("surowa ramka STOMP (alias CONNECT) bez tokenu -> brak CONNECTED, polaczenie zamkniete")
    void rawStompFrameWithoutTokenIsRejected() throws Exception {
        BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        CountDownLatch closed = new CountDownLatch(1);
        WebSocketSession ws = new StandardWebSocketClient().execute(new TextWebSocketHandler() {
            @Override
            protected void handleTextMessage(WebSocketSession session, TextMessage message) {
                frames.add(message.getPayload());
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
                closed.countDown();
            }
        }, "ws://localhost:" + port + "/ws-native").get(10, TimeUnit.SECONDS);

        ws.sendMessage(new TextMessage("STOMP\naccept-version:1.2\nhost:localhost\n\n\u0000"));

        assertThat(closed.await(15, TimeUnit.SECONDS)).as("polaczenie zamkniete").isTrue();
        assertThat(frames).noneMatch(f -> f.startsWith("CONNECTED"));
    }

    // ---- BE-236: kontrakt naglowka `code` w ramce ERROR (surowe ramki STOMP, niezalezne od klienta) ----

    /** Surowe polaczenie WebSocket: wysyla ramki tekstem i zbiera odebrane ramki STOMP. */
    private final class RawStomp implements AutoCloseable {
        final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        final CountDownLatch closed = new CountDownLatch(1);
        volatile CloseStatus closeStatus;
        final WebSocketSession ws;

        RawStomp() throws Exception {
            ws = new StandardWebSocketClient().execute(new TextWebSocketHandler() {
                @Override
                protected void handleTextMessage(WebSocketSession session, TextMessage message) {
                    frames.add(message.getPayload());
                }

                @Override
                public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
                    closeStatus = status;
                    closed.countDown();
                }
            }, "ws://localhost:" + port + "/ws-native").get(10, TimeUnit.SECONDS);
        }

        /** BE-268: the close status the CLIENT saw (waits for the close). */
        CloseStatus awaitClose() throws InterruptedException {
            assertThat(closed.await(15, TimeUnit.SECONDS)).as("polaczenie zamkniete").isTrue();
            return closeStatus;
        }

        void send(String frame) throws Exception {
            ws.sendMessage(new TextMessage(frame + "\u0000"));
        }

        void connect(String authorizationHeader) throws Exception {
            send("CONNECT\naccept-version:1.2\nhost:localhost\n"
                    + (authorizationHeader == null ? "" : "Authorization:" + authorizationHeader + "\n") + "\n");
        }

        /**
         * CONNECT + oczekiwanie na CONNECTED i na to, az SERWER skonczy go wysylac (BE-254). Klient dostaje CONNECTED, gdy
         * watek serwera jeszcze trzyma blokade wysylki sesji; ERROR wyslany w tym oknie (odrzucony SUBSCRIBE wyslany
         * natychmiast po CONNECTED) trafia tylko do bufora, a zamkniecie sesji zaraz po ERROR wyrzuca bufor - klient widzi
         * zamkniete polaczenie bez ramki ERROR (patrz StompConnectedSendTracker). Test kontraktu `code` nie moze
         * prowokowac tego wyscigu.
         */
        void connectAndAwaitReady(String authorizationHeader) throws Exception {
            int before = connectTracker.connectedSent();
            connect(authorizationHeader);
            awaitFrame("CONNECTED");
            connectTracker.awaitConnectedSentAfter(before);
        }

        /** Czeka na ramke o podanej komendzie i zwraca jej naglowki (message z odescapowanym `\c`). */
        java.util.Map<String, String> awaitFrame(String command) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (System.nanoTime() < deadline) {
                String frame = frames.poll(200, TimeUnit.MILLISECONDS);
                if (frame != null && frame.startsWith(command + "\n")) {
                    java.util.Map<String, String> headers = new java.util.HashMap<>();
                    String head = frame.substring(command.length() + 1);
                    head = head.substring(0, head.indexOf("\n\n") >= 0 ? head.indexOf("\n\n") : head.length());
                    for (String line : head.split("\n")) {
                        int idx = line.indexOf(':');
                        if (idx > 0) {
                            headers.putIfAbsent(line.substring(0, idx), line.substring(idx + 1).replace("\\c", ":"));
                        }
                    }
                    return headers;
                }
            }
            throw new AssertionError("brak ramki " + command + "; odebrane: " + frames);
        }

        @Override
        public void close() throws Exception {
            if (ws.isOpen()) {
                ws.close();
            }
        }
    }

    @Test
    @DisplayName("WS_TOKEN_MISSING: CONNECT bez tokenu; message bez zmian")
    void errorCode_tokenMissing() throws Exception {
        try (RawStomp raw = new RawStomp()) {
            raw.connect(null);
            var error = raw.awaitFrame("ERROR");
            assertThat(error).containsEntry("code", "WS_TOKEN_MISSING");
            assertThat(error.get("message")).startsWith("Brak tokenu uwierzytelniaj\u0105cego.");
            assertThat(raw.closed.await(15, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    @DisplayName("WS_TOKEN_EXPIRED: CONNECT z wygaslym tokenem; message bez zmian")
    void errorCode_tokenExpired() throws Exception {
        try (RawStomp raw = new RawStomp()) {
            raw.connect("Bearer expired");
            var error = raw.awaitFrame("ERROR");
            assertThat(error).containsEntry("code", "WS_TOKEN_EXPIRED");
            assertThat(error.get("message")).isEqualTo("Nieprawid\u0142owy token JWT"); // BE-236 N1: constant, no parser text
        }
    }

    @Test
    @DisplayName("WS_TOKEN_INVALID: CONNECT z nieprawidlowym tokenem; message bez zmian")
    void errorCode_tokenInvalid() throws Exception {
        try (RawStomp raw = new RawStomp()) {
            raw.connect("Bearer garbage");
            var error = raw.awaitFrame("ERROR");
            assertThat(error).containsEntry("code", "WS_TOKEN_INVALID");
            assertThat(error.get("message")).isEqualTo("Nieprawid\u0142owy token JWT"); // BE-236 N1
        }
    }

    @Test
    @DisplayName("WS_NO_SESSION: SUBSCRIBE bez wczesniejszego CONNECT (brak uwierzytelnionej sesji)")
    void errorCode_noSession() throws Exception {
        try (RawStomp raw = new RawStomp()) {
            raw.send("SUBSCRIBE\nid:sub-0\ndestination:/topic/user/" + AGENT1 + "/events\n\n");
            var error = raw.awaitFrame("ERROR");
            assertThat(error).containsEntry("code", "WS_NO_SESSION");
            assertThat(error).containsEntry("message", "Brak uprawnie\u0144 do wskazanej destynacji STOMP");
            assertThat(raw.closed.await(15, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    @DisplayName("WS_FORBIDDEN: SUBSCRIBE cudzego tenanta po poprawnym CONNECT; message bez zmian")
    void errorCode_forbidden() throws Exception {
        try (RawStomp raw = new RawStomp()) {
            raw.connectAndAwaitReady("Bearer agent1");
            raw.send("SUBSCRIBE\nid:sub-0\ndestination:/topic/tenant/" + T2 + "/agents\n\n");
            var error = raw.awaitFrame("ERROR");
            assertThat(error).containsEntry("code", "WS_FORBIDDEN");
            assertThat(error).containsEntry("message", "Brak uprawnie\u0144 do wskazanej destynacji STOMP");
            assertThat(raw.closed.await(15, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    @DisplayName("WS_INTERNAL: nieoczekiwany wyjatek w interceptorze -> ogolny message, bez szczegolow")
    void errorCode_internal() throws Exception {
        try (RawStomp raw = new RawStomp()) {
            raw.connect("Bearer boom");
            var error = raw.awaitFrame("ERROR");
            assertThat(error).containsEntry("code", "WS_INTERNAL");
            assertThat(error.get("message")).doesNotContain("secret").doesNotContain("jdbc");
        }
    }

    // ---- BE-268: kod bledu rowniez w CloseStatus.reason (fallback dla zgubionej ramki ERROR) ----

    private static void assertCloseReason(CloseStatus status, String expectedCode) {
        assertThat(status.getCode()).as("close status code").isEqualTo(1002);
        assertThat(status.getReason()).as("close reason = bare BE-236 code").isEqualTo(expectedCode);
    }

    @Test
    @DisplayName("BE-268: close po odrzuceniu niesie w reason dokladnie ten sam kod co ramka ERROR (kazdy z kodow z CONNECT/SUBSCRIBE)")
    void closeReasonEqualsErrorFrameCode() throws Exception {
        try (RawStomp raw = new RawStomp()) {
            raw.connect(null);
            assertThat(raw.awaitFrame("ERROR")).containsEntry("code", "WS_TOKEN_MISSING");
            assertCloseReason(raw.awaitClose(), "WS_TOKEN_MISSING");
        }
        try (RawStomp raw = new RawStomp()) {
            raw.connect("Bearer expired");
            assertThat(raw.awaitFrame("ERROR")).containsEntry("code", "WS_TOKEN_EXPIRED");
            assertCloseReason(raw.awaitClose(), "WS_TOKEN_EXPIRED");
        }
        try (RawStomp raw = new RawStomp()) {
            raw.connect("Bearer garbage");
            assertThat(raw.awaitFrame("ERROR")).containsEntry("code", "WS_TOKEN_INVALID");
            assertCloseReason(raw.awaitClose(), "WS_TOKEN_INVALID");
        }
        try (RawStomp raw = new RawStomp()) {
            raw.send("SUBSCRIBE\nid:sub-0\ndestination:/topic/user/" + AGENT1 + "/events\n\n");
            assertThat(raw.awaitFrame("ERROR")).containsEntry("code", "WS_NO_SESSION");
            assertCloseReason(raw.awaitClose(), "WS_NO_SESSION");
        }
        try (RawStomp raw = new RawStomp()) {
            raw.connectAndAwaitReady("Bearer agent1");
            raw.send("SUBSCRIBE\nid:sub-0\ndestination:/topic/tenant/" + T2 + "/agents\n\n");
            assertThat(raw.awaitFrame("ERROR")).containsEntry("code", "WS_FORBIDDEN");
            assertCloseReason(raw.awaitClose(), "WS_FORBIDDEN");
        }
        try (RawStomp raw = new RawStomp()) {
            raw.connect("Bearer boom");
            assertThat(raw.awaitFrame("ERROR")).containsEntry("code", "WS_INTERNAL");
            assertCloseReason(raw.awaitClose(), "WS_INTERNAL");
        }
    }

    @Test
    @DisplayName("BE-268: reason jest poprawny rowniez przy wyscigowym czasie (SUBSCRIBE zaraz po CONNECTED, bez czekania "
            + "na tracker); czy ramka ERROR zginela zalezy od wyscigu BE-254 - prawdziwy przypadek bez ramki pokrywa "
            + "WsCloseReasonDecoratorFactoryTest")
    void closeReasonIsCorrectUnderRacyTiming() throws Exception {
        for (int i = 0; i < 10; i++) {
            try (RawStomp raw = new RawStomp()) {
                raw.connect("Bearer agent1");
                // NO awaiting of the send tracker: the rejected SUBSCRIBE races with the CONNECTED send (BE-254 window)
                raw.send("SUBSCRIBE\nid:sub-0\ndestination:/topic/tenant/" + T2 + "/agents\n\n");
                assertCloseReason(raw.awaitClose(), "WS_FORBIDDEN");
            }
        }
    }

    @Test
    @DisplayName("BE-268: zamkniecie sesji po uniewaznieniu/terminie (WebSocketSessionCloser) -> reason WS_TOKEN_INVALID / WS_TOKEN_EXPIRED")
    void sessionCloserCloseCarriesReason() throws Exception {
        try (RawStomp raw = new RawStomp()) {
            raw.connectAndAwaitReady("Bearer agent1");
            assertThat(sessionCloser.closeUser(T1, AGENT1, com.contactcenter.domain.websocket.SessionCloseReason.LOGOUT))
                    .isEqualTo(1);
            assertThat(raw.awaitFrame("ERROR")).containsEntry("code", "WS_TOKEN_INVALID");
            assertCloseReason(raw.awaitClose(), "WS_TOKEN_INVALID");
        }
        try (RawStomp raw = new RawStomp()) {
            raw.connectAndAwaitReady("Bearer agent1");
            assertThat(sessionCloser.closeUser(T1, AGENT1,
                    com.contactcenter.domain.websocket.SessionCloseReason.TOKEN_EXPIRED)).isEqualTo(1);
            assertThat(raw.awaitFrame("ERROR")).containsEntry("code", "WS_TOKEN_EXPIRED");
            assertCloseReason(raw.awaitClose(), "WS_TOKEN_EXPIRED");
        }
    }

    /** Zbiera zdarzenia z loggera na czas testu. */
    private static final class LogCapture implements AutoCloseable {
        final ch.qos.logback.classic.Logger logger;
        final ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();

        LogCapture(String loggerName) {
            logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(loggerName);
            appender.start();
            logger.addAppender(appender);
        }

        long errors() {
            return appender.list.stream()
                    .filter(e -> e.getLevel() == ch.qos.logback.classic.Level.ERROR).count();
        }

        @Override
        public void close() {
            logger.detachAppender(appender);
        }
    }

    @Test
    @DisplayName("log: po WS_FORBIDDEN brak duplikatu ERROR Springa (filtr); kontrola pozytywna: bez filtra ERROR jest"
            + " (SEND; Spring 6.2 sam pomija ERROR dla odrzuconych CONNECT/SUBSCRIBE)")
    void springDuplicateErrorSuppressedAfterForbidden() throws Exception {
        ch.qos.logback.classic.LoggerContext ctx =
                (ch.qos.logback.classic.LoggerContext) org.slf4j.LoggerFactory.getILoggerFactory();
        java.util.List<ch.qos.logback.classic.turbo.TurboFilter> ours = ctx.getTurboFilterList().stream()
                .filter(f -> f instanceof com.contactcenter.infrastructure.logging.ExpectedStompRejectionLogFilter)
                .toList();
        assertThat(ours).as("filtr zarejestrowany z logback-spring.xml").hasSize(1);

        try (LogCapture spring = new LogCapture("org.springframework.web.socket.messaging.StompSubProtocolHandler")) {
            forbiddenSend();
            // log Springa powstaje PRZED wyslaniem ramki ERROR, wiec po jej odebraniu jest juz zapisany
            assertThat(spring.errors()).as("duplikat ERROR Springa wyciszony").isZero();

            // kontrola pozytywna: zdjety filtr -> ten sam scenariusz loguje ERROR Springa
            ctx.getTurboFilterList().remove(ours.get(0));
            try {
                forbiddenSend();
                assertThat(spring.errors()).as("bez filtra Spring loguje ERROR").isEqualTo(1);
            } finally {
                ctx.addTurboFilter(ours.get(0));
            }
        }
    }

    @Test
    @DisplayName("log: odrzucony SUBSCRIBE (WS_FORBIDDEN) nie generuje duplikatu ERROR Springa (regresja filtra)")
    void rejectedSubscribeProducesNoSpringDuplicateError() throws Exception {
        try (LogCapture spring = new LogCapture("org.springframework.web.socket.messaging.StompSubProtocolHandler")) {
            try (RawStomp raw = new RawStomp()) {
                raw.connectAndAwaitReady("Bearer agent1");
                raw.send("SUBSCRIBE\nid:sub-0\ndestination:/topic/tenant/" + T2 + "/agents\n\n");
                assertThat(raw.awaitFrame("ERROR")).containsEntry("code", "WS_FORBIDDEN");
                assertThat(raw.closed.await(15, TimeUnit.SECONDS)).isTrue();
            }
            // Spring logs before sending the ERROR frame, so it is already written once the frame is received
            assertThat(spring.errors()).as("no duplicate Spring ERROR for a rejected SUBSCRIBE").isZero();
        }
    }

    /**
     * Odrzucony SEND wprost na /topic (destination_not_allowed -> WS_FORBIDDEN). Spring 6.2 loguje ERROR
     * "Failed to send message to MessageChannel" tylko dla odrzuconych ramek innych niz CONNECT/SUBSCRIBE,
     * wiec to SEND sluzy za kontrole pozytywna filtra ExpectedStompRejectionLogFilter.
     */
    private void forbiddenSend() throws Exception {
        try (RawStomp raw = new RawStomp()) {
            raw.connectAndAwaitReady("Bearer agent1");
            raw.send("SEND\ndestination:/topic/tenant/" + T2 + "/agents\n\nspoofed");
            assertThat(raw.awaitFrame("ERROR")).containsEntry("code", "WS_FORBIDDEN");
            assertThat(raw.closed.await(15, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    @DisplayName("log: po WS_INTERNAL jest ERROR (ze stack trace) z StompErrorCodeHandler - prawdziwe błędy nie giną")
    void internalErrorIsLoggedAsError() throws Exception {
        try (LogCapture handler = new LogCapture(StompErrorCodeHandler.class.getName());
             RawStomp raw = new RawStomp()) {
            raw.connect("Bearer boom");
            assertThat(raw.awaitFrame("ERROR")).containsEntry("code", "WS_INTERNAL");
            assertThat(handler.errors()).isEqualTo(1);
            assertThat(handler.appender.list.get(0).getThrowableProxy()).isNotNull();
        }
    }

    private double totalRejected() {
        return meters.find(StompDestinationAuthorizationInterceptor.METRIC_REJECTED).counters().stream()
                .mapToDouble(io.micrometer.core.instrument.Counter::count).sum();
    }

    private double droppedCount() {
        var c = meters.find(StompDestinationAuthorizationInterceptor.METRIC_DROPPED).counter();
        return c == null ? 0 : c.count();
    }
}
