package com.contactcenter.domain.voicebot;

import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * BE-319/BE-320: the entities must pass Hibernate {@code ddl-auto: validate} against the schema produced by the real
 * Flyway chain (V156 {@code tenant.ai_agents_enabled}, V157 {@code tenant_voicebot_config}) - the application refuses to
 * start otherwise. The shared test harness uses {@code hbm2ddl.auto=none}, so this test switches validation on.
 */
@DisplayName("BE-319/BE-320: encje przechodzą hibernate.hbm2ddl.auto=validate na schemacie z Flyway (V156, V157)")
class TenantVoicebotConfigSchemaValidationIntegrationTest {

    @org.springframework.context.annotation.Configuration
    static class Empty {
    }

    @Test
    @DisplayName("TenantVoicebotConfig i Tenant: walidacja schematu bez wyjątku")
    void entitiesMatchSchema() {
        try (HikariDataSource dataSource = PostgresTestDatabase.superuserPool(2)) {
            Map<String, Object> props = new HashMap<>(JpaTestContext.bootLikeProperties());
            props.put("hibernate.hbm2ddl.auto", "validate");

            assertThatCode(() -> {
                AnnotationConfigApplicationContext ctx = JpaTestContext.create(dataSource,
                        new Class<?>[]{TenantVoicebotConfig.class, Tenant.class}, new Class<?>[]{Empty.class}, null, props);
                JpaTestContext.close(ctx);
            }).doesNotThrowAnyException();
        }
    }
}
