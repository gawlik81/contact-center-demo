package com.contactcenter.domain.tenant;

import com.contactcenter.support.RealHibernateFixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-320 on a REAL Hibernate + PostgreSQL: the column {@code tenant.ai_agents_enabled} (V156) is mapped, defaults to
 * {@code false}, and the two native tenant queries that list explicit columns hydrate it (a missing column in their
 * SELECT would fail the whole tenant list at runtime).
 */
@DisplayName("BE-320: tenant.ai_agents_enabled w encji Tenant i natywnych zapytaniach (prawdziwy Hibernate + Postgres)")
class TenantAiAgentsEnabledIntegrationTest {

    @Configuration
    @EnableJpaRepositories(basePackageClasses = TenantRepository.class)
    static class SpringDataConfig {
    }

    private static RealHibernateFixture fx;
    private static JdbcTemplate seed;
    private static TenantRepository repository;

    @BeforeAll
    static void start() {
        fx = RealHibernateFixture.start("be320_tenant_role", new Class<?>[]{SpringDataConfig.class});
        seed = fx.seed();
        repository = fx.bean(TenantRepository.class);
    }

    @AfterAll
    static void stop() {
        fx.close();
    }

    private UUID tenantWithFlag(String name, boolean flag) {
        UUID id = fx.newTenant(name);
        seed.update("UPDATE tenant SET ai_agents_enabled = ? WHERE tenant_id = ?", flag, id);
        return id;
    }

    @Test
    @DisplayName("nowy tenant z bazy ma uprawnienie wyłączone (DEFAULT FALSE z V156)")
    void defaultIsFalse() {
        UUID id = fx.newTenant("BE-320 default");

        assertThat(repository.findById(id).orElseThrow().isAiAgentsEnabled()).isFalse();
        assertThat(repository.findAiAgentsEnabledById(id)).contains(false);
    }

    @Test
    @DisplayName("findAiAgentsEnabledById: true dla nadanego, pusty dla nieistniejącego tenanta")
    void findFlag() {
        UUID granted = tenantWithFlag("BE-320 granted", true);

        assertThat(repository.findAiAgentsEnabledById(granted)).contains(true);
        assertThat(repository.findAiAgentsEnabledById(UUID.randomUUID())).isEmpty();
    }

    @Test
    @DisplayName("zapis encji zmienia kolumnę; builder bez pola zapisuje false")
    void entityWritesColumn() {
        UUID id = fx.newTenant("BE-320 write");
        Tenant tenant = repository.findById(id).orElseThrow();

        tenant.setAiAgentsEnabled(true);
        repository.save(tenant);

        assertThat(seed.queryForObject("SELECT ai_agents_enabled FROM tenant WHERE tenant_id = ?", Boolean.class, id))
                .isTrue();
        Tenant created = repository.save(Tenant.builder().name("BE-320 builder " + UUID.randomUUID()).build());
        try {
            assertThat(seed.queryForObject("SELECT ai_agents_enabled FROM tenant WHERE tenant_id = ?", Boolean.class,
                    created.getId())).isFalse();
        } finally {
            seed.update("DELETE FROM tenant WHERE tenant_id = ?", created.getId());
        }
    }

    @Test
    @DisplayName("natywne findAllByOptionalFilters i findPageByOptionalFilters hydratują pole aiAgentsEnabled")
    void nativeListQueriesHydrateFlag() {
        String marker = "BE320nq" + UUID.randomUUID().toString().substring(0, 8);
        UUID on = tenantWithFlag(marker + " on", true);
        UUID off = tenantWithFlag(marker + " off", false);

        List<Tenant> all = repository.findAllByOptionalFilters(marker, null);
        assertThat(all).extracting(Tenant::getId).containsExactlyInAnyOrder(on, off);
        assertThat(all).filteredOn(t -> t.getId().equals(on)).singleElement().extracting(Tenant::isAiAgentsEnabled)
                .isEqualTo(true);
        assertThat(all).filteredOn(t -> t.getId().equals(off)).singleElement().extracting(Tenant::isAiAgentsEnabled)
                .isEqualTo(false);

        List<Tenant> page = repository.findPageByOptionalFilters(marker, null, PageRequest.of(0, 10)).getContent();
        assertThat(page).filteredOn(t -> t.getId().equals(on)).singleElement().extracting(Tenant::isAiAgentsEnabled)
                .isEqualTo(true);
    }

