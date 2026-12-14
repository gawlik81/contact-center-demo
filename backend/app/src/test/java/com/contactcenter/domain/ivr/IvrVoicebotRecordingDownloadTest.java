package com.contactcenter.domain.ivr;

import com.contactcenter.domain.telephony.TwilioMediaAccess;
import com.contactcenter.domain.tenant.TenantTwilioConfigDecrypted;
import com.contactcenter.domain.tenant.TenantTwilioConfigService;
import com.contactcenter.infrastructure.config.TwilioProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("IvrEngineService - pobieranie nagrania voicebota")
class IvrVoicebotRecordingDownloadTest {

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String CALL_ID = "CA-voicebot-download";

    private final TenantTwilioConfigService configService = mock(TenantTwilioConfigService.class);
    private final TwilioProperties properties = new TwilioProperties();
    private final List<String> authorizationHeaders = new ArrayList<>();
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private HttpServer server;
    private IvrEngineServiceImpl engine;

    @BeforeEach
    void setUp() throws IOException {
        properties.setAccountSid("ACglobal");
        properties.setAuthToken("global-token");
        when(configService.getDecryptedConfig(TENANT_ID)).thenReturn(Optional.of(
                new TenantTwilioConfigDecrypted("ACtenant", "tenant-token", null, null, null, null, null)));

        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            authorizationHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
            if (exchange.getRequestURI().getPath().endsWith("/slow.wav")) {
                // Headers arrive at once, the body only after a delay.
                exchange.sendResponseHeaders(200, 4);
                exchange.getResponseBody().flush();
                try {
                    Thread.sleep(5_000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            } else if (exchange.getRequestURI().getPath().endsWith("/redirect.wav")) {
                exchange.getResponseHeaders().add("Location", "/stolen.wav");
                exchange.sendResponseHeaders(302, -1);
            } else {
                exchange.sendResponseHeaders(200, -1);
            }
            exchange.close();
        });
        server.start();

        ObjectMapper objectMapper = new ObjectMapper();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenReturn(values);
        IvrSessionData session = new IvrSessionData(CALL_ID, UUID.randomUUID(), "node", TENANT_ID);
        when(values.get("ivr:session:" + CALL_ID)).thenReturn(objectMapper.writeValueAsString(session));

        // Brak drzewa IVR w repozytorium: przepływ kończy się zaraz po próbie pobrania nagrania.
        engine = new IvrEngineServiceImpl(mock(IvrTreeRepository.class), null, null, null, null, null, redis,
                null, objectMapper, null, null);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private void download(String path) {
        engine.handleVoicebotRecordingAndBuildTwiml(CALL_ID, TENANT_ID, "https://cc.example.com",
                "http://localhost:" + server.getAddress().getPort()
                        + "/2010-04-01/Accounts/ACtenant/Recordings" + path, "3");
    }

    private TwilioMediaAccess localServerAllowed() {
        return new TwilioMediaAccess(properties, configService) {
            @Override
            protected boolean isTwilioMediaUri(URI uri) {
                return "localhost".equals(uri.getHost());
            }
        };
    }

    @Test
    @DisplayName("RecordingUrl spoza Twilio: brak żądania, więc brak wycieku credentials")
    void nonTwilioUrlIsNeverRequested() {
        engine.twilioMediaAccess = new TwilioMediaAccess(properties, configService);

        download("/RE1");

        assertThat(authorizationHeaders).isEmpty();
    }

    @Test
    @DisplayName("używa credentials tenanta, nie globalnych")
    void usesTenantCredentials() {
        engine.twilioMediaAccess = localServerAllowed();

        download("/RE1");

        assertThat(authorizationHeaders).containsExactly("Basic " + Base64.getEncoder()
                .encodeToString("ACtenant:tenant-token".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    @DisplayName("przekierowanie nie jest śledzone")
    void redirectIsNotFollowed() {
        engine.twilioMediaAccess = localServerAllowed();

        download("/redirect");

        assertThat(authorizationHeaders).hasSize(1);
    }

    @Test
    @DisplayName("limit czasu obejmuje także treść odpowiedzi")
    void slowBodyIsCutOff() {
        engine.twilioMediaAccess = localServerAllowed();
        engine.recordingDownloadTimeout = Duration.ofMillis(500);

        long started = System.nanoTime();
        download("/slow");

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(4));
        assertThat(authorizationHeaders).hasSize(1);
    }

    @Test
    @DisplayName("findSessionTenantId: nieczytelna sesja lub sesja bez tenanta nie udaje braku sesji")
    void unreadableSessionOwnerThrows() {
        assertThat(engine.findSessionTenantId(CALL_ID)).contains(TENANT_ID);
        assertThat(engine.findSessionTenantId("unknown")).isEmpty();

        for (String stored : List.of("not json", "{\"callId\":\"x\"}")) {
            when(values.get("ivr:session:broken")).thenReturn(stored);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> engine.findSessionTenantId("broken"))
                    .isInstanceOf(RuntimeException.class);
        }
    }
}
