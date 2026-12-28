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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;

import java.net.URI;
import java.util.ArrayList;

/**
 * BE-358 (criterion from MOB-002): the {@code Origin} check of the native STOMP endpoint {@code /ws-native}, on a real
 * Tomcat and the real {@link WebSocketConfig}. The React Native client sends the API's own origin
 * ({@code wss://host} -> {@code https://host}), a non-browser client may send none; a foreign origin (a browser page
 * of another site: CSRF) is refused. Authentication is the JWT in STOMP CONNECT, not the handshake, so this only pins
 * the origin rule: no Origin -> 101, API origin -> 101, foreign origin -> 403.
 */
@SpringBootTest(classes = WebSocketOriginHandshakeE2ETest.TestApp.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"websocket.allowed-origins=https://api.example.test,http://localhost:3000"})
@DisplayName("Handshake /ws-native a naglowek Origin (BE-358)")
class WebSocketOriginHandshakeE2ETest {

    static final UUID T1 = UUID.fromString("11111111-1111-1111-1111-111111111111");
    static final UUID AGENT1 = UUID.fromString("a1a1a1a1-a1a1-a1a1-a1a1-a1a1a1a1a1a1");

    @Configuration
    @ImportAutoConfiguration({TomcatServletWebServerAutoConfiguration.class, DispatcherServletAutoConfiguration.class, WebMvcAutoConfiguration.class,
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

    private static final class Quiet extends TextWebSocketHandler {
    }

    private WebSocketSession handshake(String origin) throws Exception {
        WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
        if (origin != null) {
            headers.setOrigin(origin);
        }
        WebSocketSession s = new StandardWebSocketClient()
                .execute(new Quiet(), headers, URI.create("ws://localhost:" + port + "/ws-native"))
                .get(10, TimeUnit.SECONDS);
        s.close();
        return s;
    }

    @Test
    @DisplayName("bez naglowka Origin (klient natywny): 101")
    void noOriginIsAccepted() throws Exception {
        assertThat(handshake(null)).isNotNull();
    }

    @Test
    @DisplayName("Origin = origin API z WEBSOCKET_ALLOWED_ORIGINS (tak laczy sie aplikacja RN): 101")
    void apiOriginIsAccepted() throws Exception {
        assertThat(handshake("https://api.example.test")).isNotNull();
        assertThat(handshake("http://localhost:3000")).isNotNull();
    }

    @Test
    @DisplayName("obcy Origin: handshake odrzucony statusem 403")
    void foreignOriginIsRejected() {
        assertThatThrownBy(() -> handshake("https://evil.example.test"))
                .hasStackTraceContaining("403");
    }

    @Test
    @DisplayName("origin API spoza listy (np. http://localhost:8080 na demo): 403 - musi byc na liscie w KAZDYM srodowisku")
    void apiOriginMissingFromTheListIsRejected() {
        assertThatThrownBy(() -> handshake("http://localhost:8080"))
                .hasStackTraceContaining("403");
    }
}
