package com.contactcenter.infrastructure.config;

import com.contactcenter.infrastructure.websocket.WsCloseReasonDecoratorFactory;
import com.contactcenter.infrastructure.websocket.WsCloseReasonRegistry;
import com.contactcenter.security.StompDestinationAuthorizationInterceptor;
import com.contactcenter.security.StompErrorCodeHandler;
import com.contactcenter.security.WebSocketAuthInterceptor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import java.util.List;

/**
 * Konfiguracja WebSocket + STOMP dla real-time eventów Agent Desktop.
 *
 * <p>Architektura messagingu WebSocket (BE-012):
 * <pre>
 * Destinations (SUBSCRIBE dozwolone wyłącznie wg allow-listy BE-229):
 *   /topic/tenant/{tenantId}/supervisor  – broadcast do supervisorów tenanta (SUPERVISOR/ADMIN; niesie też SUPERVISOR_METRICS)
 *   /topic/tenant/{tenantId}/agents      – tylko SUPERVISOR/ADMIN (BE-235), bez producentów
 *   /topic/tenant/{tenantId}/queue       – snapshot kolejki (QUEUE_UPDATE) dla każdej roli tenanta
 *   /topic/user/{userId}/events          – unicast do konkretnego użytkownika (tylko on sam)
 *
 * App destinations (klient → serwer):
 *   /app/ping                            – heartbeat/obecność (odpowiedź PONG @SendToUser trafia pod /user/..., której
 * FE nie subskrybuje – martwy kod, dług)
 * </pre>
 *
 * <p>Autentykacja: JWT weryfikowany przy frame CONNECT przez {@link WebSocketAuthInterceptor}.
 * Endpoint {@code /ws} jest publiczny w SecurityConfig – auth dzieje się w warstwie STOMP.
 *
 * <p>Fallback: SockJS obsługuje starsze przeglądarki i środowiska bez natywnych WebSocket.
 */
