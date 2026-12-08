package com.contactcenter.domain.voicebot.elevenlabs;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;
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
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * HTTP client of the ElevenLabs "register Twilio call" endpoint (BE-304).
 *
 * <p>One attempt, no retries and no redirects (the API key must not leave the configured host).
 */
@Slf4j
@Component
@ConditionalOnElevenLabsPoc
class ElevenLabsClient {

    private static final String REGISTER_CALL_PATH = "/v1/convai/twilio/register-call";
    private static final String API_KEY_HEADER = "xi-api-key";

    /**
     * @param twiml          TwiML to hand to Twilio unchanged
     * @param conversationId ElevenLabs conversation id carried in the TwiML, null when absent
     */
    record RegisteredCall(String twiml, String conversationId) {}

    private final ElevenLabsPocProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final URI registerCallUri;

    ElevenLabsClient(ElevenLabsPocProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.getConnectTimeout())
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.registerCallUri = URI.create(properties.getBaseUrl().replaceAll("/+$", "") + REGISTER_CALL_PATH);
    }

    /**
     * Registers an inbound Twilio call with the PoC agent.
     *
     * @throws ElevenLabsException on timeout, transport error, non-2xx status or a body that is not TwiML
     */
    RegisteredCall registerCall(String from, String to, Map<String, String> dynamicVariables) {
        HttpResponse<String> response = send(requestBody(from, to, dynamicVariables));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new ElevenLabsException("register-call returned HTTP " + response.statusCode());
        }
        return parse(response.body());
    }

    private String requestBody(String from, String to, Map<String, String> dynamicVariables) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("agent_id", properties.getAgentId());
        body.put("from_number", from);
        body.put("to_number", to);
        body.put("direction", "inbound");
        ObjectNode variables = body.putObject("conversation_initiation_client_data").putObject("dynamic_variables");
        dynamicVariables.forEach(variables::put);
        return objectMapper.writeValueAsString(body);
    }

    private HttpResponse<String> send(String body) {
        HttpRequest request = HttpRequest.newBuilder(registerCallUri)
                .header(API_KEY_HEADER, properties.getApiKey())
                .header("Content-Type", "application/json")
                .timeout(properties.getReadTimeout())
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        // HttpRequest.timeout does not cover reading the body, so the wait on the future enforces the limit.
        CompletableFuture<HttpResponse<String>> pending =
                httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        try {
            return pending.get(properties.getReadTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new ElevenLabsException("register-call timed out", e);
        } catch (ExecutionException e) {
            throw new ElevenLabsException("register-call failed: " + e.getCause().getClass().getSimpleName(), e.getCause());
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new ElevenLabsException("register-call interrupted", e);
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
