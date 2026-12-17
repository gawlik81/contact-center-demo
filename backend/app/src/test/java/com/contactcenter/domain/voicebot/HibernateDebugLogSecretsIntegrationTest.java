package com.contactcenter.domain.voicebot;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.contactcenter.infrastructure.logging.HibernateEntityStateLogFilter;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.HibernateLogCapture;
import com.contactcenter.support.RealHibernateFixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-334 on a REAL Hibernate + PostgreSQL: with {@code org.hibernate} at DEBUG/TRACE (also set explicitly on the
 * leaking logger, which is what {@code logging.level.*} / {@code LOGGING_LEVEL_ORG_HIBERNATE} does at runtime) the
 * decrypted voicebot secrets must not reach any appender, while SQL logging stays available.
 */
@DisplayName("BE-334: Hibernate DEBUG/TRACE does not print decrypted entity secrets")
class HibernateDebugLogSecretsIntegrationTest {

    private static final String API_KEY = "sk_PLAINTEXT_API_KEY_334";
    private static final String WEBHOOK_SECRET = "wsec_PLAINTEXT_WEBHOOK_334";
    private static final String ROTATED_KEY = "sk_PLAINTEXT_ROTATED_334";

    private static RealHibernateFixture fx;
    private static TenantVoicebotConfigRepository repository;

    private HibernateLogCapture logs;

    @BeforeAll
    static void start() {
        fx = RealHibernateFixture.start("be334_voicebot_role",
                new Class<?>[]{TenantVoicebotConfigRepository.class,
                        TenantVoicebotConfigRepositoryIntegrationTest.EventCollector.class,
                        TenantVoicebotConfigRepositoryIntegrationTest.ExceptionTranslation.class,
                        TenantVoicebotConfigRepositoryIntegrationTest.InvalidationWiring.class},
                "tenant_voicebot_config");
        repository = fx.bean(TenantVoicebotConfigRepository.class);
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
    void restoreLogging() {
        logs.close();
        TenantContext.clear();
    }

    /** Insert, load and update (dirty check) of a config holding plaintext secrets, all with Hibernate logging on. */
    private void roundTripWithSecrets() {
        UUID tenant = fx.newTenant("BE-334 " + UUID.randomUUID());
        TenantVoicebotConfig config = TenantVoicebotConfig.newFor(tenant);
        config.setAgentId("agent_be334");
        config.setApiKey(API_KEY);
        config.setWebhookSecret(WEBHOOK_SECRET);
        TenantContext.setTenantId(tenant);
        try {
            repository.save(config);
            TenantVoicebotConfig loaded = repository.findByTenantId(tenant).orElseThrow();
            assertThat(loaded.getApiKey()).isEqualTo(API_KEY);
            loaded.setApiKey(ROTATED_KEY);
            repository.save(loaded);
        } finally {
            TenantContext.clear();
        }
    }

    private boolean anyMessageContainsSecret() {
        return logs.anyMessageContains("PLAINTEXT");
    }

    private boolean hasLoggerAtLeast(String loggerName, Level level) {
        return logs.events().stream()
                .anyMatch(e -> e.getLoggerName().equals(loggerName) && e.getLevel().isGreaterOrEqual(level));
    }

    @Test
    @DisplayName("control: WITHOUT the filter org.hibernate=DEBUG leaks the decrypted secrets (the test can detect it)")
    void withoutFilterDebugLeaks() {
        logs.setLevel("org.hibernate", Level.DEBUG);

        roundTripWithSecrets();

        assertThat(anyMessageContainsSecret()).as("control must reproduce the BE-334 leak").isTrue();
        assertThat(logs.events()).filteredOn(e -> e.getFormattedMessage().contains("PLAINTEXT"))
                .extracting(ILoggingEvent::getLoggerName).containsOnly("org.hibernate.orm.core");
    }

    @Test
    @DisplayName("org.hibernate=DEBUG: no plaintext secret in any log line, SQL log still present")
    void debugDoesNotLeakAndKeepsSql() {
        logs.installProductionFilter();
        logs.setLevel("org.hibernate", Level.DEBUG);
        logs.setLevel("org.hibernate.SQL", Level.DEBUG);

        roundTripWithSecrets();

        assertThat(anyMessageContainsSecret()).isFalse();
        assertThat(logs.events()).filteredOn(e -> e.getLoggerName().equals("org.hibernate.SQL"))
                .extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(m -> m.toLowerCase().contains("tenant_voicebot_config"));
    }

    @Test
    @DisplayName("org.hibernate=TRACE (incl. jdbc.bind): no plaintext; bind log present (converter columns are bound as ciphertext)")
    void traceDoesNotLeakAndBindShowsCiphertextOnly() {
        logs.installProductionFilter();
        logs.setLevel("org.hibernate", Level.TRACE);
        logs.setLevel("org.hibernate.orm.jdbc.bind", Level.TRACE);
        logs.setLevel("org.hibernate.SQL", Level.DEBUG);

        roundTripWithSecrets();

        assertThat(anyMessageContainsSecret()).isFalse();
        assertThat(hasLoggerAtLeast("org.hibernate.SQL", Level.DEBUG)).isTrue();
        assertThat(logs.events()).filteredOn(e -> e.getLoggerName().equals("org.hibernate.orm.jdbc.bind"))
                .as("bind parameters are still logged").isNotEmpty();
    }

    @Test
    @DisplayName("override path: the leaking logger set directly to TRACE (what logging.level.* does after the XML is read) stays silent")
    void explicitLevelOverrideCannotReEnableTheOutput() {
        logs.installProductionFilter();
        logs.setLevel("org.hibernate", Level.INFO);
        logs.setLevel("org.hibernate.orm.core", Level.TRACE);

        roundTripWithSecrets();

        assertThat(anyMessageContainsSecret()).isFalse();
        assertThat(logs.events()).filteredOn(e -> e.getLoggerName().startsWith("org.hibernate.orm.core"))
                .as("nothing below INFO from the protected logger").isEmpty();
    }

    @Test
    @DisplayName("WARN and ERROR from the protected logger still pass")
    void warningsFromProtectedLoggerAreKept() {
        logs.installProductionFilter();
        org.slf4j.LoggerFactory.getLogger("org.hibernate.orm.core").warn("BE-334 sentinel warning");

        assertThat(logs.events()).extracting(ILoggingEvent::getFormattedMessage).contains("BE-334 sentinel warning");
    }

    @Test
    @DisplayName("production wiring: logback-spring.xml loaded through Joran registers a working filter")
    void productionXmlRegistersTheFilter() {
        HibernateEntityStateLogFilter fromXml = logs.productionFilterFromXml();
        ch.qos.logback.classic.Logger core = new ch.qos.logback.classic.LoggerContext().getLogger("org.hibernate.orm.core");

        assertThat(fromXml.decide(null, core, Level.DEBUG, "x", null, null)).isEqualTo(ch.qos.logback.core.spi.FilterReply.DENY);
        assertThat(fromXml.decide(null, core, Level.WARN, "x", null, null)).isEqualTo(ch.qos.logback.core.spi.FilterReply.NEUTRAL);
    }
}
