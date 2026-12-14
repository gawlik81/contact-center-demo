package com.contactcenter.support;

import com.contactcenter.infrastructure.json.JsonMappers;
import tools.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Per-test-class fixture: real Hibernate (entity set of the production {@code @EntityScan}, converters built through
 * Spring) + Testcontainers Postgres + Flyway, with the repositories under test running as a restricted role
 * (RLS enforced) - or as superuser via {@link #startAsSuperuser}. Tenants created through {@link #newTenant} and
 * their rows in the given tables are removed on {@link #close()}, because the container is shared inside the JVM.
 *
 * <p>Usage: {@code fx = RealHibernateFixture.start("role", new Class<?>[]{XRepository.class}, "table_a", "table_b")}
 * in {@code @BeforeAll}, {@code fx.close()} in {@code @AfterAll}. Purge tables are listed child-first.
 */
public final class RealHibernateFixture {

    private final HikariDataSource superPool;
    private final HikariDataSource appPool;
    private final JdbcTemplate seed;
    private final AnnotationConfigApplicationContext ctx;
    private final String[] purgeTables;
    private final List<UUID> tenants = new ArrayList<>();

    private RealHibernateFixture(String role, boolean superuser, Class<?>[] beans, String[] purgeTables) {
        this.purgeTables = purgeTables;
        HikariDataSource superuserPool = PostgresTestDatabase.superuserPool(2);
        HikariDataSource restrictedPool = null;
        try {
            seed = new JdbcTemplate(superuserPool);
            if (!superuser) {
                restrictedPool = PostgresTestDatabase.pool(role,
                        PostgresTestDatabase.createRestrictedLoginRole(seed, role), 4);
            }
            HikariDataSource dataSource = superuser ? superuserPool : restrictedPool;
            JdbcTemplate appJdbc = new JdbcTemplate(dataSource);
            ctx = JpaTestContext.create(dataSource, ProductionEntityScan.managedEntities(), beans, c -> {
                c.getBeanFactory().registerSingleton("jdbcTemplate", appJdbc);
                c.getBeanFactory().registerSingleton("objectMapper", JsonMappers.legacy());
            }, JpaTestContext.bootLikeProperties());
        } catch (RuntimeException | Error e) {
            // @BeforeAll failed: @AfterAll does not run for a half-built fixture, so do not leak the pools
            if (restrictedPool != null) {
                restrictedPool.close();
            }
            superuserPool.close();
            throw e;
        }
        this.superPool = superuserPool;
        this.appPool = restrictedPool;
    }

    /** Repositories run as a restricted login role (member of {@code app_user}, no BYPASSRLS). */
    public static RealHibernateFixture start(String role, Class<?>[] beans, String... purgeTables) {
        return new RealHibernateFixture(role, false, beans, purgeTables);
    }

    /** Repositories run as the container superuser (RLS bypassed). */
    public static RealHibernateFixture startAsSuperuser(Class<?>[] beans, String... purgeTables) {
        return new RealHibernateFixture(null, true, beans, purgeTables);
    }

    /** Superuser JDBC for seeding and assertions. */
    public JdbcTemplate seed() {
        return seed;
    }

    public AnnotationConfigApplicationContext context() {
        return ctx;
    }

    public <T> T bean(Class<T> type) {
        return ctx.getBean(type);
    }

    /** Inserts a tenant that is removed (with its rows in the purge tables) on {@link #close()}. */
    public UUID newTenant(String name) {
        UUID id = PostgresTestDatabase.insertTenant(seed, name + " " + UUID.randomUUID());
        tenants.add(id);
        return id;
    }

    public void close() {
        List<RuntimeException> errors = new ArrayList<>();
        try {
            // per tenant: a failing DELETE must not leave the remaining tenants behind
            for (UUID tenant : tenants) {
                try {
                    for (String table : purgeTables) {
                        seed.update("DELETE FROM " + table + " WHERE tenant_id = ?", tenant);
                    }
                    seed.update("DELETE FROM tenant WHERE tenant_id = ?", tenant);
                } catch (RuntimeException e) {
                    errors.add(e);
                }
            }
        } finally {
            JpaTestContext.close(ctx);
            if (appPool != null) {
                appPool.close();
            }
            superPool.close();
        }
        if (!errors.isEmpty()) {
            IllegalStateException failure = new IllegalStateException(
                    "Fixture cleanup failed for " + errors.size() + " of " + tenants.size() + " tenants");
            errors.forEach(failure::addSuppressed);
            throw failure;
        }
    }
}
