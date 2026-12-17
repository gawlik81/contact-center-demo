package com.contactcenter.infrastructure.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.contactcenter.domain.user.AppUser;
import com.contactcenter.support.HibernateLogCapture;
import com.contactcenter.support.RealHibernateFixture;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-334: plain (non-converter) secret columns of {@link AppUser} - {@code password_hash} and {@code mfa_secret} -
 * appear in Hibernate's entity dump too; the filter must hide them. Fixture values only.
 */
@DisplayName("BE-334: AppUser secrets in Hibernate DEBUG entity dump")
class HibernateDebugLogAppUserSecretsIntegrationTest {

    private static final String HASH = "$2a$12$FIXTURE_PASSWORD_HASH_FOR_BE334_TEST_ONLY_0123456789abcde".substring(0, 60);
    private static final String MFA = "FIXTUREMFASECRETBASE32BE334TEST"; // 31 chars, fits length 32

    @org.springframework.context.annotation.Configuration
    static class NoOpConfig {
    }

    private static RealHibernateFixture fx;
    private static UUID userId;
    private HibernateLogCapture logs;

    @BeforeAll
    static void start() {
        fx = RealHibernateFixture.startAsSuperuser(new Class<?>[]{NoOpConfig.class}, "app_user");
        UUID tenant = fx.newTenant("BE-334 appuser");
        userId = UUID.randomUUID();
        fx.seed().update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash, mfa_secret) "
                + "VALUES (?, ?, 'AGENT', ?, ?, ?)", userId, tenant, "be334-" + userId + "@test.local", HASH, MFA);
    }

    @AfterAll
    static void stop() {
        fx.close();
    }

    @BeforeEach
    void startCapture() {
        logs = new HibernateLogCapture();
    }

    @AfterEach
    void restore() {
        logs.close();
    }

    /** Loads the user and dirties it so the flush prints the entity state. */
    private void loadAndUpdateUser() {
        EntityManager em = SharedEntityManagerCreator.createSharedEntityManager(fx.bean(EntityManagerFactory.class));
        new TransactionTemplate(fx.bean(PlatformTransactionManager.class)).executeWithoutResult(status -> {
            AppUser user = em.find(AppUser.class, userId);
            user.setFirstName("Fixture-" + UUID.randomUUID());
            em.flush();
        });
    }

    @Test
    @DisplayName("control: without the filter the entity dump contains passwordHash and mfaSecret")
    void withoutFilterLeaks() {
        logs.setLevel("org.hibernate", Level.DEBUG);

        loadAndUpdateUser();

        assertThat(logs.anyMessageContains(MFA)).as("control must reproduce the leak").isTrue();
        assertThat(logs.anyMessageContains(HASH)).isTrue();
    }

    @Test
    @DisplayName("with the production filter (from logback-spring.xml) neither value is logged by org.hibernate DEBUG")
    void withFilterDoesNotLeak() {
        logs.installProductionFilter();
        logs.setLevel("org.hibernate", Level.DEBUG);
        logs.setLevel("org.hibernate.SQL", Level.DEBUG);

        loadAndUpdateUser();

        assertThat(logs.events()).filteredOn(e -> e.getLoggerName().startsWith("org.hibernate.orm.core"))
                .extracting(ILoggingEvent::getFormattedMessage)
                .noneMatch(m -> m.contains(MFA) || m.contains(HASH));
        assertThat(logs.events()).anyMatch(e -> e.getLoggerName().equals("org.hibernate.SQL"));
    }

    @Test
    @DisplayName("KNOWN LIMITATION: with jdbc.bind at TRACE the plain-column mfa_secret is visible (separate ticket: encrypt mfa_secret)")
    void knownLimitationBindTraceShowsPlainColumnMfaSecret() {
        logs.installProductionFilter();
        logs.setLevel("org.hibernate.orm.jdbc.bind", Level.TRACE);

        loadAndUpdateUser();

        assertThat(logs.events()).filteredOn(e -> e.getLoggerName().equals("org.hibernate.orm.jdbc.bind"))
                .extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(m -> m.contains(MFA));
    }
}
