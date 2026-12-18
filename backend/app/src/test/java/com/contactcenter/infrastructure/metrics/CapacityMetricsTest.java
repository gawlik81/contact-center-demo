package com.contactcenter.infrastructure.metrics;

import com.contactcenter.infrastructure.config.AsyncConfig;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.export.simple.SimpleMetricsExportAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("Capacity metrics (BE-183)")
class CapacityMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final AmqpAdmin amqpAdmin = mock(AmqpAdmin.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);

    @SuppressWarnings("unchecked")
    private CapacityBacklogMetrics backlog(Queue... queues) {
        ObjectProvider<Queue> queueBeans = mock(ObjectProvider.class);
        when(queueBeans.orderedStream()).thenAnswer(i -> Stream.of(queues));
        return new CapacityBacklogMetrics(registry, amqpAdmin, queueBeans, mock(ObjectProvider.class), redis,
                Duration.ofSeconds(30));
    }

    private double gauge(String name, String tag, String value) {
        return registry.get(name).tag(tag, value).gauge().value();
    }

    @SuppressWarnings("unchecked")
    private static Cursor<String> cursorOf(String... keys) {
        Cursor<String> cursor = mock(Cursor.class);
        Iterator<String> left = List.of(keys).iterator();
        when(cursor.hasNext()).thenAnswer(i -> left.hasNext());
        when(cursor.next()).thenAnswer(i -> left.next());
        return cursor;
    }

    @Test
    @DisplayName("queue depth and IVR key counts are sampled; generated queue names are skipped")
    void samplesQueuesAndKeys() {
        when(amqpAdmin.getQueueInfo("cc.queue.a")).thenReturn(new QueueInformation("cc.queue.a", 7, 2));
        when(redis.scan(any(ScanOptions.class))).thenAnswer(i -> cursorOf("ivr:session:1", "ivr:session:2", "ivr:session:3", "ivr:pending:1",
                "ivr:tts:x"));
        CapacityBacklogMetrics metrics = backlog(new Queue("cc.queue.a"), new Queue("spring.gen-xyz"));

        metrics.sample();

        assertThat(gauge(CapacityBacklogMetrics.QUEUE_MESSAGES, "queue", "cc.queue.a")).isEqualTo(7);
        assertThat(gauge(CapacityBacklogMetrics.QUEUE_CONSUMERS, "queue", "cc.queue.a")).isEqualTo(2);
        assertThat(gauge(CapacityBacklogMetrics.IVR_KEYS, "type", "session")).isEqualTo(3);
        assertThat(gauge(CapacityBacklogMetrics.IVR_KEYS, "type", "pending")).isEqualTo(1);
        verify(redis, times(1)).scan(any(ScanOptions.class));
        assertThat(registry.find(CapacityBacklogMetrics.QUEUE_MESSAGES).gauges()).hasSize(1);
    }

    @Test
    @DisplayName("unreachable broker and Redis report NaN, never throw, and the broker is asked once per pass")
    void unreadableSourcesReportNaN() {
        when(amqpAdmin.getQueueInfo(anyString())).thenThrow(new IllegalStateException("broker down"));
        when(redis.scan(any(ScanOptions.class))).thenThrow(new IllegalStateException("redis down"));
        CapacityBacklogMetrics metrics = backlog(new Queue("cc.queue.a"), new Queue("cc.queue.b"));
        double rabbitBefore = gauge(CapacityBacklogMetrics.LAST_SUCCESS, "source", "rabbitmq");
        double redisBefore = gauge(CapacityBacklogMetrics.LAST_SUCCESS, "source", "redis");

        metrics.sample();

        assertThat(gauge(CapacityBacklogMetrics.LAST_SUCCESS, "source", "rabbitmq")).isEqualTo(rabbitBefore);
        assertThat(gauge(CapacityBacklogMetrics.LAST_SUCCESS, "source", "redis")).isEqualTo(redisBefore);

        assertThat(gauge(CapacityBacklogMetrics.QUEUE_MESSAGES, "queue", "cc.queue.a")).isNaN();
        assertThat(gauge(CapacityBacklogMetrics.QUEUE_MESSAGES, "queue", "cc.queue.b")).isNaN();
        assertThat(gauge(CapacityBacklogMetrics.IVR_KEYS, "type", "session")).isNaN();
        verify(amqpAdmin, times(1)).getQueueInfo(anyString());
    }

    @Test
    @DisplayName("scheduler overdue gauge is 0 when idle and grows while all threads are busy")
    void schedulerOverdue() throws InterruptedException {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.initialize();
        CountDownLatch release = new CountDownLatch(1);
        try {
            SchedulerLagMetrics.bind(registry, "taskScheduler", scheduler);
            assertThat(gauge(SchedulerLagMetrics.METRIC, "name", "taskScheduler")).isZero();

            CountDownLatch busy = new CountDownLatch(1);
            scheduler.execute(() -> {
                busy.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            busy.await();
            scheduler.schedule(() -> { }, Instant.now());

            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(5))
                    .until(() -> gauge(SchedulerLagMetrics.METRIC, "name", "taskScheduler") > 0.2);
        } finally {
            release.countDown();
            scheduler.shutdown();
        }
    }

    @Test
    @DisplayName("a complete pass moves the last-success timestamp of both sources")
    void lastSuccessMoves() {
        when(redis.scan(any(ScanOptions.class))).thenAnswer(i -> cursorOf());
        CapacityBacklogMetrics metrics = backlog(new Queue("cc.queue.a"));
        double before = gauge(CapacityBacklogMetrics.LAST_SUCCESS, "source", "rabbitmq");

        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            metrics.sample();
            assertThat(gauge(CapacityBacklogMetrics.LAST_SUCCESS, "source", "rabbitmq")).isGreaterThan(before);
            assertThat(gauge(CapacityBacklogMetrics.LAST_SUCCESS, "source", "redis")).isGreaterThan(before);
        });
    }

    @Test
    @DisplayName("cc_scheduler_overdue_seconds is bound for the real taskScheduler bean of AsyncConfig")
    void realTaskSchedulerIsBound() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(MetricsAutoConfiguration.class,
                        SimpleMetricsExportAutoConfiguration.class))
                .withUserConfiguration(AsyncConfig.class, SchedulerLagMetrics.class)
                .run(context -> assertThat(context.getBean(MeterRegistry.class)
                        .find(SchedulerLagMetrics.METRIC).tag("name", "taskScheduler").gauge()).isNotNull());
    }

    @Test
    @DisplayName("Prometheus names used by the alerts and the dashboard")
    void exportedNames() {
        PrometheusMeterRegistry prometheus = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        List.of("ws.stomp.dropped", "cc.ewt.stats.fallback", "cc.pubsub.dispatch.rejected", "dialer.call_state_lost")
                .forEach(name -> prometheus.counter(name).increment());
        new CapacityBacklogMetrics(prometheus, amqpAdmin, mock(ObjectProvider.class), mock(ObjectProvider.class),
                redis, Duration.ofSeconds(30));

        assertThat(prometheus.scrape()).contains("ws_stomp_dropped_total", "cc_ewt_stats_fallback_total",
                "cc_pubsub_dispatch_rejected_total", "dialer_call_state_lost_total",
                "cc_metrics_sample_last_success_seconds{source=\"redis\"}");
    }

    @Test
    @DisplayName("half-sent requests do not block the scrape")
    @SuppressWarnings("unchecked")
    void slowClientsDoNotBlockScrape() throws Exception {
        ObjectProvider<PrometheusMeterRegistry> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(new PrometheusMeterRegistry(PrometheusConfig.DEFAULT));
        PrometheusScrapeServer server = new PrometheusScrapeServer(provider, 0, "127.0.0.1");
        server.start();
        List<Socket> slow = new ArrayList<>();
        try (HttpClient client = HttpClient.newHttpClient()) {
            for (int i = 0; i < 5; i++) {
                Socket socket = new Socket("127.0.0.1", server.boundPort());
                slow.add(socket);
                socket.getOutputStream().write('G');
                socket.getOutputStream().flush();
            }
            HttpRequest scrape = HttpRequest.newBuilder(
                            URI.create("http://127.0.0.1:" + server.boundPort() + PrometheusScrapeServer.PATH))
                    .timeout(Duration.ofSeconds(5))
                    .build();

            assertThat(client.send(scrape, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
            assertThat(PrometheusScrapeServer.SERVER_LIMITS.keySet())
                    .allSatisfy(key -> assertThat(System.getProperty(key)).isNotBlank());
        } finally {
            for (Socket socket : slow) {
                socket.close();
            }
            server.stop();
        }
    }

    @Test
    @DisplayName("scrape listener is off without a port and refuses to start when the export is disabled")
    @SuppressWarnings("unchecked")
    void scrapeServerConfiguration() {
        PrometheusScrapeServer off = new PrometheusScrapeServer(mock(ObjectProvider.class), null, "127.0.0.1");
        off.start();
        assertThat(off.isRunning()).isFalse();

        PrometheusScrapeServer noRegistry = new PrometheusScrapeServer(mock(ObjectProvider.class), 0, "127.0.0.1");
        assertThatThrownBy(noRegistry::start).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PROMETHEUS_ENABLED");
    }

    @Test
    @DisplayName("an empty METRICS_SCRAPE_PORT (the shipped default) means disabled, not a startup failure")
    void emptyPortPropertyIsDisabled() {
        new ApplicationContextRunner()
                .withBean(PrometheusScrapeServer.class)
                .withPropertyValues("metrics.scrape.port=")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(PrometheusScrapeServer.class).isRunning()).isFalse();
                });
    }
}
