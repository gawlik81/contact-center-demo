package com.contactcenter.domain.websocket;

import com.contactcenter.domain.customer.CustomerCliResult;
import com.contactcenter.domain.telephony.CallEvent;
import com.contactcenter.golden.GoldenJson;
import com.contactcenter.infrastructure.config.WebSocketConfig;
import com.contactcenter.infrastructure.websocket.WebSocketLocalDispatcher;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.websocket.autoconfigure.servlet.WebSocketMessagingAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * BE-277: golden JSON of the WebSocket events that the frontend consumes (CONTACT_ASSIGNED, CALL_INCOMING,
 * AGENT_STATUS_CHANGED with {@code reason}/{@code statusSince}, the dialer AFTER_CONTACT status change,
 * CONTACT_MESSAGE_RECEIVED, PONG, QUEUE_UPDATE (supervisors and agents), RECORDING_READY and the CALL_* family).
 *
 * <p>Files are compared with JSONAssert STRICT (field order is not significant) except ONE test that compares the
 * text byte for byte to pin the numeric Instant format.
 *
 * <p><b>Which mapper:</b> events are written to STOMP clients by the broker messaging template's own converter
 * ({@link WebSocketLocalDispatcher#serialize}). {@link WebSocketConfig} does not override
 * {@code configureMessageConverters} (guarded by a test below), so the converter comes from Spring Boot's
 * {@code WebSocketMessagingAutoConfiguration}, which wires the auto-configured Boot JsonMapper (the REST one) into the
 * broker. The tests therefore build a minimal context with {@code @EnableWebSocketMessageBroker}, the real
 * {@link WebSocketLocalDispatcher}, {@code JacksonAutoConfiguration} and {@code WebSocketMessagingAutoConfiguration}
 * (plus the real {@code application.yml}) so the converter is the production one.
 *
 * <p>History (Boot 4 upgrade): the first version of these goldens was recorded WITHOUT
 * {@code WebSocketMessagingAutoConfiguration}, i.e. with Spring's bare default converter (numeric epoch seconds,
 * explicit nulls). That was not the production format: verified on Spring Boot 3.5.16 (full application context)
 * that production used the Boot ObjectMapper (ISO-8601 instants, nulls omitted). The goldens were re-recorded on the
 * Boot 3.5.16 code with the faithful context, and Boot 4 / Jackson 3 reproduces them unchanged.
 *
 * <p>Events are produced the way production produces them: the Rabbit-driven ones through the real
 * {@link RabbitToWebSocketRelay} (captured at the broadcaster), the others through the {@link WebSocketEvent}
 * factories. Only the {@code timestamp} (= {@code Instant.now()} in most factories) is replaced by a fixed value.
 */
@SpringBootTest(classes = WebSocketEventGoldenJsonTest.MiniBroker.class)
@DisplayName("Golden JSON - WebSocket events sent to the frontend (BE-277)")
class WebSocketEventGoldenJsonTest {

    @Configuration
    @EnableWebSocketMessageBroker
    @ImportAutoConfiguration({JacksonAutoConfiguration.class, WebSocketMessagingAutoConfiguration.class})
    @Import(WebSocketLocalDispatcher.class)
    static class MiniBroker implements WebSocketMessageBrokerConfigurer {
        @Override
        public void configureMessageBroker(MessageBrokerRegistry registry) {
            registry.enableSimpleBroker("/topic", "/user");
            registry.setApplicationDestinationPrefixes("/app");
        }

        @Override
        public void registerStompEndpoints(StompEndpointRegistry registry) {
            registry.addEndpoint("/ws");
        }
    }

    private static final UUID TENANT = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID CONTACT = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID AGENT = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final UUID CUSTOMER = UUID.fromString("99999999-9999-4999-8999-999999999999");
    private static final UUID QUEUE = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private static final UUID MESSAGE = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final Instant FIXED_TS = Instant.parse("2026-11-04T10:15:30.123456Z");

    @Autowired
    private WebSocketLocalDispatcher dispatcher;

    @Autowired
    private ObjectMapper bootObjectMapper;

    private final WebSocketEventBroadcaster broadcaster = mock(WebSocketEventBroadcaster.class);
    private final RabbitToWebSocketRelay relay = new RabbitToWebSocketRelay(broadcaster);

    /** Serialises exactly like the production dispatcher, with the non-deterministic timestamp pinned. */
    private String wire(WebSocketEvent event) {
        WebSocketEvent fixed = new WebSocketEvent(event.eventType(), event.tenantId(), event.payload(), FIXED_TS);
        return new String(dispatcher.serialize(fixed), StandardCharsets.UTF_8);
    }

    private WebSocketEvent unicastSentTo(UUID agent) {
        ArgumentCaptor<WebSocketEvent> captor = ArgumentCaptor.forClass(WebSocketEvent.class);
        verify(broadcaster).sendToUser(eq(agent), captor.capture());
        return captor.getValue();
    }

    private Map<String, Object> assignedPayload(boolean withCustomer) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("tenantId", TENANT.toString());
        payload.put("agentId", AGENT.toString());
        payload.put("contactId", CONTACT.toString());
        payload.put("channel", "SOCIAL_FACEBOOK");
        payload.put("customerName", "Zażółć Gęślą");
        payload.put("customerIdentifier", "zazolc@example.com");
        payload.put("queueName", "Support PL");
        if (withCustomer) {
            payload.put("customerId", CUSTOMER.toString());
        }
        return payload;
    }

    private CallEvent.CallEventBuilder incomingCall() {
        return CallEvent.builder()
                .eventType(CallEvent.EventType.CALL_INCOMING)
                .callId("CA-fake-0001")
                .contactId(CONTACT)
                .tenantId(TENANT)
                .agentId(AGENT)
                .from("+48500000000")
                .to("+48221234567")
                .timestamp(Instant.parse("2026-11-04T10:15:29.987654Z"))
                .metadata(Map.of("queueName", "Support PL"));
    }

    // =========================================================================
    // Events
    // =========================================================================

    @Test
    @DisplayName("CONTACT_ASSIGNED (contact.assigned -> relay): channel mapped to type, customerId present")
    void contactAssigned() {
        relay.onContactEvent(assignedPayload(true), "contact.assigned");

        GoldenJson.assertMatches("websocket/contact-assigned.json", wire(unicastSentTo(AGENT)));
    }

    @Test
    @DisplayName("CONTACT_ASSIGNED without customerId: how an absent optional field is written to the client")
    void contactAssignedWithoutCustomer() {
        relay.onContactEvent(assignedPayload(false), "contact.assigned");

        GoldenJson.assertMatches("websocket/contact-assigned-no-customer.json", wire(unicastSentTo(AGENT)));
    }

    @Test
    @DisplayName("CALL_INCOMING for a known customer: lastContacts list with Instants, plugin fields null")
    void callIncomingKnownCustomer() {
        CustomerCliResult cli = new CustomerCliResult(CUSTOMER, "Jan", "Kowalski", "+48500000000", List.of(
                new CustomerCliResult.ContactSummary(UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"),
                        "PHONE", "COMPLETED", Instant.parse("2026-11-03T08:00:00.250Z")),
                new CustomerCliResult.ContactSummary(UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc"),
                        "EMAIL", "ABANDONED", Instant.parse("2026-10-30T12:30:45Z"))));

        relay.onCallEvent(incomingCall().customerInfo(cli).build(), "call.incoming");

        GoldenJson.assertMatches("websocket/call-incoming-known-customer.json", wire(unicastSentTo(AGENT)));
    }

    @Test
    @DisplayName("CALL_INCOMING for an unknown caller with plugin display data and warning")
    void callIncomingUnknownCallerWithPluginData() {
        Map<String, Object> pluginData = new LinkedHashMap<>();
        pluginData.put("crmTier", "GOLD");
        pluginData.put("openCases", 2);
        pluginData.put("vip", true);
        pluginData.put("note", null);

        relay.onCallEvent(incomingCall().pluginDisplayData(pluginData).pluginWarning("partial data").build(),
                "call.incoming");

        GoldenJson.assertMatches("websocket/call-incoming-unknown-caller.json", wire(unicastSentTo(AGENT)));
    }

    @Test
    @DisplayName("AGENT_STATUS_CHANGED with statusSince and reason (PRESENCE_TIMEOUT)")
    void agentStatusChangedWithReason() {
        Map<String, String> payload = Map.of("userId", AGENT.toString(), "tenantId", TENANT.toString(),
                "newStatus", "OFFLINE", "statusSince", "2026-11-04T10:15:30.123456Z", "reason", "PRESENCE_TIMEOUT");

        relay.onAgentStatusEvent(payload, "agent.status.changed");

        GoldenJson.assertMatches("websocket/agent-status-changed-reason.json", wire(unicastSentTo(AGENT)));
    }

    @Test
    @DisplayName("AGENT_STATUS_CHANGED with statusReason (BE-357): the system reason of a BREAK reaches the agent and the wire")
    void agentStatusChangedWithStatusReason() {
        Map<String, String> payload = Map.of("userId", AGENT.toString(), "tenantId", TENANT.toString(),
                "newStatus", "BREAK", "statusSince", "2026-11-04T10:15:30.123456Z", "statusReason", "NO_ANSWER");

        relay.onAgentStatusEvent(payload, "agent.status.changed");

        GoldenJson.assertMatches("websocket/agent-status-changed-status-reason.json", wire(unicastSentTo(AGENT)));
    }

    @Test
    @DisplayName("AGENT_STATUS_CHANGED manual change: no reason, no statusSince (both absent or null on the wire)")
    void agentStatusChangedMinimal() {
        Map<String, String> payload = Map.of("userId", AGENT.toString(), "tenantId", TENANT.toString(),
                "newStatus", "AVAILABLE");

        relay.onAgentStatusEvent(payload, "agent.status.changed");

        GoldenJson.assertMatches("websocket/agent-status-changed-minimal.json", wire(unicastSentTo(AGENT)));
    }

    @Test
    @DisplayName("dialer AFTER_CONTACT (agent.status.changed with newStatus=AFTER_CONTACT, BE-165): statusSince from the DB")
    void dialerAfterContact() {
        Map<String, String> payload = Map.of("userId", AGENT.toString(), "tenantId", TENANT.toString(),
                "newStatus", "AFTER_CONTACT", "oldStatus", "BUSY", "statusSince", "2026-11-04T10:15:30.5Z");

        relay.onAgentStatusEvent(payload, "agent.status.changed");

        WebSocketEvent forAgent = unicastSentTo(AGENT);
        verify(broadcaster).sendToTenantSupervisors(eq(TENANT), any());
        GoldenJson.assertMatches("websocket/agent-status-changed-after-contact.json", wire(forAgent));
    }

    @Test
    @DisplayName("CONTACT_MESSAGE_RECEIVED (BE-154): receivedAt Instant, channel collapsed to SOCIAL, no message content")
    void contactMessageReceived() {
        WebSocketEvent event = WebSocketEvent.contactMessageReceived(TENANT, CONTACT, "SOCIAL_WHATSAPP", MESSAGE,
                Instant.parse("2026-11-04T10:15:29.000123Z"));

        GoldenJson.assertMatches("websocket/contact-message-received.json", wire(event));
    }

    @Test
    @DisplayName("PONG: null payload is written as an explicit null or omitted - pinned")
    void pongNullPayload() {
        GoldenJson.assertMatches("websocket/pong.json", wire(WebSocketEvent.pong(TENANT)));
    }

    @Test
    @DisplayName("Instant format pinned byte for byte: ISO-8601 string with the exact fractional digits (JSONAssert is not strict about number/string formats of numerics)")
    void instantNumberFormatExactText() {
        Map<String, String> payload = Map.of("userId", AGENT.toString(), "tenantId", TENANT.toString(),
                "newStatus", "OFFLINE", "statusSince", "2026-11-04T10:15:30.123456Z", "reason", "PRESENCE_TIMEOUT");

        relay.onAgentStatusEvent(payload, "agent.status.changed");

        GoldenJson.assertMatchesExactly("websocket/agent-status-changed-reason.json", wire(unicastSentTo(AGENT)));
    }

    @Test
    @DisplayName("QUEUE_UPDATE for supervisors (queue.updated -> relay): counts as numbers")
    void queueUpdateForSupervisors() {
        Map<String, String> payload = Map.of("tenantId", TENANT.toString(), "queueId", QUEUE.toString(),
                "waitingCount", "7", "agentsAvailable", "3");

        relay.onQueueEvent(payload, "queue.updated");

        ArgumentCaptor<WebSocketEvent> captor = ArgumentCaptor.forClass(WebSocketEvent.class);
        verify(broadcaster).sendToTenantSupervisors(eq(TENANT), captor.capture());
        GoldenJson.assertMatches("websocket/queue-update.json", wire(captor.getValue()));
    }

    @Test
    @DisplayName("QUEUE_UPDATE for agents: list of waiting items with Instant waitingSince and mapped channel type")
    void queueAgentUpdate() {
        WebSocketEvent event = WebSocketEvent.queueAgentUpdate(TENANT, List.of(
                new WebSocketEvent.QueueItemDto(CONTACT.toString(), "PHONE", "Jan Kowalski", "+48500000000",
                        Instant.parse("2026-11-04T10:14:00.250Z"), "Support PL", 1),
                new WebSocketEvent.QueueItemDto(MESSAGE.toString(), "EMAIL", "Zażółć", "zazolc@example.com",
                        Instant.parse("2026-11-04T10:10:00Z"), "Support PL", 0)));

        GoldenJson.assertMatches("websocket/queue-agent-update.json", wire(event));
    }

    @Test
    @DisplayName("QUEUE_UPDATE for agents with an empty list: [] and not null")
    void queueAgentUpdateEmpty() {
        GoldenJson.assertMatches("websocket/queue-agent-update-empty.json",
                wire(WebSocketEvent.queueAgentUpdate(TENANT, List.of())));
    }

    @Test
    @DisplayName("RECORDING_READY: contactId only")
    void recordingReady() {
        GoldenJson.assertMatches("websocket/recording-ready.json",
                wire(WebSocketEvent.recordingReady(TENANT, AGENT, CONTACT)));
    }

    @Test
    @DisplayName("VOICE_ENDPOINT_CHANGED (BE-353): endpoint, changedAt (microseconds) and reason, chosen by the agent")
    void voiceEndpointChanged() {
        GoldenJson.assertMatches("websocket/voice-endpoint-changed.json", wire(WebSocketEvent.voiceEndpointChanged(
                TENANT, "MOBILE", Instant.parse("2026-11-04T10:15:29.987654Z"), "USER_SELECTED")));
    }

    @Test
    @DisplayName("VOICE_ENDPOINT_CHANGED (BE-353): automatic switch back to WEB (device no longer valid)")
    void voiceEndpointChangedDeviceUnavailable() {
        GoldenJson.assertMatches("websocket/voice-endpoint-changed-device-unavailable.json",
                wire(WebSocketEvent.voiceEndpointChanged(TENANT, "WEB",
                        Instant.parse("2026-11-04T10:15:29.987654Z"), "DEVICE_UNAVAILABLE")));
    }

    @Test
    @DisplayName("CALL_OUTBOUND: customerPhone is the destination number")
    void callOutbound() {
        CallEvent call = incomingCall().eventType(CallEvent.EventType.CALL_OUTBOUND).build();

        GoldenJson.assertMatches("websocket/call-outbound.json", wire(WebSocketEvent.callOutbound(call)));
    }

    @Test
    @DisplayName("CALL_ANSWERED: CallPayload shape (eventType inside the payload)")
    void callAnswered() {
        CallEvent answered = incomingCall().eventType(CallEvent.EventType.CALL_ANSWERED).build();

        GoldenJson.assertMatches("websocket/call-answered.json", wire(WebSocketEvent.callAnswered(answered)));
    }

    @Test
    @DisplayName("CALL_HANGUP: same CallPayload shape as CALL_ANSWERED")
    void callHangup() {
        CallEvent hangup = incomingCall().eventType(CallEvent.EventType.CALL_HANGUP).build();

        GoldenJson.assertMatches("websocket/call-hangup.json", wire(WebSocketEvent.callHangup(hangup)));
    }

    @Test
    @DisplayName("CALL_ANSWERED without contact/agent: null ids are explicit nulls")
    void callAnsweredWithoutIds() {
        CallEvent call = CallEvent.builder().eventType(CallEvent.EventType.CALL_ANSWERED).callId("CA-fake-0002")
                .tenantId(TENANT).from("+48500000000").to("+48221234567")
                .timestamp(Instant.parse("2026-11-04T10:15:29.987654Z")).build();

        GoldenJson.assertMatches("websocket/call-answered-no-ids.json", wire(WebSocketEvent.callAnswered(call)));
    }

    @Test
    @DisplayName("CALL_ANSWERED_BY_AGENT: call id and contact id")
    void callAnsweredByAgent() {
        GoldenJson.assertMatches("websocket/call-answered-by-agent.json",
                wire(WebSocketEvent.callAnsweredByAgent(TENANT, CONTACT.toString(), CONTACT, null)));
    }

    @Test
    @DisplayName("CALL_ANSWERED_BY_AGENT of a consultation leg: contactId is an explicit null")
    void callAnsweredByAgentConsultation() {
        GoldenJson.assertMatches("websocket/call-answered-by-agent-consult.json",
                wire(WebSocketEvent.callAnsweredByAgent(TENANT, "CA-fake-leg2", null, null)));
    }

    @Test
    @DisplayName("CALL_ANSWERED_BY_AGENT with the answer attempt id (BE-471)")
    void callAnsweredByAgentAttempt() {
        GoldenJson.assertMatches("websocket/call-answered-by-agent-attempt.json",
                wire(WebSocketEvent.callAnsweredByAgent(TENANT, CONTACT.toString(), CONTACT,
                        "44444444-4444-4444-8444-444444444444")));
    }

    @Test
    @DisplayName("CALL_OFFER_WITHDRAWN: call id, contact id and reason")
    void callOfferWithdrawn() {
        GoldenJson.assertMatches("websocket/call-offer-withdrawn.json",
                wire(WebSocketEvent.callOfferWithdrawn(TENANT, "CA-fake-0001", CONTACT, "NO_ANSWER")));
    }

    @Test
    @DisplayName("CALL_TRANSFER_CONSULT: original contact, originating agent, customer name from CLI")
    void callTransferConsult() {
        CallEvent call = incomingCall().eventType(CallEvent.EventType.CALL_TRANSFER_CONSULT)
                .callId("CA-fake-leg2")
                .metadata(Map.of("originalContactId", CONTACT.toString(), "originatingAgentId", AGENT.toString()))
                .customerInfo(new CustomerCliResult(CUSTOMER, "Jan", "Kowalski", "+48500000000", List.of()))
                .build();

        GoldenJson.assertMatches("websocket/call-transfer-consult.json",
                wire(WebSocketEvent.callTransferConsult(call)));
    }

    @Test
    @DisplayName("CALL_CONSULT_CANCELLED uses the CallPayload shape")
    void callConsultCancelled() {
        CallEvent cancelled = incomingCall().eventType(CallEvent.EventType.CALL_CONSULT_CANCELLED).build();

        GoldenJson.assertMatches("websocket/call-consult-cancelled.json",
                wire(WebSocketEvent.callConsultCancelled(cancelled)));
    }

    @Test
    @DisplayName("CALL_CONSULT_ANSWERED uses the CallPayload shape")
    void callConsultAnswered() {
        CallEvent answered = incomingCall().eventType(CallEvent.EventType.CALL_CONSULT_ANSWERED).build();

        GoldenJson.assertMatches("websocket/call-consult-answered.json",
                wire(WebSocketEvent.callConsultAnswered(answered)));
    }

    @Test
    @DisplayName("CALL_BRIDGE_COMPLETE: second leg id, new contact id, queue name")
    void callBridgeComplete() {
        CallEvent call = incomingCall().eventType(CallEvent.EventType.CALL_BRIDGE_COMPLETE)
                .callId("CA-fake-leg2").build();

        GoldenJson.assertMatches("websocket/call-bridge-complete.json",
                wire(WebSocketEvent.callBridgeComplete(call)));
    }

    @Test
    @DisplayName("CALL_CONSULT_TRANSFERRED: original contact, original leg, consultation leg")
    void callConsultTransferred() {
        CallEvent call = incomingCall().eventType(CallEvent.EventType.CALL_CONSULT_TRANSFERRED)
                .callId("CA-fake-leg1").metadata(java.util.Map.of("secondLegCallId", "CA-fake-leg2")).build();

        GoldenJson.assertMatches("websocket/call-consult-transferred.json",
                wire(WebSocketEvent.callConsultTransferred(call)));
    }

    // =========================================================================
    // Mapper provenance
    // =========================================================================

    @Test
    @DisplayName("no WebSocketMessageBrokerConfigurer in the application customises the messaging converters (so Boot's auto-configured converter is the production one)")
    void noConfigurerOverridesMessageConverters() {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(WebSocketMessageBrokerConfigurer.class));

        List<String> overriding = scanner.findCandidateComponents("com.contactcenter").stream()
                .map(bd -> bd.getBeanClassName())
                .filter(name -> declaresConverterCustomisation(name))
                .toList();

        // Scans the classpath instead of the Spring context: the production context needs Redis/RabbitMQ/DB; the
        // configurer classes are what decides, and the scan also covers future configurers.
        assertThat(overriding)
                .as("a configurer now customises the messaging converter: this test's mini context no longer "
                        + "reproduces production - import the real configuration instead")
                .isEmpty();
        assertThat(Arrays.stream(WebSocketConfig.class.getInterfaces()))
                .as("WebSocketConfig is expected to be found by the scan")
                .contains(WebSocketMessageBrokerConfigurer.class);
    }

    private static boolean declaresConverterCustomisation(String className) {
        try {
            return Arrays.stream(Class.forName(className).getDeclaredMethods()).map(Method::getName)
                    .anyMatch("configureMessageConverters"::equals);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("STOMP and the REST/Boot mapper write an Instant identically (ISO-8601 string): the broker uses the Boot JsonMapper")
    void stompAndBootMapperWriteInstantsIdentically() throws Exception {
        Instant instant = Instant.parse("2026-11-04T10:15:30.123456Z");
        String viaStomp = new String(dispatcher.serialize(
                new WebSocketEvent("X", TENANT, null, instant)), StandardCharsets.UTF_8);
        String viaBoot = bootObjectMapper.writeValueAsString(new WebSocketEvent("X", TENANT, null, instant));

        assertThat(viaStomp).contains("\"timestamp\":\"2026-11-04T10:15:30.123456Z\"");
        assertThat(viaBoot).contains("\"timestamp\":\"2026-11-04T10:15:30.123456Z\"");
    }
}
