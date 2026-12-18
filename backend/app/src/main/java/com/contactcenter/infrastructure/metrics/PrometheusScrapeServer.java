package com.contactcenter.infrastructure.metrics;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Metrics-only HTTP listener (BE-183): serves {@code GET /actuator/prometheus} and nothing else, without
 * authentication, on its own port ({@code metrics.scrape.port}, disabled when empty).
 *
 * <p>Why not {@code management.server.port}: that moves ALL actuator endpoints, including {@code /actuator/health},
 * away from the application port and breaks the container healthchecks, the proxy location and the deployment checks
 * that use it. Why not a permit rule on the application port: it would make the endpoint reachable through the reverse
 * proxy. This listener is outside the servlet container, so no security rule of the application port changes: there
 * {@code /actuator/prometheus} still needs a SUPER_ADMIN token. The port must never be published outside the internal
 * network.
 *
 * <p>Slow clients: every exchange runs on its own virtual thread, so a half-sent request cannot starve the scraper, and
 * the JDK server limits below close such connections. The limits are JVM-wide system properties, read once when the
 * first {@code HttpServer} of the JVM is created (this class is the only server in the application); a value the
 * operator already set with {@code -D} is kept.
 */
@Slf4j
@Component
public class PrometheusScrapeServer implements SmartLifecycle {

    public static final String PATH = "/actuator/prometheus";
    private static final String CONTENT_TYPE = "text/plain; version=0.0.4; charset=utf-8";

    /** Seconds to receive a request, seconds to send the response, and open connections at once. */
    static final Map<String, String> SERVER_LIMITS = Map.of(
            "sun.net.httpserver.maxReqTime", "10",
            "sun.net.httpserver.maxRspTime", "30",
            "jdk.httpserver.maxConnections", "20");

    private final ObjectProvider<PrometheusMeterRegistry> registryProvider;
    private final Integer port;
    private final String address;

    private HttpServer server;
    private ExecutorService executor;

    public PrometheusScrapeServer(ObjectProvider<PrometheusMeterRegistry> registryProvider,
                                  @Value("${metrics.scrape.port:}") Integer port,
                                  @Value("${metrics.scrape.address:127.0.0.1}") String address) {
        this.registryProvider = registryProvider;
        this.port = port;
        this.address = address;
    }

    @Override
    public synchronized void start() {
        if (port == null || server != null) {
            return;
        }
        PrometheusMeterRegistry registry = registryProvider.getIfAvailable();
        if (registry == null) {
            throw new IllegalStateException("metrics.scrape.port (METRICS_SCRAPE_PORT) is set, but the Prometheus "
                    + "export is disabled (PROMETHEUS_ENABLED=false). Enable the export or unset the port.");
        }
        SERVER_LIMITS.forEach(System.getProperties()::putIfAbsent);
        try {
            server = HttpServer.create(new InetSocketAddress(address, port), 0);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot open the metrics port " + address + ":" + port, e);
        }
        executor = Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("cc-metrics-scrape-", 1).factory());
        server.setExecutor(executor);
        server.createContext("/", exchange -> handle(exchange, registry));
        server.start();
        log.info("[Metrics] Prometheus scrape listener on {}:{}{}", address, boundPort(), PATH);
    }

    private static void handle(HttpExchange exchange, PrometheusMeterRegistry registry) throws IOException {
        try (exchange) {
            if (!PATH.equals(exchange.getRequestURI().getPath())) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            if (!"GET".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            byte[] body;
            try {
                body = registry.scrape().getBytes(StandardCharsets.UTF_8);
            } catch (RuntimeException e) {
                log.warn("[Metrics] scrape failed", e);
                exchange.sendResponseHeaders(500, -1);
                return;
            }
            exchange.getResponseHeaders().set("Content-Type", CONTENT_TYPE);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        }
    }

    /** The port actually bound ({@code port=0} picks a free one), or -1 when not running. */
    public synchronized int boundPort() {
        return server == null ? -1 : server.getAddress().getPort();
    }

    @Override
    public synchronized void stop() {
        if (server != null) {
            server.stop(0);
            executor.shutdownNow();
            server = null;
        }
    }

    @Override
    public synchronized boolean isRunning() {
        return server != null;
    }
}
