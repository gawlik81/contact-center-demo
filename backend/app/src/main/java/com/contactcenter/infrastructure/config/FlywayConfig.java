package com.contactcenter.infrastructure.config;

import lombok.extern.slf4j.Slf4j;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Arrays;

/**
 * Konfiguracja Flyway.
 *
 * <p>Lokalizacje i flagi bezpieczeństwa per profil są w {@code application-{profile}.yml} (seed tylko w dev,
 * clean zablokowany). Tu tylko decyzja, czy start aplikacji migruje schemat, czy go jedynie sprawdza (BE-182).
 */
@Slf4j
@Configuration
public class FlywayConfig {

    /**
     * What happens to the schema at application start (BE-182), for every profile.
     *
     * <p>{@code app.db.migrate-on-start=true} (default): {@code migrate()}, which validates the checksums of the
     * applied migrations first ({@code spring.flyway.validate-on-migrate=true}). {@code false}: nothing is changed;
     * the migration job ({@link DatabaseMigrationCommand}) has to run before, see {@link SchemaVersionCheck}.
     * Either way this happens before JPA and before any bean that uses the database.
     */
    @Bean
    public FlywayMigrationStrategy flywayMigrationStrategy(
            @Value("${app.db.migrate-on-start:true}") boolean migrateOnStart) {
        return flyway -> {
            if (!migrateOnStart) {
                SchemaVersionCheck.verify(flyway);
                return;
            }
            log.info("[Flyway] Uruchamianie migracji bazy danych, lokalizacje: {}",
                    Arrays.toString(flyway.getConfiguration().getLocations()));
            var result = flyway.migrate();
            log.info("[Flyway] Migracje zakończone. Zastosowanych: {}, ostrzeżeń: {}",
                    result.migrationsExecuted, result.warnings.size());
            if (result.migrationsExecuted > 0) {
                log.info("[Flyway] Zastosowane migracje: {}",
                        result.migrations.stream()
                                .map(m -> m.version + " - " + m.description)
                                .toList());
            }
        };
    }

    /**
     * Bean informacyjny Flyway – dostępny przez /actuator/flyway.
     * Spring Boot autoconfigures Flyway automatycznie przez application.yml;
     * ten bean jedynie dokumentuje konfigurację.
     */
    @Bean
    public FlywayInfoLogger flywayInfoLogger(Flyway flyway) {
        return new FlywayInfoLogger(flyway);
    }

    /**
     * Komponent logujący informacje o stanie migracji Flyway przy starcie.
     */
    public record FlywayInfoLogger(Flyway flyway) {
        public FlywayInfoLogger {
            var info = flyway.info();
            var current = info.current();
            if (current != null) {
                log.info("[Flyway] Aktualna wersja schematu: {} ({})",
                        current.getVersion(), current.getDescription());
            } else {
                log.info("[Flyway] Baza danych jest pusta – zostaną zastosowane wszystkie migracje");
            }
            log.info("[Flyway] Oczekujące migracje: {}", info.pending().length);
        }
    }
}
