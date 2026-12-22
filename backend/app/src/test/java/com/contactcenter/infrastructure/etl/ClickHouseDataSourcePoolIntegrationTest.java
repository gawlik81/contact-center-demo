package com.contactcenter.infrastructure.etl;

import com.contactcenter.domain.etl.ContactDwRow;
import com.contactcenter.domain.etl.DataWarehouseException;
import com.contactcenter.support.TestcontainersSupport;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * BE-390: pula połączeń ClickHouse ({@link ClickHouseDataSourceConfig}) na prawdziwym ClickHouse (Testcontainers).
 *
 * <p>Między klientem a ClickHouse stoi prosty proxy TCP ({@link TcpProxy}): liczy zaakceptowane połączenia (czyli
 * rzeczywiste połączenia TCP otwarte przez sterownik) i pozwala je zerwać albo odmówić nowych - dzięki temu restart
 * ClickHouse jest symulowany deterministycznie (restart kontenera zmienia losowy port hosta).
 */
@DisplayName("ClickHouse DataSource - pula połączeń (BE-390)")
class ClickHouseDataSourcePoolIntegrationTest {

    private static final String DB = "be390";
    private static final int MAX_POOL_SIZE = 2;
    /**
     * Hikari validates a pooled connection on checkout only when it has been idle longer than this (hardcoded default
     * of {@code com.zaxxer.hikari.aliveBypassWindowMs}, read statically at class load, so it cannot be set per test).
     * Tests that depend on validation must stay idle longer than this window.
     */
    private static final long ALIVE_BYPASS_WINDOW_MS = 500;
    private static final long IDLE_PAST_BYPASS_WINDOW_MS = ALIVE_BYPASS_WINDOW_MS + 200;
    private static final Instant START = Instant.parse("2026-12-01T10:00:00Z");

    private static GenericContainer<?> clickhouse;
    private static String directUrl;

    private TcpProxy proxy;
    private HikariDataSource pool;
    private ClickHouseDwWriter writer;
    private JdbcTemplate direct;

    @BeforeAll
    static void startClickHouse() {
        TestcontainersSupport.ensureDockerApiVersion();
        clickhouse = new GenericContainer<>(DockerImageName.parse("clickhouse/clickhouse-server:24.3"))
                .withExposedPorts(8123)
                .withEnv("CLICKHOUSE_USER", "default")
                .withEnv("CLICKHOUSE_PASSWORD", "")
                .withEnv("CLICKHOUSE_DEFAULT_ACCESS_MANAGEMENT", "1")
                .waitingFor(Wait.forHttp("/ping").forPort(8123));
        clickhouse.start();
        String base = "jdbc:clickhouse://" + clickhouse.getHost() + ":" + clickhouse.getMappedPort(8123) + "/";
        new JdbcTemplate(plain(base + "default")).execute("CREATE DATABASE IF NOT EXISTS " + DB);
        directUrl = base + DB;
    }

    @AfterAll
    static void stopClickHouse() {
        if (clickhouse != null) {
            clickhouse.stop();
        }
    }

    @BeforeEach
    void setUp() throws IOException {
        direct = new JdbcTemplate(plain(directUrl));
        direct.execute("DROP TABLE IF EXISTS contacts_dw SYNC");
        createTable();

        proxy = new TcpProxy(clickhouse.getHost(), clickhouse.getMappedPort(8123));
        pool = (HikariDataSource) new ClickHouseDataSourceConfig().clickhouseDataSource(
                "jdbc:clickhouse://localhost:" + proxy.port() + "/" + DB, "default", "",
                MAX_POOL_SIZE, 1500, 600_000, 1_800_000);
        writer = new ClickHouseDwWriter(pool);
    }

    @AfterEach
    void tearDown() {
        pool.close();
        proxy.close();
    }

    @Test
    @DisplayName("100 batchy to nie 100 połączeń: liczba połączeń TCP i rozmiar puli są ograniczone przez max-size")
    void manyBatchesDoNotGrowConnectionCount() {
        for (int i = 0; i < 100; i++) {
            writer.upsert(List.of(row(), row(), row()));
        }

        assertThat(count()).isEqualTo(300L);
        // Walidacja (SELECT 1) może otworzyć dodatkowe połączenie TCP, gdy GC/wolny CI zrobi przerwę > 500 ms, więc
        // górna granica jest luźna: liczy się brak liniowego wzrostu (100 partii), nie dokładna liczba. Twardy limit
        // dla puli pilnuje totalConnections poniżej.
        assertThat(proxy.accepted()).as("połączenia TCP otwarte przez sterownik w 100 batchach")
                .isBetween(1, 10);
        HikariPoolMXBean stats = pool.getHikariPoolMXBean();
        assertThat(stats.getTotalConnections()).isBetween(1, MAX_POOL_SIZE);
        assertThat(stats.getActiveConnections()).isZero();
    }

