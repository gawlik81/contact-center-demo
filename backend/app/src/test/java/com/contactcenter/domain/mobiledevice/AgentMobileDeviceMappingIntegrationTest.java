package com.contactcenter.domain.mobiledevice;

import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-350: the JPA mapping of {@code agent_mobile_device} matches the Flyway schema ({@code hbm2ddl.auto=validate}, the
 * check {@code ddl-auto: validate} performs at application start; the full {@code @EntityScan} is covered by
 * {@code EntityScanCompletenessIntegrationTest}, which now includes this entity).
 */
@DisplayName("BE-350: mapowanie AgentMobileDevice przechodzi hbm2ddl validate na schemacie Flyway")
class AgentMobileDeviceMappingIntegrationTest {

    @Configuration
    static class NoOpConfig {
    }

    private static HikariDataSource pool;
    private static AnnotationConfigApplicationContext ctx;

    @BeforeAll
    static void start() {
        pool = PostgresTestDatabase.superuserPool(2);
        // throws SchemaManagementException on any column/type mismatch
        ctx = JpaTestContext.create(pool, new Class<?>[]{AgentMobileDevice.class}, new Class<?>[]{NoOpConfig.class},
                null, Map.of("hibernate.hbm2ddl.auto", "validate"));
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        pool.close();
    }

    @Test
    @DisplayName("encja jest zmapowana na schemat bez błędu walidacji")
    void entityValidatesAgainstSchema() {
        EntityManagerFactory emf = ctx.getBean(EntityManagerFactory.class);
        assertThat(emf.getMetamodel().getEntities()).hasSize(1);
        assertThat(emf.getMetamodel().entity(AgentMobileDevice.class).getName()).isEqualTo("AgentMobileDevice");
    }
}
