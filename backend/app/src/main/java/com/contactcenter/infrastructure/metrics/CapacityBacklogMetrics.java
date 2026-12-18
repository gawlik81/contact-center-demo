package com.contactcenter.infrastructure.metrics;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.listener.AbstractMessageListenerContainer;
import org.springframework.amqp.rabbit.listener.MessageListenerContainer;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Backlogs that live outside the JVM (BE-183): RabbitMQ queue depth (consumer lag) and the number of IVR keys in
 * Redis. Sampled on an own thread, so a scrape never waits for a broker and a blocked scheduler pool does not freeze
 * the values. An unreadable source reports {@code NaN}; a hung call freezes the values, which shows as an old
 * {@value #LAST_SUCCESS} timestamp.
 *
 * <p>Every instance reports the same cluster-wide numbers: aggregate with {@code max}, not {@code sum}. No tenant ids:
 * IVR keys are only counted per type, queue names are static.
 */
@Slf4j
@Component
public class CapacityBacklogMetrics {

    public static final String QUEUE_MESSAGES = "cc.rabbitmq.queue.messages";
    public static final String QUEUE_CONSUMERS = "cc.rabbitmq.queue.consumers";
    public static final String IVR_KEYS = "cc.ivr.redis.keys";
    /** Epoch seconds of the last complete read per source; the start time of the instance before the first one. */
    public static final String LAST_SUCCESS = "cc.metrics.sample.last.success";

    private static final String SOURCE_RABBITMQ = "rabbitmq";
    private static final String SOURCE_REDIS = "redis";
    private static final String IVR_ROOT = "ivr:";

    private static final Map<String, String> IVR_PREFIXES = Map.of(
            "session", IVR_ROOT + "session:",
            "pending", IVR_ROOT + "pending:");

    private final MeterRegistry registry;
    private final AmqpAdmin amqpAdmin;
    private final ObjectProvider<Queue> queueBeans;
    private final ObjectProvider<RabbitListenerEndpointRegistry> listeners;
    private final StringRedisTemplate redis;
    private final Duration interval;

    /** Immutable, so a scrape thread never sees a half-written pair. */
    private record QueueSample(double messages, double consumers) {
        static final QueueSample UNKNOWN = new QueueSample(Double.NaN, Double.NaN);
    }

    private final Map<String, QueueSample> queues = new ConcurrentHashMap<>();
    private final Map<String, Double> lastSuccess = new ConcurrentHashMap<>();
    private final Map<String, Double> ivrKeys = new ConcurrentHashMap<>();
    private ScheduledExecutorService sampler;

    public CapacityBacklogMetrics(MeterRegistry registry, AmqpAdmin amqpAdmin, ObjectProvider<Queue> queueBeans,
                                  ObjectProvider<RabbitListenerEndpointRegistry> listeners, StringRedisTemplate redis,
                                  @Value("${metrics.sample-interval:30s}") Duration interval) {
        this.registry = registry;
        this.amqpAdmin = amqpAdmin;
        this.queueBeans = queueBeans;
        this.listeners = listeners;
        this.redis = redis;
        this.interval = interval;
        IVR_PREFIXES.keySet().forEach(type -> {
            ivrKeys.put(type, Double.NaN);
            Gauge.builder(IVR_KEYS, ivrKeys, m -> m.get(type))
                    .description("IVR keys in Redis (cluster-wide)")
                    .tag("type", type)
                    .register(registry);
        });
        for (String source : List.of(SOURCE_RABBITMQ, SOURCE_REDIS)) {
            markSuccess(source);
            Gauge.builder(LAST_SUCCESS, lastSuccess, m -> m.get(source))
                    .description("Time of the last complete backlog sample")
                    .baseUnit("seconds")
                    .tag("source", source)
                    .register(registry);
        }
    }

    private void markSuccess(String source) {
        lastSuccess.put(source, System.currentTimeMillis() / 1000.0);
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void startSampling() {
        if (sampler != null) {
            return;
        }
        sampler = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().name("cc-metrics-sampler").daemon(true).factory());
        sampler.scheduleWithFixedDelay(this::sample, 0, interval.toMillis(), TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    public synchronized void stopSampling() {
        if (sampler != null) {
            sampler.shutdownNow();
        }
    }

    /** One sampling pass; never throws (a throwing task would cancel the schedule). */
    void sample() {
        sampleQueues();
        sampleIvrKeys();
    }

    private void sampleQueues() {
        try {
            Set<String> names = queueNames();
            names.forEach(this::register);
            boolean brokerDown = false;
            for (String name : names) {
                QueueInformation info = null;
                if (!brokerDown) {
                    try {
                        info = amqpAdmin.getQueueInfo(name);
                    } catch (RuntimeException e) {
                        // one connection timeout per pass is enough
                        brokerDown = true;
                        log.debug("[Metrics] cannot read RabbitMQ queue depth: {}", e.toString());
                    }
                }
                queues.put(name, info == null ? QueueSample.UNKNOWN
                        : new QueueSample(info.getMessageCount(), info.getConsumerCount()));
            }
            if (!brokerDown) {
                markSuccess(SOURCE_RABBITMQ);
            }
        } catch (RuntimeException e) {
            log.warn("[Metrics] queue sampling failed: {}", e.toString());
        }
    }

    private Set<String> queueNames() {
        Set<String> names = new LinkedHashSet<>();
        queueBeans.orderedStream().map(Queue::getName).forEach(names::add);
        RabbitListenerEndpointRegistry endpoints = listeners.getIfAvailable();
        if (endpoints != null) {
            for (MessageListenerContainer container : endpoints.getListenerContainers()) {
                if (container instanceof AbstractMessageListenerContainer amqp) {
                    names.addAll(Arrays.asList(amqp.getQueueNames()));
                }
            }
        }
        // server-named and generated queues would add a new time series after every restart
        names.removeIf(n -> n.isBlank() || n.startsWith("amq.") || n.startsWith("spring.gen"));
        return names;
    }

    private void register(String name) {
        if (queues.putIfAbsent(name, QueueSample.UNKNOWN) != null) {
            return;
        }
        Gauge.builder(QUEUE_MESSAGES, queues, m -> m.get(name).messages())
                .tag("queue", name)
                .register(registry);
        Gauge.builder(QUEUE_CONSUMERS, queues, m -> m.get(name).consumers())
                .tag("queue", name)
                .register(registry);
    }

    /** One SCAN for all types: a SCAN walks the whole keyspace whatever its pattern is. */
    private void sampleIvrKeys() {
        Map<String, Long> counts = new HashMap<>();
        IVR_PREFIXES.keySet().forEach(type -> counts.put(type, 0L));
        try (Cursor<String> cursor = redis.scan(ScanOptions.scanOptions().match(IVR_ROOT + "*").count(1000).build())) {
            while (cursor.hasNext()) {
                String key = cursor.next();
                IVR_PREFIXES.forEach((type, prefix) -> {
                    if (key.startsWith(prefix)) {
                        counts.merge(type, 1L, Long::sum);
                    }
                });
            }
            counts.forEach((type, count) -> ivrKeys.put(type, count.doubleValue()));
            markSuccess(SOURCE_REDIS);
        } catch (RuntimeException e) {
            IVR_PREFIXES.keySet().forEach(type -> ivrKeys.put(type, Double.NaN));
            log.debug("[Metrics] cannot count IVR keys: {}", e.toString());
        }
    }
}
