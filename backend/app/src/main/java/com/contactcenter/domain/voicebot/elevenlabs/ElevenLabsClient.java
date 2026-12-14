package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.voicebot.VoicebotAgentIds;
import com.contactcenter.domain.voicebot.VoicebotPlatformProperties;
import com.contactcenter.domain.voicebot.VoicebotRegion;
import com.contactcenter.domain.voicebot.VoicebotRuntimeConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * HTTP client of the ElevenLabs "register Twilio call" (BE-304), "get conversation" (BE-308) and "live count"
 * (BE-329) and "get agent" (BE-330) endpoints.
 *
 * <p>Multi-tenant (BE-323): the API key, agent id and region come with every call from the tenant's
 * {@link VoicebotRuntimeConfig}; the base URL comes only from the platform's region map, never from the tenant. The
 * key goes only into the {@code xi-api-key} header: it is never logged, never put into an exception message and the
 * class has no {@code toString()} that could print it.
 *
 * <p>Every method makes one attempt and follows no redirects (the API key must not leave the configured host);
 * retrying is the caller's decision. Any non-2xx status, timeout or non-TwiML body surfaces as
 * {@link ElevenLabsException} (ElevenLabs documents no status for an exceeded limit - BE-318), so the caller treats
 * all of them as "bot unavailable" and falls back to the agent queue.
 */
@Slf4j
@Component
class ElevenLabsClient {

    private static final String REGISTER_CALL_PATH = "/v1/convai/twilio/register-call";
    private static final String CONVERSATIONS_PATH = "/v1/convai/conversations/";
    private static final String LIVE_COUNT_PATH = "/v1/convai/analytics/live-count?agent_id=";
    private static final String AGENTS_PATH = "/v1/convai/agents/";
    private static final String API_KEY_HEADER = "xi-api-key";
    /** System tool by which the agent hangs up on purpose. */
    private static final String END_CALL_TOOL = "end_call";
    /** The caller is waiting in silence while we ask how the conversation ended. */
    static final Duration MAX_LOOKUP_TIMEOUT = Duration.ofSeconds(2);
    /** An illegal character in a header value would make the JDK HTTP client echo the key in its exception. */
    private static final Pattern HEADER_SAFE = Pattern.compile("[\\x21-\\x7E]+");
    private static final Set<String> KNOWN_STATUSES =
            Set.of("initiated", "in-progress", "processing", "done", "failed");
    private static final int MAX_REASON_LENGTH = 80;
    /** The id comes from third-party TwiML and goes into a URL path. */
    private static final Pattern CONVERSATION_ID = Pattern.compile("[A-Za-z0-9_-]{1,128}");
    /** Far above any real response (an agent or a transcript); more is treated as a failed request. */
    static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;

    /**
     * @param twiml          TwiML to hand to Twilio unchanged
     * @param conversationId ElevenLabs conversation id carried in the TwiML, null when absent
     */
    record RegisteredCall(String twiml, String conversationId) {}

    /**
     * @param status       {@code initiated}, {@code in-progress}, {@code processing}, {@code done}, {@code failed}
     *                     or {@code other}; safe to log
     * @param endedByAgent      the transcript holds a call of the {@code end_call} tool; the transcript stays empty
     *                          until the status is {@code done}
     * @param terminationReason ElevenLabs' own description of the end, already filled while {@code processing};
     *                          shortened and free of control characters, empty when absent
     */
    record Conversation(String status, boolean endedByAgent, String terminationReason) {

        /** The agent hung up on purpose: either signal is enough. */
        boolean agentEnded() {
            // Observed value: "end_call tool was called."
            return endedByAgent || terminationReason.startsWith("end_call tool");
        }

        boolean finished() {
            return "done".equals(status) || "failed".equals(status);
        }
    }

