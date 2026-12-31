package com.contactcenter.domain.websocket;

import com.contactcenter.domain.telephony.CallEvent;
import com.contactcenter.domain.telephony.WebOffer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@DisplayName("RabbitToWebSocketRelay: CALL_OUTBOUND rozmowy dzwoniacej na telefonie (BE-433)")
class RabbitToWebSocketRelayWebOfferTest {

    private final WebSocketEventBroadcaster broadcaster = mock(WebSocketEventBroadcaster.class);
    private final RabbitToWebSocketRelay relay = new RabbitToWebSocketRelay(broadcaster);
    private final UUID tenant = UUID.randomUUID();
    private final UUID agent = UUID.randomUUID();

    private CallEvent outbound(Map<String, String> metadata) {
        return CallEvent.builder().eventType(CallEvent.EventType.CALL_OUTBOUND).callId("CA1").tenantId(tenant)
                .agentId(agent).contactId(UUID.randomUUID()).to("+48555010001").metadata(metadata).build();
    }

    @Test
    @DisplayName("webOffer=false: bez karty u agenta, supervisorzy dostaja zdarzenie")
    void noCardForThePhoneAgent() {
        ReflectionTestUtils.invokeMethod(relay, "handleCallOutbound",
                outbound(Map.of(WebOffer.METADATA_KEY, "false")));

        verify(broadcaster, never()).sendToUser(any(), any());
        verify(broadcaster).sendToTenantSupervisors(eq(tenant), any());
    }

    @Test
    @DisplayName("bez znacznika: jak dotad")
    void cardOtherwise() {
        ReflectionTestUtils.invokeMethod(relay, "handleCallOutbound", outbound(null));

        verify(broadcaster).sendToUser(eq(agent), any());
    }
}
