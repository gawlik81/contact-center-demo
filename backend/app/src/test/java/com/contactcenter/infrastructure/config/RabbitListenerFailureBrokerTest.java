package com.contactcenter.infrastructure.config;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.contactcenter.support.RabbitMqTestContainer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Real broker and Spring Boot listener wiring: what reaches the logs when a message is rejected (BE-344). */
@DisplayName("RabbitMQ rejected messages: no bodies in logs, message in the DLQ (BE-344)")
class RabbitListenerFailureBrokerTest {

    /** Unique per run: the appender is on the root logger, so a generic text could come from anywhere. */
    private static final String SECRET = "SECRET-be344-" + UUID.randomUUID();
    private static final String QUEUE = "be344.input";
    private static final String DLQ = "be344.dlq";

    @Configuration
    static class ListenerConfig {

        @Bean
        Queue input() {
            return QueueBuilder.durable(QUEUE).deadLetterExchange("").deadLetterRoutingKey(DLQ).build();
        }

        @Bean
        Queue dlq() {
            return QueueBuilder.durable(DLQ).build();
        }

        @Bean
        Listener listener() {
            return new Listener();
        }
    }

    static class Listener {
        /** A nested object in the body cannot be converted to a text map: the BE-344 failure. */
        @RabbitListener(queues = QUEUE)
        public void on(Map<String, String> payload) {
            throw new IllegalStateException(SECRET + " " + payload);
        }
    }

    /** The {@code org.springframework.amqp*} levels of application-dev.yml, the most verbose profile. */
    private static Map<Logger, Level> applyDevAmqpLevels() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application-dev.yml"));
        Map<Logger, Level> previous = new HashMap<>();
        yaml.getObject().forEach((key, value) -> {
            String property = (String) key;
            if (property.startsWith("logging.level.org.springframework.amqp")) {
                Logger logger = (Logger) LoggerFactory.getLogger(property.substring("logging.level.".length()));
                previous.put(logger, logger.getLevel());
                logger.setLevel(Level.toLevel(value.toString()));
            }
        });
        assertThat(previous).isNotEmpty();
        return previous;
    }

    @ParameterizedTest(name = "listener retry enabled: {0}")
    @ValueSource(booleans = {true, false})
    void rejectedMessageIsDeadLetteredAndNotLogged(boolean retry) {
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        Level level = root.getLevel();
        logs.start();
        root.addAppender(logs);
        root.setLevel(Level.INFO);
        Map<Logger, Level> devLevels = applyDevAmqpLevels();
        try {
            new ApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(RabbitAutoConfiguration.class))
                    .withUserConfiguration(RabbitMQConfigConverter.class, RabbitListenerFailureConfig.class,
                            ListenerConfig.class)
                    .withPropertyValues(
                            "spring.rabbitmq.host=" + RabbitMqTestContainer.host(),
                            "spring.rabbitmq.port=" + RabbitMqTestContainer.amqpPort(),
                            "spring.rabbitmq.username=" + RabbitMqTestContainer.username(),
                            "spring.rabbitmq.password=" + RabbitMqTestContainer.password(),
                            "spring.rabbitmq.listener.simple.retry.enabled=" + retry,
                            // without retry a failing listener would be redelivered forever (Spring default)
                            "spring.rabbitmq.listener.simple.default-requeue-rejected=false",
                            "spring.rabbitmq.listener.simple.retry.max-retries=1",
                            "spring.rabbitmq.listener.simple.retry.initial-interval=10ms")
                    .run(context -> {
                        RabbitTemplate template = context.getBean(RabbitTemplate.class);
                        // nested value: conversion failure (fatal); a flat map: converted (the adapter sees the payload),
                        // then the listener itself throws
                        for (Object body : new Object[] {
                                Map.of("ivrVariables", Map.of("pin", SECRET)),
                                Map.of("pin", SECRET)}) {
                            template.convertAndSend("", QUEUE, body);
                            Message dead = template.receive(DLQ, 15_000);
                            assertThat(dead).isNotNull();
                        }
                    });
        } finally {
            devLevels.forEach(Logger::setLevel);
            root.setLevel(level);
            root.detachAppender(logs);
        }

        StringBuilder all = new StringBuilder();
        for (ILoggingEvent event : logs.list) {
            all.append(event.getFormattedMessage()).append('\n');
            if (event.getThrowableProxy() != null) {
                all.append(ThrowableProxyUtil.asString(event.getThrowableProxy()));
            }
        }
        assertThat(all.toString())
                .contains("queue=" + QUEUE, "MessageConversionException", IllegalStateException.class.getName())
                .doesNotContain(SECRET);
    }

    @Configuration
    static class RabbitMQConfigConverter {
        @Bean
        org.springframework.amqp.support.converter.MessageConverter converter() {
            return new RabbitMQConfig().jacksonMessageConverter();
        }
    }
}
