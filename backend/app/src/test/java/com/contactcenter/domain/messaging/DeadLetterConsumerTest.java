package com.contactcenter.domain.messaging;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("DeadLetterConsumer logs metadata and UUID identifiers, never the body (BE-344)")
class DeadLetterConsumerTest {

    @Test
    void logsMetadataAndIdentifiersOnly() {
        MessageProperties properties = new MessageProperties();
        properties.setHeader("x-death", List.of(Map.of("queue", "cc.queue.ws-relay-contacts",
                "routing-keys", List.of("contact.queued"), "reason", "rejected")));
        properties.setMessageId("SECRET-message-id");
        // allow-listed fields count only in the UUID form; other UUIDs and nested ones are not logged
        byte[] body = ("{\"tenantId\":\"11111111-1111-4111-8111-111111111111\","
                + "\"contactId\":\"SECRET-12345\",\"sessionToken\":\"22222222-2222-4222-8222-222222222222\","
                + "\"ivrVariables\":{\"queueId\":\"33333333-3333-4333-8333-333333333333\"}}")
                .getBytes(StandardCharsets.UTF_8);
        Logger logger = (Logger) LoggerFactory.getLogger(DeadLetterConsumer.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            new DeadLetterConsumer().handleDeadLetter(new Message(body, properties));
        } finally {
            logger.detachAppender(logs);
        }

        assertThat(logs.list).singleElement().extracting(ILoggingEvent::getFormattedMessage).asString()
                .contains("cc.queue.ws-relay-contacts", "contact.queued", "rejected", body.length + " B",
                        "tenantId=11111111-1111-4111-8111-111111111111")
                .doesNotContain("SECRET", "22222222", "33333333");
    }
}
