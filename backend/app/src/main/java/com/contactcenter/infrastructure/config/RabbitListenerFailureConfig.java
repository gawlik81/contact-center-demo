package com.contactcenter.infrastructure.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.ImmediateAcknowledgeAmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.listener.ConditionalRejectingErrorHandler;
import org.springframework.amqp.rabbit.listener.FatalExceptionStrategy;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.amqp.rabbit.support.ListenerExecutionFailedException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.ErrorHandler;

import java.util.List;

/**
 * Failure handling of RabbitMQ listeners that never logs message bodies (BE-344).
 *
 * <p>The Spring AMQP defaults print the whole {@link Message} (recoverer, fatal exception strategy) and the
 * exception chain, whose messages may quote the payload (Jackson values, {@code failedMessage=...} of
 * messaging exceptions). Here only metadata, exception class names and stack frames are logged.
 */
@Slf4j
@Configuration
class RabbitListenerFailureConfig {

    private static final int MAX_CAUSE_DEPTH = 10;

    static {
        // Safety net for any other Message.toString(): the body is shown as byte[n] only
        Message.setMaxBodyLength(0);
    }

    /** Used by Spring Boot when listener retry is enabled: rejects (to the DLQ) once retries are exhausted. */
    @Bean
    MessageRecoverer metadataOnlyMessageRecoverer() {
        return (message, cause) -> {
            log.warn("[RabbitMQ] Retries exhausted, message rejected: {}, exception: {}",
                    describe(message), exceptionTypes(cause), withoutMessages(cause, 0));
            // No cause: the container and its error handler would log it
            throw new AmqpRejectAndDontRequeueException("Retries exhausted");
        };
    }

    @Bean
    org.springframework.amqp.rabbit.config.ContainerCustomizer<SimpleMessageListenerContainer>
            metadataOnlyErrorHandlerCustomizer() {
        ErrorHandler errorHandler = metadataOnlyErrorHandler();
        return container -> container.setErrorHandler(errorHandler);
    }

    /**
     * Same decisions as {@link ConditionalRejectingErrorHandler} (fatal errors are not requeued, fatal ones
     * with {@code x-death} are discarded), but nothing thrown or logged here carries the payload.
     */
    static ErrorHandler metadataOnlyErrorHandler() {
        FatalExceptionStrategy strategy = new ConditionalRejectingErrorHandler.DefaultExceptionStrategy() {
            @Override
            protected void logFatalException(ListenerExecutionFailedException t, Throwable cause) {
                // the default logs the failed message
            }
        };
        return failure -> {
            Message failed = failure instanceof ListenerExecutionFailedException listenerFailure
                    ? listenerFailure.getFailedMessage() : null;
            if (isAlreadyRejected(failure)) {
                log.debug("[RabbitMQ] Message rejected: {}", describe(failed));
                return;
            }
            log.warn("[RabbitMQ] Listener failed: {}, exception: {}",
                    describe(failed), exceptionTypes(failure), withoutMessages(failure, 0));
            if (strategy.isFatal(failure)) {
                if (failed != null) {
                    List<?> xDeath = failed.getMessageProperties().getXDeathHeader();
                    if (xDeath != null && !xDeath.isEmpty()) {
                        throw new ImmediateAcknowledgeAmqpException("Fatal and x-death present");
                    }
                }
                throw new AmqpRejectAndDontRequeueException("Fatal listener error");
            }
        };
    }

    private static boolean isAlreadyRejected(Throwable failure) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++, current = current.getCause()) {
            if (current instanceof AmqpRejectAndDontRequeueException) {
                return true;
            }
        }
        return false;
    }

    private static String describe(Message message) {
        if (message == null) {
            return "message unknown";
        }
        MessageProperties properties = message.getMessageProperties();
        return "queue=" + properties.getConsumerQueue()
                + ", routingKey=" + properties.getReceivedRoutingKey()
                + ", type=" + properties.getHeaders().get("__TypeId__")
                + ", size=" + message.getBody().length + " B";
    }

    private static String exceptionTypes(Throwable failure) {
        StringBuilder types = new StringBuilder();
        Throwable current = failure;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++, current = current.getCause()) {
            types.append(depth == 0 ? "" : " <- ").append(current.getClass().getName());
        }
        return types.toString();
    }

    /** Copy of the cause chain with the class names and stack frames, without any exception message. */
    private static Throwable withoutMessages(Throwable failure, int depth) {
        if (failure == null || depth >= MAX_CAUSE_DEPTH) {
            return null;
        }
        String type = failure.getClass().getName();
        Throwable copy = new Throwable(null, withoutMessages(failure.getCause(), depth + 1)) {
            @Override
            public String toString() {
                return type;
            }
        };
        copy.setStackTrace(failure.getStackTrace());
        return copy;
    }
}
