package com.contactcenter.infrastructure.config;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.support.ListenerExecutionFailedException;
import org.springframework.amqp.support.converter.MessageConversionException;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("RabbitMQ listener failures are logged without message bodies (BE-344)")
class RabbitListenerFailureLoggingTest {

    private static final String SECRET = "SECRET-12345";

    private final RabbitListenerFailureConfig config = new RabbitListenerFailureConfig();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);

    private final Logger amqp = (Logger) LoggerFactory.getLogger("org.springframework.amqp");
    private Level previousAmqpLevel;

    @BeforeEach
    void attach() {
        logs.start();
        root.addAppender(logs);
        // Spring AMQP DEBUG output is part of what must not carry the body
        previousAmqpLevel = amqp.getLevel();
        amqp.setLevel(Level.DEBUG);
    }

    @AfterEach
    void detach() {
        root.detachAppender(logs);
        amqp.setLevel(previousAmqpLevel);
    }

    private static Message message() {
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setConsumerQueue("cc.queue.ws-relay-contacts");
        properties.setReceivedRoutingKey("contact.queued");
        return new Message(("{\"pin\":\"" + SECRET + "\"}").getBytes(StandardCharsets.UTF_8), properties);
    }

    private static Throwable conversionFailure() {
        return new ListenerExecutionFailedException("Listener threw exception " + SECRET,
                new MessageConversionException("bad value " + SECRET), message());
    }

    private String logged() {
        StringBuilder all = new StringBuilder();
        for (ILoggingEvent event : logs.list) {
            all.append(event.getFormattedMessage()).append('\n');
            if (event.getThrowableProxy() != null) {
                all.append(ThrowableProxyUtil.asString(event.getThrowableProxy()));
            }
        }
        return all.toString();
    }

    private void assertMetadataOnly() {
        assertThat(logged())
                .contains("cc.queue.ws-relay-contacts", "contact.queued", MessageConversionException.class.getName())
                .doesNotContain(SECRET);
    }

    @Test
    @DisplayName("recoverer: rejects without requeue, without a cause, and logs metadata only")
    void recoverer() {
        assertThatThrownBy(() -> config.metadataOnlyMessageRecoverer().recover(message(), conversionFailure()))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class)
                .hasNoCause();

        assertMetadataOnly();
    }

    @Test
    @DisplayName("error handler: a fatal conversion error is still not requeued and leaks nothing")
    void errorHandlerFatal() {
        assertThatThrownBy(() -> RabbitListenerFailureConfig.metadataOnlyErrorHandler()
                .handleError(conversionFailure()))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class)
                .hasNoCause();

        assertMetadataOnly();
    }

    @Test
    @DisplayName("Message.toString() no longer shows the body")
    void messageToString() {
        assertThat(message().toString()).doesNotContain(SECRET);
    }
}