    private final VoicebotPlatformProperties platform;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    ElevenLabsClient(VoicebotPlatformProperties platform, ObjectMapper objectMapper) {
        this.platform = platform;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(platform.getConnectTimeout())
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /**
     * Registers an inbound Twilio call with the agent of the tenant.
     *
     * @param config  runtime config of the tenant whose key, agent and region are used
     * @param timeout limit of the whole exchange
     * @throws ElevenLabsException on timeout, transport error, non-2xx status or a body that is not TwiML
     */
    RegisteredCall registerCall(VoicebotRuntimeConfig config, String from, String to,
                                Map<String, String> dynamicVariables, Duration timeout) {
        HttpRequest request = request(config, REGISTER_CALL_PATH, timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        requestBody(config, from, to, dynamicVariables), StandardCharsets.UTF_8))
                .build();
        return parse(send(request, timeout, "register-call"));
    }

    /**
     * Reads how a conversation is going or has ended.
     *
     * @throws ElevenLabsException when it cannot be read; messages never quote the response
     */
    Conversation fetchConversation(VoicebotRuntimeConfig config, String conversationId) {
        if (conversationId == null || !CONVERSATION_ID.matcher(conversationId).matches()) {
            throw new ElevenLabsException("unusable conversation id");
        }
        Duration timeout = lookupTimeout();
        HttpRequest request = request(config, CONVERSATIONS_PATH + conversationId, timeout)
                .GET()
                .build();
        JsonNode json;
        try {
            json = objectMapper.readTree(send(request, timeout, "get-conversation"));
        } catch (JacksonException e) {
            // no cause: the parser message may quote the transcript
            throw new ElevenLabsException("get-conversation did not return JSON");
        }
        boolean endedByAgent = false;
        for (JsonNode entry : json.path("transcript")) {
            for (JsonNode toolCall : entry.path("tool_calls")) {
                endedByAgent |= END_CALL_TOOL.equals(toolCall.path("tool_name").asString(""));
            }
        }
        String status = json.path("status").asString("");
        String reason = json.path("metadata").path("termination_reason").asString("")
                .replaceAll("\\p{Cntrl}", " ");
        return new Conversation(KNOWN_STATUSES.contains(status) ? status : "other", endedByAgent,
                reason.substring(0, Math.min(reason.length(), MAX_REASON_LENGTH)));
    }

    /**
     * Number of conversations in progress with the agent of the tenant, as ElevenLabs sees it (BE-329, informative).
     *
     * @throws ElevenLabsException when it cannot be read; messages never quote the response
     */
    long fetchLiveCount(VoicebotRuntimeConfig config) {
        if (config == null || config.agentId() == null) {
            throw new ElevenLabsException("voicebot configuration without region or agent");
        }
        Duration timeout = lookupTimeout();
        HttpRequest request = request(config,
                LIVE_COUNT_PATH + URLEncoder.encode(config.agentId(), StandardCharsets.UTF_8), timeout)
                .GET()
                .build();
        JsonNode count;
        try {
            count = objectMapper.readTree(send(request, timeout, "live-count")).path("count");
        } catch (JacksonException e) {
            throw new ElevenLabsException("live-count did not return JSON");
        }
        if (!count.isIntegralNumber() || count.asLong() < 0) {
            throw new ElevenLabsException("live-count returned no usable count");
        }
        return count.asLong();
    }

    /**
     * Reads an agent with credentials that need not be saved (BE-330, connection test). Read-only: no call, no cost.
     * The status is not interpreted here; the body holds the whole agent configuration and must not be logged.
     *
     * @throws ElevenLabsException on timeout or transport error (the cause tells which) or unusable arguments
     */
    HttpResponse<String> fetchAgent(VoicebotRegion region, String apiKey, String agentId) {
        if (!VoicebotAgentIds.isValid(agentId)) {
            throw new ElevenLabsException("unusable agent id");
        }
        Duration timeout = platform.getReadTimeout();
        HttpRequest request = request(region, apiKey, AGENTS_PATH + agentId, timeout)
                .GET()
                .build();
        return exchange(request, timeout, "get-agent");
    }

