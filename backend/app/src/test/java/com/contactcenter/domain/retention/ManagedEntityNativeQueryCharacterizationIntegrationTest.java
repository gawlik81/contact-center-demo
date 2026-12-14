package com.contactcenter.domain.retention;

import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.contactcenter.support.ProductionEntityScan;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * BE-278 characterization (so that a Hibernate 7 change in native query result mapping becomes visible):
 * {@code createNativeQuery("SELECT * ...", TenantRetentionPolicy.class)} - an entity with {@code @Enumerated(STRING)}
 * and Lombok {@code @AllArgsConstructor} - works when the entity is managed, and (control) fails with the historical
 * {@code ClassCastException} when it is NOT in the persistence unit.
 *
 * <p>The negative control documents CURRENT Hibernate 6 behaviour and may legitimately change in Hibernate 7:
 * <ul>
 *   <li>a different exception type (e.g. a mapping/instantiation exception instead of {@code ClassCastException}):
 *       the failure mode still exists - update the expected type here and in the repository/guard docs;</li>
 *   <li>no exception at all: Hibernate 7 hydrates non-entity result classes safely - a deliberate decision point
 *       (the {@code @EntityScan} guard may become less critical); update this test and the docs consciously.</li>
 * </ul>
 * Neither outcome is a regression of the application; the test only makes the change visible.
 */
@DisplayName("BE-278: natywne zapytanie z resultClass - encja zarzadzana (enum + @AllArgsConstructor) vs niezarzadzana")
class ManagedEntityNativeQueryCharacterizationIntegrationTest {

    private static final String SQL = "SELECT * FROM tenant_retention_policy WHERE tenant_id = CAST(:tenantId AS uuid)";

    private static HikariDataSource pool;
    private static JdbcTemplate seed;
    private static UUID tenantId;
    private static LocalContainerEntityManagerFactoryBean managedEmf;
    private static LocalContainerEntityManagerFactoryBean unmanagedEmf;

    @BeforeAll
    static void start() {
        pool = PostgresTestDatabase.superuserPool(2);
        seed = new JdbcTemplate(pool);
        tenantId = PostgresTestDatabase.insertTenant(seed, "BE-278 characterization " + UUID.randomUUID());
        seed.update("INSERT INTO tenant_retention_policy (policy_id, tenant_id, data_category, retention_months, "
                + "auto_purge_enabled) VALUES (?, ?, 'RECORDINGS', 12, TRUE)", UUID.randomUUID(), tenantId);

        managedEmf = emf(ProductionEntityScan.managedEntities(), "be278-managed");
        Class<?>[] withoutRetentionPolicy = Arrays.stream(ProductionEntityScan.managedEntities())
                .filter(c -> c != TenantRetentionPolicy.class).toArray(Class<?>[]::new);
        unmanagedEmf = emf(withoutRetentionPolicy, "be278-unmanaged");
    }

    @AfterAll
    static void stop() {
        seed.update("DELETE FROM tenant_retention_policy WHERE tenant_id = ?", tenantId);
        seed.update("DELETE FROM tenant WHERE tenant_id = ?", tenantId);
        managedEmf.destroy();
        unmanagedEmf.destroy();
        pool.close();
    }

    private static LocalContainerEntityManagerFactoryBean emf(Class<?>[] entities, String unitName) {
        LocalContainerEntityManagerFactoryBean bean = new LocalContainerEntityManagerFactoryBean();
        bean.setDataSource(pool);
        bean.setManagedTypes(PersistenceManagedTypes.of(
                Arrays.stream(entities).map(Class::getName).toArray(String[]::new)));
        bean.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        bean.setPersistenceUnitName(unitName);
        bean.setJpaPropertyMap(JpaTestContext.bootLikeProperties());
        bean.afterPropertiesSet();
        return bean;
    }

    @Test
    @DisplayName("encja zarzadzana: SELECT * + resultClass hydratuje enum i pozostale pola (niepusty wynik)")
    @SuppressWarnings("unchecked")
    void managedEntityIsHydrated() {
        EntityManagerFactory factory = managedEmf.getObject();
        try (EntityManager em = factory.createEntityManager()) {
            List<TenantRetentionPolicy> rows = em.createNativeQuery(SQL, TenantRetentionPolicy.class)
                    .setParameter("tenantId", tenantId.toString()).getResultList();

            assertThat(rows).hasSize(1);
            TenantRetentionPolicy policy = rows.get(0);
            assertThat(policy.getTenantId()).isEqualTo(tenantId);
            assertThat(policy.getDataCategory()).isEqualTo(RetentionDataCategory.RECORDINGS);
            assertThat(policy.getRetentionMonths()).isEqualTo(12);
            assertThat(policy.isAutoPurgeEnabled()).isTrue();
            assertThat(policy.getCreatedAt()).isNotNull();
        }
    }

    @Test
    @DisplayName("kontrola: ta sama encja POZA jednostka persystencji -> ClassCastException String -> enum (historyczny blad)")
    void unmanagedEntityReproducesTheHistoricalClassCastException() {
        EntityManagerFactory factory = unmanagedEmf.getObject();
        try (EntityManager em = factory.createEntityManager()) {
            assertThatThrownBy(() -> em.createNativeQuery(SQL, TenantRetentionPolicy.class)
                    .setParameter("tenantId", tenantId.toString()).getResultList())
                    .as("Hibernate 6 behaviour for an entity outside the persistence unit is ClassCastException "
                            + "(String -> enum). If this fails with a DIFFERENT exception type or with NO exception, "
                            + "Hibernate's native-query result mapping changed (Hibernate 7?): decide consciously, "
                            + "then update this test, the @EntityScan guard docs and the retention repository Javadoc")
                    .hasRootCauseInstanceOf(ClassCastException.class);
        }
    }
}