    @Test
    @DisplayName("kontrola: DriverManagerDataSource (stan sprzed BE-390) otwiera połączenie TCP na każdy batch")
    void controlDriverManagerDataSourceOpensConnectionPerBatch() {
        DriverManagerDataSource perBatch = plain("jdbc:clickhouse://localhost:" + proxy.port() + "/" + DB);
        ClickHouseDwWriter oldWriter = new ClickHouseDwWriter(perBatch);

        for (int i = 0; i < 20; i++) {
            oldWriter.upsert(List.of(row()));
        }

        assertThat(proxy.accepted()).as("bez puli: >= 1 połączenie TCP na batch").isGreaterThanOrEqualTo(20);
    }

    @Test
    @DisplayName("zapis odtwarza połączenie po zerwaniu połączeń (restart ClickHouse) bez DataWarehouseException")
    void writeRecoversAfterConnectionsAreSevered() throws Exception {
        writer.upsert(List.of(row()));
        int acceptedBefore = proxy.accepted();
        proxy.severAll();
        // Hikari pomija walidację dla połączeń użytych w ostatnich 500 ms (aliveBypassWindow) - jak ETL co 60 s
        Thread.sleep(IDLE_PAST_BYPASS_WINDOW_MS);

        writer.upsert(List.of(row()));

        assertThat(proxy.accepted()).as("po zerwaniu sterownik otworzył nowe połączenie TCP")
                .isGreaterThan(acceptedBefore);
        assertThat(count()).isEqualTo(2L);
        assertThat(pool.getHikariPoolMXBean().getActiveConnections()).isZero();
        assertThat(pool.getHikariPoolMXBean().getTotalConnections()).isLessThanOrEqualTo(MAX_POOL_SIZE);
    }

    @Test
    @DisplayName("niedostępny ClickHouse: DataWarehouseException po connection-timeout, bez wycieku; po powrocie zapis działa")
    void unavailableClickHouseFailsFastAndRecovers() throws Exception {
        writer.upsert(List.of(row()));
        proxy.stopAccepting();
        proxy.severAll();
        Thread.sleep(IDLE_PAST_BYPASS_WINDOW_MS); // martwe połączenie ma być zwalidowane, nie użyte w oknie bypass

        long started = System.nanoTime();
        assertThatThrownBy(() -> writer.upsert(List.of(row()))).isInstanceOf(DataWarehouseException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).as("nie zawiesza schedulera")
                .isLessThan(Duration.ofSeconds(10));
        assertThat(pool.getHikariPoolMXBean().getActiveConnections()).isZero();

        proxy.startAccepting();
        writer.upsert(List.of(row()));

        assertThat(count()).isEqualTo(2L);
        assertThat(pool.getHikariPoolMXBean().getActiveConnections()).isZero();
    }