    private Duration lookupTimeout() {
        return platform.getReadTimeout().compareTo(MAX_LOOKUP_TIMEOUT) < 0
                ? platform.getReadTimeout() : MAX_LOOKUP_TIMEOUT;
    }

    private String requestBody(VoicebotRuntimeConfig config, String from, String to,
                               Map<String, String> dynamicVariables) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("agent_id", config.agentId());
        body.put("from_number", from);
        body.put("to_number", to);
        body.put("direction", "inbound");
        ObjectNode variables = body.putObject("conversation_initiation_client_data").putObject("dynamic_variables");
        dynamicVariables.forEach(variables::put);
        return objectMapper.writeValueAsString(body);
    }

    /**
     * Address from the platform's region map of the tenant; key from the tenant's config. Messages of the exceptions
     * thrown here never contain the key.
     */
    private HttpRequest.Builder request(VoicebotRuntimeConfig config, String path, Duration timeout) {
        if (config == null || config.region() == null || config.agentId() == null || config.agentId().isBlank()) {
            throw new ElevenLabsException("voicebot configuration without region or agent");
        }
        return request(config.region(), config.apiKey(), path, timeout);
    }

    private HttpRequest.Builder request(VoicebotRegion region, String apiKey, String path, Duration timeout) {
        if (apiKey == null || !HEADER_SAFE.matcher(apiKey).matches()) {
            throw new ElevenLabsException("voicebot configuration without a usable API key");
        }
        URI uri;
        try {
            uri = URI.create(platform.baseUrl(region) + path);
        } catch (IllegalArgumentException e) {
            // no cause: nothing to add, and the message must stay free of configuration data
            throw new ElevenLabsException("no ElevenLabs base URL for the region of the tenant");
        }
        return HttpRequest.newBuilder(uri)
                .header(API_KEY_HEADER, apiKey)
                .timeout(timeout);
    }

    /** @return the body of a 2xx response */
    private String send(HttpRequest request, Duration timeout, String operation) {
        HttpResponse<String> response = exchange(request, timeout, operation);
        int status = response.statusCode();
        if (status < 200 || status >= 300) {
            throw new ElevenLabsException(operation + " returned HTTP " + status, null, status >= 500);
        }
        return response.body();
    }

    private HttpResponse<String> exchange(HttpRequest request, Duration timeout, String operation) {
        // HttpRequest.timeout does not cover reading the body, so the wait on the future enforces the limit.
        AtomicBoolean tooLarge = new AtomicBoolean();
        CompletableFuture<HttpResponse<String>> pending = httpClient.sendAsync(request,
                info -> new CappedBody(HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8), tooLarge));
        HttpResponse<String> response;
        try {
            response = pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new ElevenLabsException(operation + " timed out", e, true);
        } catch (ExecutionException e) {
            if (tooLarge.get()) {
                // no cause: not a transport problem
                throw new ElevenLabsException(operation + " response too large");
            }
            throw new ElevenLabsException(operation + " failed: " + e.getCause().getClass().getSimpleName(),
                    e.getCause(), true);
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new ElevenLabsException(operation + " interrupted", e);
        }
        return response;
    }

    /** Passes the body on up to {@link #MAX_RESPONSE_BYTES}; then cancels the exchange and fails it. */
    private static final class CappedBody implements HttpResponse.BodySubscriber<String> {

        private final HttpResponse.BodySubscriber<String> delegate;
        private final AtomicBoolean tooLarge;
        private Flow.Subscription subscription;
        private long received;

        CappedBody(HttpResponse.BodySubscriber<String> delegate, AtomicBoolean tooLarge) {
            this.delegate = delegate;
            this.tooLarge = tooLarge;
        }

        @Override
        public void onSubscribe(Flow.Subscription s) {
            subscription = s;
            delegate.onSubscribe(s);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            if (tooLarge.get()) {
                return;
            }
            for (ByteBuffer buffer : buffers) {
                received += buffer.remaining();
            }
            if (received > MAX_RESPONSE_BYTES) {
                tooLarge.set(true);
                subscription.cancel();
                delegate.onError(new IOException("response body too large"));
                return;
            }
            delegate.onNext(buffers);
        }

        @Override
        public void onError(Throwable throwable) {
            if (!tooLarge.get()) {
                delegate.onError(throwable);
            }
        }

        @Override
        public void onComplete() {
            if (!tooLarge.get()) {
                delegate.onComplete();
            }
        }

        @Override
        public CompletionStage<String> getBody() {
            return delegate.getBody();
        }
    }

    /**
     * Allow-list: third-party TwiML goes to Twilio unchanged, so only
     * {@code <Response><Connect><Stream url="wss://..."><Parameter name value/>*} is accepted - no other verb,
     * element, attribute or text (a {@code <Dial>} or an {@code action} URL would redirect the caller's call).
     */
    private static RegisteredCall parse(String twiml) {
        if (twiml == null || twiml.isBlank()) {
            throw new ElevenLabsException("register-call returned an empty body");
        }
        Element response = parseXml(twiml).getDocumentElement();
        requireElement(response, "Response", Set.of());
        Element connect = onlyChild(response, "Connect", Set.of());
        Element stream = onlyChild(connect, "Stream", Set.of("url"));
        requireSecureWebSocket(stream.getAttribute("url"));

        String conversationId = null;
        for (Element parameter : childElements(stream)) {
            requireElement(parameter, "Parameter", Set.of("name", "value"));
            if (!childElements(parameter).isEmpty()) {
                throw notAllowed();
            }
            if ("conversation_id".equals(parameter.getAttribute("name")) && !parameter.getAttribute("value").isBlank()) {
                conversationId = parameter.getAttribute("value");
            }
        }
        return new RegisteredCall(twiml, conversationId);
    }

    private static ElevenLabsException notAllowed() {
        return new ElevenLabsException("register-call returned TwiML other than <Connect><Stream>");
    }

    private static void requireElement(Element element, String name, Set<String> allowedAttributes) {
        if (!name.equals(element.getTagName())) {
            throw notAllowed();
        }
        NamedNodeMap attributes = element.getAttributes();
        for (int i = 0; i < attributes.getLength(); i++) {
            if (!allowedAttributes.contains(attributes.item(i).getNodeName())) {
                throw notAllowed();
            }
        }
    }

    private static Element onlyChild(Element parent, String name, Set<String> allowedAttributes) {
        List<Element> children = childElements(parent);
        if (children.size() != 1) {
            throw notAllowed();
        }
        requireElement(children.getFirst(), name, allowedAttributes);
        return children.getFirst();
    }

    /** Child elements; anything else than elements and whitespace is rejected. */
    private static List<Element> childElements(Element parent) {
        List<Element> elements = new ArrayList<>();
        for (Node child = parent.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element element) {
                elements.add(element);
            } else if (child.getNodeType() != Node.TEXT_NODE || !child.getTextContent().isBlank()) {
                throw notAllowed();
            }
        }
        return elements;
    }

    private static void requireSecureWebSocket(String url) {
        try {
            URI uri = new URI(url);
            if ("wss".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null) {
                return;
            }
        } catch (URISyntaxException e) {
            // rejected below; the URL itself is not quoted
        }
        throw notAllowed();
    }

    private static Document parseXml(String xml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            DocumentBuilder builder = factory.newDocumentBuilder();
            builder.setErrorHandler(new DefaultHandler()); // no "[Fatal Error]" on stderr
            return builder.parse(new InputSource(new StringReader(xml)));
        } catch (SAXException | IOException e) {
            // no cause: the parser message may quote the response body
            throw new ElevenLabsException("register-call did not return TwiML");
        } catch (ParserConfigurationException e) {
            throw new ElevenLabsException("XML parser cannot be configured", e);
        }
    }
}
