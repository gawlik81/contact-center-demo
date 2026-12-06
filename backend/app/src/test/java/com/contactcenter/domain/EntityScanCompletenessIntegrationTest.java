package com.contactcenter.domain;

import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.contactcenter.support.ProductionEntityScan;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.metamodel.EntityType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-278: the FULL entity set of the production {@code @EntityScan} is built into ONE persistence unit and validated
 * against the Flyway schema ({@code hibernate.hbm2ddl.auto=validate}) on Testcontainers Postgres. Fails on any
 * entity/table mismatch, duplicate entity name ({@code DuplicateMappingException}), clashing table or
 * {@code @IdClass} problem - the checks that {@code ddl-auto: validate} performs at application start. Hibernate 7
 * tightens schema validation, so this is also an upgrade guard.
 */
@DisplayName("BE-278: pelny zestaw @EntityScan buduje jedna jednostke persystencji i przechodzi hbm2ddl validate")
class EntityScanCompletenessIntegrationTest {

    @Test
    @DisplayName("EntityManagerFactory z calego @EntityScan + hbm2ddl=validate na schemacie Flyway")
    void fullEntitySetValidatesAgainstFlywaySchema() {
        Class<?>[] entities = ProductionEntityScan.managedEntities();
        HikariDataSource pool = PostgresTestDatabase.superuserPool(2);
        LocalContainerEntityManagerFactoryBean emfBean = new LocalContainerEntityManagerFactoryBean();
        try {
            emfBean.setDataSource(pool);
            emfBean.setManagedTypes(PersistenceManagedTypes.of(
                    Arrays.stream(entities).map(Class::getName).toArray(String[]::new)));
            emfBean.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            emfBean.setPersistenceUnitName("be278-validate");
            Map<String, Object> props = new HashMap<>(JpaTestContext.bootLikeProperties());
            props.put("hibernate.hbm2ddl.auto", "validate");
            emfBean.setJpaPropertyMap(props);

            // throws SchemaManagementException / DuplicateMappingException on any mismatch
            emfBean.afterPropertiesSet();

            EntityManagerFactory emf = emfBean.getObject();
            Set<Class<?>> mapped = emf.getMetamodel().getEntities().stream()
                    .map(EntityType::getJavaType).collect(Collectors.toSet());
            assertThat(mapped).containsExactlyInAnyOrder(entities);
        } finally {
            emfBean.destroy();
            pool.close();
        }
    }
}
