package com.contactcenter.domain.voicebot.elevenlabs;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("ElevenLabsClient - register-call (stub HTTP)")
class ElevenLabsClientTest {

    private static final String API_KEY = "fake-api-key-123";
    private static final String TWIML = "<Response><Connect><Stream url=\"wss://api.elevenlabs.io/v1/convai/conversation\">"
            + "<Parameter name=\"conversation_id\" value=\"conv_abc\" /></Stream></Connect></Response>";

    private final ObjectMapper objectMapper = JsonMapper.builder().build();
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicReference<String> path = new AtomicReference<>();
    private final AtomicReference<String> apiKeyHeader = new AtomicReference<>();
    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private final CountDownLatch release = new CountDownLatch(1);

    private volatile int status = 200;
    private volatile String responseBody = TWIML;
    private volatile boolean stallHeaders;
    private volatile boolean stallBody;
    private HttpServer server;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            path.set(exchange.getRequestMethod() + " " + exchange.getRequestURI());
            apiKeyHeader.set(exchange.getRequestHeaders().getFirst("xi-api-key"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (stallHeaders) {
                await();
            }
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            if (status == 302) {
                exchange.getResponseHeaders().add("Location", "/elsewhere");
            }
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (stallBody) {
                exchange.getResponseBody().write(bytes, 0, 1);
                exchange.getResponseBody().flush();
                await();
            }
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes, stallBody ? 1 : 0, bytes.length - (stallBody ? 1 : 0));
            }
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        release.countDown();
        server.stop(0);
    }

    private void await() {
        try {
            release.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private ElevenLabsClient client(String baseUrl, Duration readTimeout) {
        ElevenLabsPocProperties properties = new ElevenLabsPocProperties();
        properties.setEnabled(true);
        properties.setTenantId(UUID.randomUUID());
        properties.setAgentId("agent_1");
        properties.setApiKey(API_KEY);
        properties.setToolSecret("0123456789abcdef0123456789abcdef");
        properties.setBaseUrl(baseUrl);
        properties.setReadTimeout(readTimeout);
        properties.validate();
        return new ElevenLabsClient(properties, objectMapper);
    }

    private ElevenLabsClient client() {
        return client("http://127.0.0.1:" + server.getAddress().getPort() + "/", Duration.ofSeconds(4));
    }

    private ElevenLabsClient.RegisteredCall register(ElevenLabsClient client) {
        return client.registerCall("+48111111111", "+48222222222", Map.of("cc_session_token", "tok"));
    }

    @Test
    @DisplayName("wysyla POST z xi-api-key i zwraca TwiML bez zmian wraz z conversation_id")
    void sendsRequestAndReturnsTwiml() {
        ElevenLabsClient.RegisteredCall result = register(client());

        assertThat(result.twiml()).isEqualTo(TWIML);
        assertThat(result.conversationId()).isEqualTo("conv_abc");
        assertThat(path.get()).isEqualTo("POST /v1/convai/twilio/register-call");
        assertThat(apiKeyHeader.get()).isEqualTo(API_KEY);
        JsonNode body = objectMapper.readTree(requestBody.get());
        assertThat(body.path("agent_id").asString()).isEqualTo("agent_1");
        assertThat(body.path("from_number").asString()).isEqualTo("+48111111111");
        assertThat(body.path("to_number").asString()).isEqualTo("+48222222222");
        assertThat(body.path("direction").asString()).isEqualTo("inbound");
        assertThat(body.path("conversation_initiation_client_data").path("dynamic_variables")
                .path("cc_session_token").asString()).isEqualTo("tok");
        assertThat(requestBody.get()).doesNotContain(API_KEY);
    }

    @Test
    @DisplayName("TwiML bez conversation_id jest akceptowany, id = null")
    void acceptsTwimlWithoutConversationId() {
        responseBody = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<Response>\n  <Connect>\n"
                + "    <Stream url=\"wss://api.elevenlabs.io/v1/convai/conversation\"/>\n  </Connect>\n</Response>\n";

        ElevenLabsClient.RegisteredCall result = register(client());

        assertThat(result.conversationId()).isNull();
        assertThat(result.twiml()).isEqualTo(responseBody);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<Response><Dial>+48700000000</Dial></Response>",
            "<Response><Say>x</Say></Response>",
            "<Response><Connect/></Response>",
            "<Response><Connect><Stream url=\"wss://h/x\"/></Connect><Dial>+48700000000</Dial></Response>",
            "<Response><Dial>+48700000000</Dial><Connect><Stream url=\"wss://h/x\"/></Connect></Response>",
            "<Response><Connect><Stream url=\"wss://h/x\"/></Connect><Connect><Stream url=\"wss://h/x\"/></Connect></Response>",
            "<Response><Connect><Stream url=\"wss://h/x\"/><Stream url=\"wss://h/y\"/></Connect></Response>",
            "<Response><Connect><Room>r</Room></Connect></Response>",
            "<Response><Connect action=\"https://evil.example\"><Stream url=\"wss://h/x\"/></Connect></Response>",
            "<Response><Connect><Stream url=\"wss://h/x\" statusCallback=\"https://evil.example\"/></Connect></Response>",
            "<Response><Connect><Stream url=\"ws://h/x\"/></Connect></Response>",
            "<Response><Connect><Stream url=\"https://h/x\"/></Connect></Response>",
            "<Response><Connect><Stream url=\"wss:///x\"/></Connect></Response>",
            "<Response><Connect><Stream/></Connect></Response>",
            "<Response><Connect><Stream url=\"wss://h/x\"><Dial>1</Dial></Stream></Connect></Response>",
            "<Response><Connect><Stream url=\"wss://h/x\"><Parameter name=\"a\" value=\"b\"><Say>x</Say></Parameter></Stream></Connect></Response>",
            "<Response><Connect><Stream url=\"wss://h/x\"><Parameter name=\"a\" value=\"b\" extra=\"c\"/></Stream></Connect></Response>",
            "<Response>text<Connect><Stream url=\"wss://h/x\"/></Connect></Response>",
            "<Response xmlns=\"urn:x\"><Connect><Stream url=\"wss://h/x\"/></Connect></Response>"})
    @DisplayName("TwiML inny niz samo <Connect><Stream wss> -> ElevenLabsException")
    void rejectsTwimlOutsideAllowList(String body) {
        responseBody = body;

        assertThatThrownBy(() -> register(client()))
                .isInstanceOf(ElevenLabsException.class)
                .hasMessageContaining("<Connect><Stream>");
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 401, 422, 500})
    @DisplayName("status inny niz 2xx -> ElevenLabsException, jedna proba, bez tresci odpowiedzi w komunikacie")
    void rejectsNon2xx(int code) {
        status = code;
        responseBody = "{\"detail\":\"secret-detail\"}";

        assertThatThrownBy(() -> register(client()))
                .isInstanceOf(ElevenLabsException.class)
                .hasMessageContaining(String.valueOf(code))
                .hasMessageNotContaining("secret-detail")
                .hasMessageNotContaining(API_KEY);
        assertThat(requests.get()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "   ", "not xml", "{\"twiml\":\"<Response/>\"}", "<html><body/></html>", "<Response/>",
            "<Response>   </Response>",
            "<!DOCTYPE r [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><Response><Say>&x;</Say></Response>"})
    @DisplayName("pusta lub nie-TwiML odpowiedz -> ElevenLabsException")
    void rejectsNonTwiml(String body) {
        responseBody = body;

        assertThatThrownBy(() -> register(client())).isInstanceOf(ElevenLabsException.class);
    }

    @Test
    @DisplayName("brak odpowiedzi w limicie read-timeout -> wyjatek, bez ponowienia")
    void timesOutOnHeaders() {
        stallHeaders = true;
        ElevenLabsClient client = client("http://127.0.0.1:" + server.getAddress().getPort(), Duration.ofMillis(300));
        long start = System.nanoTime();

        assertThatThrownBy(() -> register(client)).isInstanceOf(ElevenLabsException.class);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
        assertThat(requests.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("tresc odpowiedzi utknela po naglowkach -> limit obejmuje tez odczyt body")
    void timesOutOnBody() {
        stallBody = true;
        ElevenLabsClient client = client("http://127.0.0.1:" + server.getAddress().getPort(), Duration.ofMillis(300));
        long start = System.nanoTime();

        assertThatThrownBy(() -> register(client)).isInstanceOf(ElevenLabsException.class);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
    }

    @Test
    @DisplayName("nieosiagalny host -> ElevenLabsException")
    void unreachableHost() {
        ElevenLabsClient client = client("http://127.0.0.1:1", Duration.ofSeconds(4));

        assertThatThrownBy(() -> register(client))
                .isInstanceOf(ElevenLabsException.class)
                .hasMessageNotContaining(API_KEY);
    }
}
