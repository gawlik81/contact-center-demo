package com.contactcenter.infrastructure.etl;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

/**
 * Konfiguracja DataSource dla ClickHouse (BE-030b, pula od BE-390).
 *
 * <p>Aktywowana gdy {@code etl.dw.type=clickhouse}. Tworzy dedykowany
 * {@link DataSource} dla ClickHouse, niezależny od głównego DataSource PostgreSQL
 * (ten jest jawnie {@code @Primary} w {@code PostgresDataSourceConfig}; ten bean NIE jest {@code @Primary}).
 *
 * <p>Używa małej puli {@link HikariDataSource}. Wcześniej był tu {@code DriverManagerDataSource}, który otwierał
 * nowe połączenie (nowego klienta HTTP sterownika) przy każdym {@code JdbcTemplate.batchUpdate}, czyli co
 * {@code etl.sync.write-batch-size} wierszy. Pomiar BE-390 (zob. {@code documentation/tech/08-infrastructure.md}
 * §8.9): połączenie na batch to ok. 2x dłuższy zapis niż na ponownie używanym połączeniu. Pula nie rośnie z liczbą
 * batchy: scheduler ETL jest jednowątkowy (ShedLock), więc w praktyce używane jest jedno połączenie; rozmiar puli
 * ({@code etl.dw.clickhouse.pool.max-size}) to tylko zapas na równoległe wywołania (np. dimensions + fakty).
 *
 * <p>Zachowanie przy niedostępnym ClickHouse: {@code initializationFailTimeout=-1} i leniwe startowanie puli
 * (konstruktor bezparametrowy {@code HikariDataSource}) - aplikacja startuje, gdy ClickHouse jest wyłączony
 * (jak wcześniej przy {@code DriverManagerDataSource}); {@code getConnection()} kończy się wyjątkiem po
 * {@code connection-timeout-ms} (domyślnie 2 s), który {@code ClickHouseDwWriter} opakowuje w
 * {@code DataWarehouseException}. Połączenia są walidowane przy wypożyczeniu
 * zapytaniem {@code SELECT 1} ({@code connectionTestQuery}); {@code isValid()} sterownika 0.6.5 to tylko HTTP
 * {@code GET /ping} (ignoruje timeout, nie sprawdza poświadczeń ani bazy). Hikari waliduje tylko połączenia
 * bezczynne dłużej niż ok. 500 ms, czyli w praktyce raz na zadanie ETL; po restarcie ClickHouse martwe połączenie
 * jest odrzucane i otwierane jest nowe.
 *
 * <p>Domyślny {@code connection-timeout-ms} to 2 s: wątek schedulera jest współdzielony przez 5 zadań ETL i liveness,
 * a dawny {@code DriverManagerDataSource} przy odmowie połączenia kończył się natychmiast.
 *
 * <p>URL musi być w formacie: {@code jdbc:clickhouse://host:8123/database}
 * – port 8123 to HTTP interface ClickHouse (używany przez JDBC driver).
 */
@Slf4j
@Configuration
@ConditionalOnProperty(name = "etl.dw.type", havingValue = "clickhouse")
public class ClickHouseDataSourceConfig {

    /** Nazwa puli - różna od puli PostgreSQL, bo jest tagiem metryk Hikari ({@code hikaricp.*{pool=...}}). */
    public static final String POOL_NAME = "clickhouse-dw";

    /**
     * {@code destroyMethod} jest wnioskowany (Spring wywołuje {@code close()} z {@link AutoCloseable}), ale podajemy
     * go jawnie, żeby zamknięcie puli przy zatrzymaniu aplikacji było widoczne w kodzie.
     */
    @Bean(name = "clickhouseDataSource", destroyMethod = "close")
    public DataSource clickhouseDataSource(
            @Value("${spring.datasource.clickhouse.url}") String url,
            @Value("${spring.datasource.clickhouse.username:default}") String username,
            @Value("${spring.datasource.clickhouse.password:}") String password,
            @Value("${etl.dw.clickhouse.pool.max-size:3}") int maxPoolSize,
            @Value("${etl.dw.clickhouse.pool.connection-timeout-ms:2000}") long connectionTimeoutMs,
            @Value("${etl.dw.clickhouse.pool.idle-timeout-ms:600000}") long idleTimeoutMs,
            @Value("${etl.dw.clickhouse.pool.max-lifetime-ms:1800000}") long maxLifetimeMs
    ) {
        log.info("[ClickHouse] Tworzenie puli {}: url={}, maxPoolSize={}, connectionTimeoutMs={}",
                POOL_NAME, url, maxPoolSize, connectionTimeoutMs);
        // Konstruktor bezparametrowy + copyStateTo: pula startuje leniwie przy pierwszym getConnection() (a nie w
        // konstruktorze), dzięki czemu Spring Boot zdąży podpiąć metryki Micrometer przed startem puli.
        HikariDataSource ds = new HikariDataSource();
        hikariConfig(url, username, password, maxPoolSize, connectionTimeoutMs, idleTimeoutMs, maxLifetimeMs)
                .copyStateTo(ds);
        return ds;
    }

    static HikariConfig hikariConfig(String url, String username, String password, int maxPoolSize,
                                     long connectionTimeoutMs, long idleTimeoutMs, long maxLifetimeMs) {
        HikariConfig config = new HikariConfig();
        config.setPoolName(POOL_NAME);
        config.setDriverClassName("com.clickhouse.jdbc.ClickHouseDriver");
        config.setJdbcUrl(url);
        config.setUsername(username);
        config.setPassword(password);
        config.setMaximumPoolSize(maxPoolSize);
        // Brak zapasu połączeń w bezczynności: ETL pisze raz na minutę, a nieużywane połączenie i tak jest
        // walidowane przy wypożyczeniu. Dzięki temu niedostępny ClickHouse nie generuje szumu z filler'a puli.
        config.setMinimumIdle(0);
        config.setConnectionTimeout(connectionTimeoutMs);
        config.setIdleTimeout(idleTimeoutMs);
        config.setMaxLifetime(maxLifetimeMs);
        // -1: pula nie próbuje połączyć się przy starcie i nie rzuca przy niedostępnym ClickHouse (leniwe zachowanie
        // jak przy DriverManagerDataSource); błąd pojawia się dopiero przy getConnection() po connectionTimeout.
        config.setInitializationFailTimeout(-1);
        // isValid() sterownika 0.6.5 to tylko GET /ping (bez poświadczeń/bazy, ignoruje timeout) - jawne zapytanie.
        config.setConnectionTestQuery("SELECT 1");
        config.setRegisterMbeans(false);
        return config;
    }
}
