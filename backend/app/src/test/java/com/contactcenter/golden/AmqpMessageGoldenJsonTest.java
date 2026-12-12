package com.contactcenter.golden;

import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.api.user.dto.AgentStatusChangedEvent;
import com.contactcenter.domain.customer.CustomerCliResult;
import com.contactcenter.domain.routing.ContactAssignedEvent;
import com.contactcenter.domain.telephony.CallEvent;
import com.contactcenter.domain.user.AppUser.UserStatus;
import com.contactcenter.infrastructure.config.RabbitMQConfig;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.core.ParameterizedTypeReference;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-277: golden JSON of the messages published to RabbitMQ through the production
 * {@link RabbitMQConfig#jacksonMessageConverter()} ({@code JacksonJsonMessageConverter}, Jackson 3, wire format kept identical to the former
 * {@code Jackson2JsonMessageConverter}) and consumed by
 * {@code RabbitToWebSocketRelay} and the other listeners.
 *
 * <p>Each golden file holds the message properties that matter for deserialization ({@code contentType},
 * {@code contentEncoding}, the {@code __TypeId__} header = sender's class name) plus the body. During a rolling deploy
 * an old and a new instance exchange these messages through the broker: the body shape, the {@code __TypeId__} value
 * and the way a listener's inferred parameter type is applied must stay compatible. The "frozen message" tests feed
 * the golden file (as an old instance wrote it) to the converter, the way a listener would receive it.
 *
 * <p>ObjectMapper: the converter is the production bean method itself ({@code new JacksonJsonMessageConverter(mapper)}
 * with its own mapper built from {@code JsonMappers.legacyBuilder()}), not the Spring Boot mapper.
 */
@DisplayName("Golden JSON - RabbitMQ messages (JacksonJsonMessageConverter) (BE-277)")
class AmqpMessageGoldenJsonTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID CONTACT = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID AGENT = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final UUID QUEUE = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private static final UUID CUSTOMER = UUID.fromString("99999999-9999-4999-8999-999999999999");
    private static final Instant TS = Instant.parse("2026-11-04T10:15:30.123456Z");

    private static final ObjectMapper JSON = JsonMappers.legacy();
    private final MessageConverter converter = new RabbitMQConfig().jacksonMessageConverter();

    /** {@code {contentType, contentEncoding, headers, body}} of the message the converter produces for {@code payload}. */
    private String publish(Object payload) throws IOException {
        Message message = converter.toMessage(payload, new MessageProperties());
        MessageProperties props = message.getMessageProperties();
        ObjectNode node = JSON.createObjectNode();
        node.put("contentType", props.getContentType());
        node.put("contentEncoding", props.getContentEncoding());
        node.set("headers", JSON.valueToTree(props.getHeaders()));
        node.set("body", JSON.readTree(message.getBody()));
        return JSON.writeValueAsString(node);
    }

    /** Rebuilds the message an old instance put on the wire from a golden file. */
    private Message frozen(String name, Type listenerParameterType) throws IOException {
        JsonNode golden = JSON.readTree(GoldenJson.read(name));
        MessageProperties props = new MessageProperties();
        props.setContentType(golden.get("contentType").asString());
        props.setContentEncoding(golden.get("contentEncoding").asString());
        golden.get("headers").properties().forEach(e -> props.setHeader(e.getKey(), e.getValue().asString()));
        // what @RabbitListener does: the parameter type of the listener method is the inferred argument type
        props.setInferredArgumentType(listenerParameterType);
        return new Message(JSON.writeValueAsBytes(golden.get("body")), props);
    }

    private static final Type STRING_MAP = new ParameterizedTypeReference<Map<String, String>>() { }.getType();

    private static final Type OBJECT_MAP = new ParameterizedTypeReference<Map<String, Object>>() { }.getType();

    @Test
    @DisplayName("agent.status.changed (AgentStatusChangedEvent): statusSince is an ISO string, timestamp a number, reason present")
    void agentStatusChangedMessage() throws IOException {
        AgentStatusChangedEvent event = new AgentStatusChangedEvent(AGENT, TENANT, UserStatus.BUSY,
                UserStatus.AFTER_CONTACT, TS, Instant.parse("2026-11-04T10:15:30.5Z"), "PRESENCE_TIMEOUT");

        GoldenJson.assertMatches("amqp/agent-status-changed.json", publish(event));
    }

    @Test
    @DisplayName("agent.status.changed manual change: reason omitted (NON_NULL), null statusSince explicit")
    void agentStatusChangedMessageWithoutReason() throws IOException {
        AgentStatusChangedEvent event = new AgentStatusChangedEvent(AGENT, TENANT, UserStatus.OFFLINE,
                UserStatus.AVAILABLE, TS, null);

        GoldenJson.assertMatches("amqp/agent-status-changed-minimal.json", publish(event));
    }

    @Test
    @DisplayName("frozen agent.status.changed is read as Map<String,String> (relay signature): ISO statusSince intact")
    void frozenAgentStatusReadAsStringMap() throws IOException {
        Object read = converter.fromMessage(frozen("amqp/agent-status-changed.json", STRING_MAP));

        assertThat(read).isInstanceOf(Map.class);
        @SuppressWarnings("unchecked")
        Map<String, String> map = (Map<String, String>) read;
        assertThat(map).containsEntry("userId", AGENT.toString())
                .containsEntry("tenantId", TENANT.toString())
                .containsEntry("newStatus", "AFTER_CONTACT")
                .containsEntry("statusSince", "2026-11-04T10:15:30.500Z")
                .containsEntry("reason", "PRESENCE_TIMEOUT");
    }

    @Test
    @DisplayName("contact.assigned (ContactAssignedEvent): Instant assignedAt as a number, queueId/strategy present")
    void contactAssignedMessage() throws IOException {
        ContactAssignedEvent event = new ContactAssignedEvent(CONTACT, AGENT, QUEUE, TENANT, "LEAST_BUSY", TS,
                "PHONE", "Jan Kowalski", "+48500000000", "Support PL", CUSTOMER.toString());

        GoldenJson.assertMatches("amqp/contact-assigned.json", publish(event));
    }

    @Test
    @DisplayName("frozen contact.assigned is read as Map<String,Object>: the relay reads agentId/contactId/channel/customerId")
    void frozenContactAssignedReadAsObjectMap() throws IOException {
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) converter
                .fromMessage(frozen("amqp/contact-assigned.json", OBJECT_MAP));

        assertThat(map).containsEntry("agentId", AGENT.toString())
                .containsEntry("contactId", CONTACT.toString())
                .containsEntry("channel", "PHONE")
                .containsEntry("customerId", CUSTOMER.toString())
                .containsEntry("queueName", "Support PL");
    }

    private CallEvent incomingCall() {
        return CallEvent.builder()
                .eventType(CallEvent.EventType.CALL_INCOMING).callId("CA-fake-0001").contactId(CONTACT)
                .tenantId(TENANT).agentId(AGENT).from("+48500000000").to("+48221234567").timestamp(TS)
                .metadata(Map.of("queueName", "Support PL"))
                .customerInfo(new CustomerCliResult(CUSTOMER, "Jan", "Kowalski", "+48500000000", List.of(
                        new CustomerCliResult.ContactSummary(UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"),
                                "PHONE", "COMPLETED", Instant.parse("2026-11-03T08:00:00.250Z")))))
                .pluginDisplayData(Map.of("crmTier", "GOLD"))
                .build();
    }

    @Test
    @DisplayName("call.incoming (CallEvent): nested CustomerCliResult carries @class type ids, Instants as numbers")
    void callEventMessage() throws IOException {
        GoldenJson.assertMatches("amqp/call-incoming.json", publish(incomingCall()));
    }

    @Test
    @DisplayName("frozen call.incoming deserialises into CallEvent (listener parameter type) with customerInfo and Instants intact")
    void frozenCallEventReadAsCallEvent() throws IOException {
        Object read = converter.fromMessage(frozen("amqp/call-incoming.json", CallEvent.class));

        assertThat(read).isInstanceOf(CallEvent.class);
        CallEvent call = (CallEvent) read;
        assertThat(call.getEventType()).isEqualTo(CallEvent.EventType.CALL_INCOMING);
        assertThat(call.getContactId()).isEqualTo(CONTACT);
        assertThat(call.getTimestamp()).isEqualTo(TS);
        assertThat(call.getCustomerInfo()).isEqualTo(incomingCall().getCustomerInfo());
        assertThat(call.getMetadata()).containsEntry("queueName", "Support PL");
        assertThat(call.getPluginDisplayData()).containsEntry("crmTier", "GOLD");
    }
}
