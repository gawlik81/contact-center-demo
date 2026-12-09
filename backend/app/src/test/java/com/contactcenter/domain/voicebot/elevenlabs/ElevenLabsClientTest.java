package com.contactcenter.domain.voicebot.elevenlabs;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.contactcenter.domain.voicebot.VoicebotPlatformProperties;
import com.contactcenter.domain.voicebot.VoicebotProviderType;
import com.contactcenter.domain.voicebot.VoicebotRegion;
import com.contactcenter.domain.voicebot.VoicebotRuntimeConfig;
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

    private final VoicebotRuntimeConfig config = config(UUID.randomUUID(), VoicebotRegion.US, API_KEY, "agent_1");

    static VoicebotRuntimeConfig config(UUID tenant, VoicebotRegion region, String apiKey, String agentId) {
        return new VoicebotRuntimeConfig(tenant, VoicebotProviderType.ELEVENLABS, region, true, agentId, apiKey, null,
                new byte[32], null, null, null, null, 1L);
    }

    private ElevenLabsClient client(String baseUrl, Duration readTimeout) {
        VoicebotPlatformProperties platform = new VoicebotPlatformProperties();
        platform.getBaseUrls().put(VoicebotRegion.US, baseUrl);
        platform.setReadTimeout(readTimeout);
        platform.validate();
        return new ElevenLabsClient(platform, objectMapper);
    }

    private ElevenLabsClient client() {
        return client("http://127.0.0.1:" + server.getAddress().getPort() + "/", Duration.ofSeconds(4));
    }

    private ElevenLabsClient.RegisteredCall register(ElevenLabsClient client) {
        return register(client, Duration.ofSeconds(4));
    }

    private ElevenLabsClient.RegisteredCall register(ElevenLabsClient client, Duration timeout) {
        return client.registerCall(config, "+48111111111", "+48222222222", Map.of("cc_session_token", "tok"), timeout);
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

        assertThatThrownBy(() -> register(client, Duration.ofMillis(300))).isInstanceOf(ElevenLabsException.class);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
        assertThat(requests.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("tresc odpowiedzi utknela po naglowkach -> limit obejmuje tez odczyt body")
    void timesOutOnBody() {
        stallBody = true;
        ElevenLabsClient client = client("http://127.0.0.1:" + server.getAddress().getPort(), Duration.ofMillis(300));
        long start = System.nanoTime();

        assertThatThrownBy(() -> register(client, Duration.ofMillis(300))).isInstanceOf(ElevenLabsException.class);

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

    @ParameterizedTest
    @CsvSource({"401, false", "429, false", "500, true", "503, true"})
    @DisplayName("BE-308: tylko 5xx nadaje sie do ponowienia")
    void retryableStatuses(int code, boolean retryable) {
        status = code;

        assertThatThrownBy(() -> register(client()))
                .isInstanceOfSatisfying(ElevenLabsException.class,
                        e -> assertThat(e.isRetryable()).isEqualTo(retryable));
    }

    @Test
    @DisplayName("BE-308: timeout i nieosiagalny host nadaja sie do ponowienia, zly TwiML nie")
    void retryableTransportErrors() {
        responseBody = "<Response><Hangup/></Response>";
        assertThatThrownBy(() -> register(client()))
                .isInstanceOfSatisfying(ElevenLabsException.class, e -> assertThat(e.isRetryable()).isFalse());

        assertThatThrownBy(() -> register(client("http://127.0.0.1:1", Duration.ofSeconds(4))))
                .isInstanceOfSatisfying(ElevenLabsException.class, e -> assertThat(e.isRetryable()).isTrue());

        responseBody = TWIML;
        stallHeaders = true;
        assertThatThrownBy(() -> register(client(), Duration.ofMillis(300)))
                .isInstanceOfSatisfying(ElevenLabsException.class, e -> assertThat(e.isRetryable()).isTrue());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{\"status\":\"done\",\"transcript\":[{\"tool_calls\":[{\"tool_name\":\"end_call\"}]}]} | done | true | true",
            "{\"status\":\"processing\",\"transcript\":[{\"tool_calls\":[{\"tool_name\":\"escalate\"}]}]} | processing | false | false",
            "{\"status\":\"failed\",\"transcript\":[]} | failed | false | true",
            "{} | other | false | false",
            "{\"status\":\"x\\ny\"} | other | false | false"})
    @DisplayName("BE-308: odczyt rozmowy - end_call i status koncowy")
    void fetchesConversation(String json, String conversationStatus, boolean endedByAgent, boolean finished) {
        responseBody = json;

        ElevenLabsClient.Conversation conversation = client().fetchConversation(config, "conv_abc");

        assertThat(conversation).isEqualTo(new ElevenLabsClient.Conversation(conversationStatus, endedByAgent, ""));
        assertThat(conversation.finished()).isEqualTo(finished);
        assertThat(path.get()).isEqualTo("GET /v1/convai/conversations/conv_abc");
        assertThat(apiKeyHeader.get()).isEqualTo(API_KEY);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "end_call tool was called. | true",
            "Call ended by remote party | false",
            "Client disconnected: 1000 | false"})
    @DisplayName("BE-308: powod zakonczenia end_call wystarcza przy pustym transkrypcie (processing)")
    void terminationReason(String reason, boolean agentEnded) {
        responseBody = "{\"status\":\"processing\",\"transcript\":[],"
                + "\"metadata\":{\"termination_reason\":\"" + reason + "\"}}";

        ElevenLabsClient.Conversation conversation = client().fetchConversation(config, "conv_abc");

        assertThat(conversation.terminationReason()).isEqualTo(reason);
        assertThat(conversation.agentEnded()).isEqualTo(agentEnded);
    }

    @Test
    @DisplayName("BE-308: powod zakonczenia jest przycinany i bez znakow sterujacych")
    void terminationReasonIsBounded() {
        responseBody = "{\"metadata\":{\"termination_reason\":\"a\\n" + "b".repeat(200) + "\"}}";

        assertThat(client().fetchConversation(config, "conv_abc").terminationReason())
                .hasSize(80).startsWith("a bbb");
    }

    @Test
    @DisplayName("BE-308: odczyt rozmowy - blad HTTP, nie-JSON i podejrzane id")
    void fetchConversationFailures() {
        assertThatThrownBy(() -> client().fetchConversation(config, null)).isInstanceOf(ElevenLabsException.class);
        assertThatThrownBy(() -> client().fetchConversation(config, "../agents")).isInstanceOf(ElevenLabsException.class);
        assertThat(requests.get()).isZero();

        responseBody = "not json {";
        assertThatThrownBy(() -> client().fetchConversation(config, "conv_abc"))
                .isInstanceOf(ElevenLabsException.class).hasNoCause().hasMessageNotContaining("not json {");

        status = 401;
        assertThatThrownBy(() -> client().fetchConversation(config, "conv_abc")).isInstanceOf(ElevenLabsException.class);
    }
}
