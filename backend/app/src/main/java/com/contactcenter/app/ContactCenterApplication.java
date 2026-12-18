package com.contactcenter.app;

import com.contactcenter.infrastructure.config.DatabaseMigrationCommand;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Punkt wejściowy aplikacji Contact Center usageSaaS.
 *
 * <p>Architektura: Modularny monolit (Faza 1). Docelowa migracja do mikroserwisów
 * zachowana poprzez ścisłą izolację modułów: api/, domain/, infrastructure/, security/.
 *
 * <p>Profile Spring: {@code dev} – lokalna baza PostgreSQL, {@code prod} – konfiguracja z ENV.
 *
 * <p>Uwaga: {@code @EnableJpaRepositories} i {@code @EntityScan} są wymagane, ponieważ
 * projekt używa jednocześnie Spring Data JPA i Spring Data Redis. Obecność obu modułów
 * powoduje wejście Spring Data w tryb "strict", w którym automatyczne skanowanie repozytoriów
 * i encji jest wyłączone. Jawne wskazanie jednego pakietu bazowego ({@link #DOMAIN_BASE_PACKAGE}) rozwiązuje niejednoznaczność.
 *
 * @see com.contactcenter.infrastructure.config
 */
@SpringBootApplication(
    scanBasePackages = "com.contactcenter"
)
@EnableJpaRepositories(basePackages = ContactCenterApplication.DOMAIN_BASE_PACKAGE)
@EntityScan(basePackages = ContactCenterApplication.DOMAIN_BASE_PACKAGE)
@ConfigurationPropertiesScan("com.contactcenter")
@EnableAsync
@EnableScheduling
public class ContactCenterApplication {

  /**
   * Single base package for JPA entity and repository scanning (BE-281). Every {@code @Entity} and Spring Data
   * JPA repository must live under it; guarded by {@code NativeQueryResultClassGuardTest}.
   */
  public static final String DOMAIN_BASE_PACKAGE = "com.contactcenter.domain";

  public static void main(String[] args) {
    var unknown = DatabaseMigrationCommand.unknownArgument(args);
    if (unknown.isPresent()) {
      // logging is not initialised yet
      System.err.println("Unknown argument: " + unknown.get() + ". Supported: '" + DatabaseMigrationCommand.NAME
          + "' (migrate the database and exit) and Spring '--key=value' options. Nothing was started.");
      System.exit(1);
    }
    // BE-182: `java -jar app.jar migrate` only migrates the database and exits
    if (DatabaseMigrationCommand.isRequested(args)) {
      System.exit(DatabaseMigrationCommand.run(args));
    }
    SpringApplication.run(ContactCenterApplication.class, args);
  }
}