    @Test
    @DisplayName("BE-351: natywne zapytania list hydratuja tez mobileAppEnabled (kolumna V171), zapis przez JPA dziala")
    void nativeListQueriesHydrateMobileAppFlag() {
        String marker = "BE351nq" + UUID.randomUUID().toString().substring(0, 8);
        UUID id = tenantWithFlag(marker, false);
        seed.update("UPDATE tenant SET mobile_app_enabled = TRUE WHERE tenant_id = ?", id);

        assertThat(repository.findAllByOptionalFilters(marker, null)).singleElement()
                .extracting(Tenant::isMobileAppEnabled).isEqualTo(true);
        assertThat(repository.findPageByOptionalFilters(marker, null, PageRequest.of(0, 10)).getContent())
                .singleElement().extracting(Tenant::isMobileAppEnabled).isEqualTo(true);

        Tenant loaded = repository.findById(id).orElseThrow();
        loaded.setMobileAppEnabled(false);
        repository.save(loaded);
        assertThat(seed.queryForObject("SELECT mobile_app_enabled FROM tenant WHERE tenant_id = ?", Boolean.class, id))
                .isFalse();
    }

    @Test
    @DisplayName("BE-357: natywne zapytania list hydratuja mobileRingTimeoutSeconds (V174), zapis przez JPA dziala")
    void nativeListQueriesHydrateMobileRingTimeout() {
        String marker = "BE357nq" + UUID.randomUUID().toString().substring(0, 8);
        UUID id = tenantWithFlag(marker, false);
        seed.update("UPDATE tenant SET mobile_ring_timeout_seconds = 45 WHERE tenant_id = ?", id);

        assertThat(repository.findAllByOptionalFilters(marker, null)).singleElement()
                .extracting(Tenant::getMobileRingTimeoutSeconds).isEqualTo(45);
        assertThat(repository.findPageByOptionalFilters(marker, null, PageRequest.of(0, 10)).getContent())
                .singleElement().extracting(Tenant::getMobileRingTimeoutSeconds).isEqualTo(45);

        Tenant loaded = repository.findById(id).orElseThrow();
        loaded.setMobileRingTimeoutSeconds(20);
        repository.save(loaded);
        assertThat(seed.queryForObject("SELECT mobile_ring_timeout_seconds FROM tenant WHERE tenant_id = ?",
                Integer.class, id)).isEqualTo(20);
    }

    @Test
    @DisplayName("BE-358: natywne zapytania list hydratuja mobilePresenceMaxSilenceMinutes (V175), zapis przez JPA dziala")
    void nativeListQueriesHydrateMobilePresenceMaxSilence() {
        String marker = "BE358nq" + UUID.randomUUID().toString().substring(0, 8);
        UUID id = tenantWithFlag(marker, false);
        assertThat(repository.findById(id).orElseThrow().getMobilePresenceMaxSilenceMinutes()).as("domyslnie").isEqualTo(480);
        seed.update("UPDATE tenant SET mobile_presence_max_silence_minutes = 90 WHERE tenant_id = ?", id);

        assertThat(repository.findAllByOptionalFilters(marker, null)).singleElement()
                .extracting(Tenant::getMobilePresenceMaxSilenceMinutes).isEqualTo(90);
        assertThat(repository.findPageByOptionalFilters(marker, null, PageRequest.of(0, 10)).getContent())
                .singleElement().extracting(Tenant::getMobilePresenceMaxSilenceMinutes).isEqualTo(90);

        Tenant loaded = repository.findById(id).orElseThrow();
        loaded.setMobilePresenceMaxSilenceMinutes(1440);
        repository.save(loaded);
        assertThat(seed.queryForObject("SELECT mobile_presence_max_silence_minutes FROM tenant WHERE tenant_id = ?",
                Integer.class, id)).isEqualTo(1440);
    }

    @Test
    @DisplayName("BE-359: natywne zapytania list hydratuja mobileAfterContactSeconds (V176), zapis przez JPA dziala")
    void nativeListQueriesHydrateMobileAfterContactSeconds() {
        String marker = "BE359nq" + UUID.randomUUID().toString().substring(0, 8);
        UUID id = tenantWithFlag(marker, false);
        assertThat(repository.findById(id).orElseThrow().getMobileAfterContactSeconds()).as("domyslnie").isEqualTo(30);
        seed.update("UPDATE tenant SET mobile_after_contact_seconds = 90 WHERE tenant_id = ?", id);

        assertThat(repository.findAllByOptionalFilters(marker, null)).singleElement()
                .extracting(Tenant::getMobileAfterContactSeconds).isEqualTo(90);
        assertThat(repository.findPageByOptionalFilters(marker, null, PageRequest.of(0, 10)).getContent())
                .singleElement().extracting(Tenant::getMobileAfterContactSeconds).isEqualTo(90);

        Tenant loaded = repository.findById(id).orElseThrow();
        loaded.setMobileAfterContactSeconds(0);
        repository.save(loaded);
        assertThat(seed.queryForObject("SELECT mobile_after_contact_seconds FROM tenant WHERE tenant_id = ?",
                Integer.class, id)).as("0 = prosto na AVAILABLE").isZero();
    }
}