@Slf4j
@Configuration
@EnableWebSocketMessageBroker
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final WebSocketAuthInterceptor webSocketAuthInterceptor;
    private final StompDestinationAuthorizationInterceptor destinationAuthorizationInterceptor;
    private final io.micrometer.core.instrument.MeterRegistry meters;

    /** BE-268: error code of the last ERROR frame per session -> reason of the following close (not a bean on purpose). */
    private WsCloseReasonRegistry closeReasons;

    /** BE-236/BE-275: one instance shared by the endpoint registry (error handler) and the outbound channel interceptor. */
    private StompErrorCodeHandler errorHandler;

    /** Created on first use (startup, single-threaded) so it can export its metrics. */
    private WsCloseReasonRegistry closeReasons() {
        if (closeReasons == null) {
            closeReasons = new WsCloseReasonRegistry(meters);
        }
        return closeReasons;
    }

    private StompErrorCodeHandler errorHandler() {
        if (errorHandler == null) {
            errorHandler = new StompErrorCodeHandler(closeReasons(), meters);
        }
        return errorHandler;
    }

    /** Dozwolone origins WebSocket – analogicznie do CORS w SecurityConfig. */
    @Value("${websocket.allowed-origins:http://localhost:4200,http://localhost:3000}")
    private List<String> allowedOrigins;

    /**
     * Write timeout (ms) of the close frame that follows a STOMP ERROR frame (Tomcat only, see
     * {@link WsCloseReasonDecoratorFactory}). Kept small because closes run on the shared clientOutboundChannel pool.
     */
    @Value("${websocket.close-send-timeout-ms:1000}")
    private long closeSendTimeoutMs;

    /** BE-274: below this {@code sy} (ms) the startup WARN about throttled background tabs is logged. */
    static final long MIN_SAFE_SERVER_INCOMING_MS = 15_000;

    /**
     * BE-274: {@code sx} of the STOMP {@code heart-beat:sx,sy} of the server = how often the server sends a heartbeat
     * (the client may ask for a slower one, the effective interval is max(cy, sx)). 0 disables that direction; both
     * {@code sx} and {@code sy} 0 = no heartbeat.
     */
    @Value("${websocket.heartbeat.server-outgoing-ms:10000}")
    private long heartbeatServerOutgoingMs;

    /**
     * BE-274: {@code sy} = how often the server wants a heartbeat from the client (effective max(cx, sy)); the server
     * drops a session silent for 3x that (see Javadoc of {@link #configureMessageBroker}). 0 disables the check.
     */
    @Value("${websocket.heartbeat.server-incoming-ms:30000}")
    private long heartbeatServerIncomingMs;

    /**
     * BE-274: dedicated scheduler of the broker heartbeat (one cheap task per tick that walks the sessions of this
     * instance). Spring already provides {@code messageBrokerTaskScheduler} (used by the SockJS/broker infrastructure)
     * next to the application's {@code taskScheduler}; a separate one isolates the heartbeat from SockJS timers and
     * from the application tasks (IVR timeouts, presence sweeper), so a slow task there cannot delay heartbeats
     * and trigger false timeouts. Cost: one extra thread. It is deliberately NOT an {@code autowireCandidate}, so
     * the injection of {@code TaskScheduler} elsewhere is unchanged; it is still a managed bean (shut down with the
     * context) and is handed to the broker explicitly in {@link #configureMessageBroker}.
     */
    @Bean(name = "wsHeartbeatTaskScheduler", autowireCandidate = false)
    public ThreadPoolTaskScheduler wsHeartbeatTaskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("cc-ws-heartbeat-");
        scheduler.setRemoveOnCancelPolicy(true);
        // waitForTasksToComplete=false means shutdownNow() (interrupts the running tick): the task is periodic and
        // stateless, so nothing is lost and shutdown is not delayed.
        scheduler.setWaitForTasksToCompleteOnShutdown(false);
        return scheduler;
    }

    // =========================================================================
    // Broker configuration
    // =========================================================================

    /**
     * Konfiguracja in-memory message brokera.
     *
     * <p>Destinations:
     * <ul>
     *   <li>{@code /topic} – publish-subscribe (broadcast do grup użytkowników)</li>
     *   <li>{@code /user} – prefiks brokera wymagany przez {@code @SendToUser} (PONG); klient nie może go subskrybować (allow-lista BE-229)</li>
     * </ul>
     *
     * <p>Heartbeat (BE-274): the broker sends {@code \n} frames and, when the client announced {@code cx>0}, closes a
     * session that has been silent for 3 x max(cx, sy) (Spring's {@code HEARTBEAT_MULTIPLIER}); the check runs every
     * min(sx, sy) ms, so the real detection time is up to that much longer. The close is: STOMP ERROR "Session
     * closed." with {@code code:WS_INTERNAL} followed by close 1002 with reason {@code WS_INTERNAL} (no registry code
     * is recorded; the frontend reconnects with backoff). Spring does not refresh the write time after a heartbeat, so
     * once idle the server heartbeat goes out every tick (min(sx, sy)), not every max(cy, sx).
     *
     * <p>Application destination prefix {@code /app} – wiadomości z tym prefixem
     * trafiają do {@code @MessageMapping} metod w kontrolerach.
     *
     * <p>User destination prefix {@code /user} – używany tylko przez {@code @SendToUser} (PONG);
     * unicast domenowy idzie przez {@code /topic/user/{userId}/events} (broadcaster).
     */
    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        // In-memory broker dla /topic (broadcast) i /user (unicast)
        var simpleBroker = registry.enableSimpleBroker("/topic", "/user");

        // BE-274: server heartbeat (without it a client with heartbeatIncoming > 0 would drop every connection, FE-155).
        // Both 0 = heartbeat off (the broker refuses heartbeat values without a scheduler, so none is given then).
        warnIfIncomingTooLow();
        if (heartbeatServerOutgoingMs > 0 || heartbeatServerIncomingMs > 0) {
            simpleBroker.setHeartbeatValue(new long[] {heartbeatServerOutgoingMs, heartbeatServerIncomingMs})
                    .setTaskScheduler(wsHeartbeatTaskScheduler());
        }

        // BE-175 (review S7): brokerChannel is synchronous (SimpleBroker runs on the publishing thread); messages can
        // only be reordered on the multi-threaded clientOutboundChannel. Preserve the publish order up to the client
        // (per session) - with the single publisher/dispatch threads of the fan-out this gives end-to-end order
        // for one sender. Cost: Spring's OrderedMessageChannelDecorator (per-session queueing), to be measured in BE-184.
        registry.setPreservePublishOrder(true);

        // Prefix dla wiadomości kierowanych do @MessageMapping
        registry.setApplicationDestinationPrefixes("/app");

        // Prefix dla wiadomości unicast do konkretnego użytkownika
        // używane wyłącznie przez @SendToUser (PONG), którego FE nie odbiera
        registry.setUserDestinationPrefix("/user");

        log.info("[WebSocket] Message broker skonfigurowany: /topic, /user | app prefix: /app");
    }

    /**
     * BE-274: sy below 15 s makes the client heartbeat (every max(cx, sy)) so frequent that the 3x limit falls below
     * what a throttled background tab (Chrome intensive throttling, ~1 timer/min) can deliver - agents with the app in
     * the background would be disconnected. 0 (off) is not a risk of this kind.
     */
    public static boolean isIncomingHeartbeatRisky(long serverIncomingMs) {
        return serverIncomingMs > 0 && serverIncomingMs < MIN_SAFE_SERVER_INCOMING_MS;
    }

    private void warnIfIncomingTooLow() {
        if (isIncomingHeartbeatRisky(heartbeatServerIncomingMs)) {
            log.warn("[WebSocket] websocket.heartbeat.server-incoming-ms={} < {}: risk of closing sessions of throttled "
                    + "background browser tabs (limit = 3 x max(cx, sy)). Recommended: 30000.",
                    heartbeatServerIncomingMs, MIN_SAFE_SERVER_INCOMING_MS);
        }
    }

    // =========================================================================
    // STOMP endpoint
    // =========================================================================

    /**
     * Rejestruje endpointy WebSocket/STOMP.
     *
     * <p>Endpoint {@code /ws} – z SockJS fallback (dla przyszłych klientów/starszych przeglądarek):
     * <ul>
     *   <li>SockJS: {@code http://localhost:8080/ws}</li>
     * </ul>
     *
     * <p>Endpoint {@code /ws-native} – plain WebSocket + STOMP (bez SockJS):
     * <ul>
     *   <li>Native WebSocket: {@code ws://localhost:8080/ws-native}</li>
     * </ul>
     * Angular Agent Desktop łączy się przez {@code /ws-native} natywnym {@code WebSocket} API,
     * ponieważ {@code sockjs-client} nie jest zależnością projektu frontend.
     *
     * <p>Oba endpointy używają tych samych interceptorów (WebSocketAuthInterceptor), brokera STOMP
     * i destinations ({@code /topic/user/{id}/events}, {@code /topic/tenant/{id}/supervisor}).
     * Oba są publiczne w SecurityConfig (autentykacja na poziomie STOMP CONNECT frame + JWT).
     */
    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // BE-236: stabilny nagłówek `code` w ramce STOMP ERROR (kontrakt z FE); dotyczy obu endpointów
        registry.setErrorHandler(errorHandler());

        // Endpoint z SockJS – zachowany dla kompatybilności
        registry.addEndpoint("/ws")
                .setAllowedOrigins(allowedOrigins.toArray(String[]::new))
                .withSockJS();

        // Endpoint plain WebSocket + STOMP – używany przez Angular Agent Desktop
        registry.addEndpoint("/ws-native")
                .setAllowedOrigins(allowedOrigins.toArray(String[]::new));
        // Brak .withSockJS() – natywny protokół WebSocket (RFC 6455)

        log.info("[WebSocket] STOMP endpointy zarejestrowane: /ws (SockJS), /ws-native (plain WS). Allowed origins: {}",
                allowedOrigins);
    }

    /**
     * BE-268: the close that follows an ERROR frame carries the BE-236 code in {@code CloseStatus.reason}
     * (fallback for a lost ERROR frame; close status stays 1002). Does not change the order of ERROR and close.
     */
    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
        registration.addDecoratorFactory(new WsCloseReasonDecoratorFactory(closeReasons(), closeSendTimeoutMs));
    }

    // =========================================================================
    // Channel interceptors
    // =========================================================================

    /**
     * Rejestruje interceptory uwierzytelnienia i autoryzacji destynacji na kanale wejściowym.
     *
     * <p>{@link WebSocketAuthInterceptor} weryfikuje JWT przy CONNECT/STOMP i ustawia
     * {@link com.contactcenter.security.StompPrincipal}; {@link StompDestinationAuthorizationInterceptor}
     * (BE-229) autoryzuje SUBSCRIBE i SEND (allow-list) oraz stosuje default-deny komend. Obie reakcje działają
     * na różnych ramkach, więc kolejność nie jest warunkiem poprawności (auth jest pierwszy dla czytelności).
     */
    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        // Auth (CONNECT/STOMP) przed autoryzacją SUBSCRIBE/SEND (BE-229) – dla czytelności, nie z konieczności.
        registration.interceptors(webSocketAuthInterceptor, destinationAuthorizationInterceptor);
    }

    /** BE-275: lets the error handler know the session of an outbound ERROR (heartbeat timeout has no session header). */
    @Override
    public void configureClientOutboundChannel(ChannelRegistration registration) {
        registration.interceptors(errorHandler().outboundSessionInterceptor());
    }
}
