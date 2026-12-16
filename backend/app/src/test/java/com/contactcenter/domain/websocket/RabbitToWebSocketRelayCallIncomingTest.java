package com.contactcenter.domain.websocket;

import com.contactcenter.domain.telephony.CallEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

@DisplayName("RabbitToWebSocketRelay - CALL_INCOMING routing (BE-235 variant A)")
class RabbitToWebSocketRelayCallIncomingTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID AGENT = UUID.fromString("33333333-3333-3333-3333-333333333333");

    private final WebSocketEventBroadcaster broadcaster = mock(WebSocketEventBroadcaster.class);
    private final RabbitToWebSocketRelay relay = new RabbitToWebSocketRelay(broadcaster);

    private CallEvent incoming(UUID agentId) {
        return CallEvent.builder().eventType(CallEvent.EventType.CALL_INCOMING).callId("CA1")
                .contactId(UUID.randomUUID()).tenantId(TENANT).agentId(agentId)
                .from("+48500100200").to("+48220000000").timestamp(Instant.now()).build();
    }

    @Test
    @DisplayName("CALL_INCOMING without an agent (before routing) goes to supervisors only, never to agents")
    void nullAgentGoesToSupervisorsOnly() {
        relay.onCallEvent(incoming(null), "call.incoming");

        verify(broadcaster).sendToTenantSupervisors(any(), any());
        verify(broadcaster, never()).sendToTenantAgents(any(), any());
        verify(broadcaster, never()).sendToUser(any(), any());
        verifyNoMoreInteractions(broadcaster);
    }

    @Test
    @DisplayName("CALL_INCOMING with an agent goes to that agent and to supervisors, as before")
    void assignedGoesToAgentAndSupervisors() {
        relay.onCallEvent(incoming(AGENT), "call.incoming");

        verify(broadcaster).sendToUser(any(UUID.class), any());
        verify(broadcaster).sendToTenantSupervisors(any(), any());
        verify(broadcaster, never()).sendToTenantAgents(any(), any());
    }
}
