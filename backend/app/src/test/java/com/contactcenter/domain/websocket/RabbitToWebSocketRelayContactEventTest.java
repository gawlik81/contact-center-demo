package com.contactcenter.domain.websocket;

import com.contactcenter.domain.routing.ContactQueuedMessage;
import com.contactcenter.infrastructure.config.RabbitMQConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.support.converter.MessageConverter;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

@DisplayName("RabbitToWebSocketRelay - contact.queued with IVR variables (BE-344)")
class RabbitToWebSocketRelayContactEventTest {

    private final MessageConverter converter = new RabbitMQConfig().jacksonMessageConverter();
    private final WebSocketEventBroadcaster broadcaster = mock(WebSocketEventBroadcaster.class);
    private final RabbitToWebSocketRelay relay = new RabbitToWebSocketRelay(broadcaster);

    /** Converts and invokes like @RabbitListener does: the listener parameter type drives deserialisation. */
    private void deliver(Object published, String routingKey) throws Exception {
        Method listener = Arrays.stream(RabbitToWebSocketRelay.class.getDeclaredMethods())
                .filter(m -> m.getName().equals("onContactEvent")).findFirst().orElseThrow();
        Message message = converter.toMessage(published, new MessageProperties());
        message.getMessageProperties().setInferredArgumentType(listener.getGenericParameterTypes()[0]);
        listener.invoke(relay, converter.fromMessage(message), routingKey);
    }

    @Test
    @DisplayName("a ContactQueuedMessage with non-empty ivrVariables is consumed and sends nothing to the UI")
    void queuedWithIvrVariables() {
        ContactQueuedMessage message = new ContactQueuedMessage(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), Map.of("account_number", "SECRET-12345"));

        assertThatCode(() -> deliver(message, "contact.queued")).doesNotThrowAnyException();
        verifyNoInteractions(broadcaster);
    }
}