    @Test
    @DisplayName("błąd zapisu (brak tabeli) nie wycieka połączeń; pula nadal działa po naprawie")
    void failedWriteDoesNotLeakConnections() {
        direct.execute("DROP TABLE contacts_dw SYNC");

        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> writer.upsert(List.of(row()))).isInstanceOf(DataWarehouseException.class);
        }

        HikariPoolMXBean stats = pool.getHikariPoolMXBean();
        assertThat(stats.getActiveConnections()).isZero();
        assertThat(stats.getTotalConnections()).isLessThanOrEqualTo(MAX_POOL_SIZE);

        createTable();
        writer.upsert(List.of(row()));
        assertThat(count()).isEqualTo(1L);
        assertThat(stats.getActiveConnections()).isZero();
    }

    @Test
    @DisplayName("kontekst Springa: aplikacja startuje przy niedostępnym ClickHouse, bean nie jest @Primary, pula jest zamykana")
    void contextStartsWithoutClickHouseAndClosesPoolOnShutdown() {
        int deadPort = proxy.port();
        proxy.close(); // nic nie nasłuchuje na tym porcie

        AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext();
        HikariDataSource ds;
        try {
            ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                    "spring.datasource.clickhouse.url", "jdbc:clickhouse://localhost:" + deadPort + "/" + DB,
                    "etl.dw.clickhouse.pool.connection-timeout-ms", "1000",
                    "etl.dw.type", "clickhouse")));
            ctx.register(ClickHouseDataSourceConfig.class);
            ctx.refresh(); // nie rzuca: pula startuje leniwie

            ds = ctx.getBean("clickhouseDataSource", HikariDataSource.class);
            assertThat(ds.getPoolName()).isEqualTo("clickhouse-dw");
            assertThat(ds.getMaximumPoolSize()).as("domyślny max-size").isEqualTo(3);
            assertThat(ds.getConnectionTimeout()).isEqualTo(1000);
            assertThat(ctx.getBeanFactory().getBeanDefinition("clickhouseDataSource").isPrimary()).isFalse();
            assertThat(ds.isClosed()).isFalse();

            assertThatThrownBy(() -> new ClickHouseDwWriter(ds).upsert(List.of(row())))
                    .as("brak ClickHouse = wyjątek, nie zawieszenie").isInstanceOf(DataWarehouseException.class);
        } finally {
            ctx.close();
        }
        assertThat(ds.isClosed()).as("pula zamknięta przy zatrzymaniu kontekstu").isTrue();
    }

    // ---------------------------------------------------------------------------------------------

    private long count() {
        return direct.queryForObject("SELECT count() FROM contacts_dw", Long.class);
    }

    private void createTable() {
        direct.execute("""
                CREATE TABLE contacts_dw (
                    contact_id UUID, tenant_id UUID, agent_id UUID, queue_id UUID, campaign_id UUID,
                    started_at DateTime64(3, 'UTC'), ended_at Nullable(DateTime64(3, 'UTC')),
                    channel LowCardinality(String), direction LowCardinality(String), status LowCardinality(String),
                    disposition_code LowCardinality(String), duration_seconds Nullable(Int32),
                    updated_at DateTime64(3, 'UTC')
                ) ENGINE = MergeTree ORDER BY (tenant_id, contact_id)
                """);
    }

    private static ContactDwRow row() {
        return new ContactDwRow(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, null, "PHONE",
                "INBOUND", "COMPLETED", "", 60, START, null, null);
    }

    private static DriverManagerDataSource plain(String url) {
        DriverManagerDataSource ds = new DriverManagerDataSource();
        ds.setDriverClassName("com.clickhouse.jdbc.ClickHouseDriver");
        ds.setUrl(url);
        ds.setUsername("default");
        ds.setPassword("");
        return ds;
    }

    /** Minimalny proxy TCP: liczy połączenia, potrafi je zerwać i chwilowo odmawiać nowych. */
    private static final class TcpProxy implements AutoCloseable {
        private final String targetHost;
        private final int targetPort;
        private final int port;
        private final AtomicInteger accepted = new AtomicInteger();
        private final List<Socket> open = new CopyOnWriteArrayList<>();
        private volatile ServerSocket server;

        TcpProxy(String targetHost, int targetPort) throws IOException {
            this.targetHost = targetHost;
            this.targetPort = targetPort;
            ServerSocket first = new ServerSocket(0);
            this.port = first.getLocalPort();
            this.server = first;
            acceptLoop(first);
        }

        int port() {
            return port;
        }

        int accepted() {
            return accepted.get();
        }

        void stopAccepting() throws IOException {
            server.close();
        }

        void startAccepting() throws IOException {
            ServerSocket next = new ServerSocket();
            next.setReuseAddress(true);
            next.bind(new InetSocketAddress(port));
            server = next;
            acceptLoop(next);
        }

        void severAll() {
            for (Socket s : open) {
                closeQuietly(s);
            }
            open.clear();
        }

        @Override
        public void close() {
            closeQuietly(server);
            severAll();
        }

        private void acceptLoop(ServerSocket ss) {
            Thread t = new Thread(() -> {
                while (!ss.isClosed()) {
                    try {
                        Socket client = ss.accept();
                        accepted.incrementAndGet();
                        Socket upstream = new Socket(targetHost, targetPort);
                        open.add(client);
                        open.add(upstream);
                        pipe(client, upstream);
                        pipe(upstream, client);
                    } catch (IOException ex) {
                        return;
                    }
                }
            }, "be390-proxy-accept");
            t.setDaemon(true);
            t.start();
        }

        private static void pipe(Socket from, Socket to) {
            Thread t = new Thread(() -> {
                byte[] buf = new byte[8192];
                try (InputStream in = from.getInputStream(); OutputStream out = to.getOutputStream()) {
                    int n;
                    while ((n = in.read(buf)) >= 0) {
                        out.write(buf, 0, n);
                        out.flush();
                    }
                } catch (IOException ignored) {
                    // połączenie zerwane (celowo albo przez drugą stronę)
                } finally {
                    closeQuietly(from);
                    closeQuietly(to);
                }
            }, "be390-proxy-pipe");
            t.setDaemon(true);
            t.start();
        }

        private static void closeQuietly(AutoCloseable c) {
            try {
                c.close();
            } catch (Exception ignored) {
                // best effort
            }
        }
    }
}
