package com.contactcenter.infrastructure.config;

import com.contactcenter.support.JpaTestContext;
import com.contactcenter.infrastructure.persistence.converter.MfaSecretConverter;
import com.contactcenter.app.ContactCenterApplication;
import com.contactcenter.domain.user.AppUser;
import com.contactcenter.domain.user.AppUser.UserRole;
import com.contactcenter.domain.websocket.WebSocketEvent;
import com.contactcenter.domain.websocket.WebSocketEventBroadcaster;
import com.contactcenter.infrastructure.cache.PubSubListenerContainer;
import com.contactcenter.infrastructure.metrics.PrometheusScrapeServer;
import io.micrometer.core.instrument.MeterRegistry;
import com.contactcenter.infrastructure.websocket.WebSocketFanoutEnvelope;
import com.contactcenter.infrastructure.websocket.WebSocketFanoutHealthIndicator;
import com.contactcenter.infrastructure.websocket.WebSocketFanoutPublisher;
import com.contactcenter.infrastructure.websocket.WebSocketFanoutSubscriber;
import com.contactcenter.security.JwtService;
import com.contactcenter.support.ClickHouseTestContainer;
import com.contactcenter.support.PostgresTestDatabase;
import com.contactcenter.support.RabbitMqTestContainer;
import com.contactcenter.support.RedisTestContainer;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.util.AopTestUtils;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.boot.amqp.autoconfigure.SimpleRabbitListenerContainerFactoryConfigurer;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.Advised;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.ReflectionUtils;

import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.messaging.converter.StringMessageConverter;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-227: proof that the WHOLE application context starts - replaces the dead {@code ContactCenterApplicationIT}
 * (it excluded DataSource/JPA and failed on {@code entityManagerFactory}; its {@code *IT} name was not picked up by
 * surefire either, so the failure was never noticed).
 *
 * <p>Profile {@code prod} (closest to production; {@code dev} adds only seed migrations and defaults). Every variable
 * that {@code application-prod.yml} requires from the environment is supplied through {@link DynamicPropertySource}:
 * <ul>
 *   <li>PostgreSQL - the JVM-wide singleton from {@link PostgresTestDatabase} (full Flyway chain already applied;
 *       the application's own Flyway then validates it), no extra container;</li>
 *   <li>Redis and RabbitMQ - real shared containers ({@link RedisTestContainer}, {@link RabbitMqTestContainer});</li>
 *   <li>ClickHouse (prod {@code etl.dw.type=clickhouse}) - real shared container ({@link ClickHouseTestContainer}),
 *       needed because {@code /actuator/health} probes every DataSource;</li>
 *   <li>S3/MinIO and Twilio - lazily connecting SDK clients configured with fake endpoint/credentials.</li>
 * </ul>
 *
 * <p>Scheduling: the {@link TaskScheduler} is a Mockito mock, so no real job ever fires during the test, while
 * {@code ScheduledAnnotationBeanPostProcessor} still registers every {@code @Scheduled} method against it - the test
 * counts those registrations and checks that the beans carry the ShedLock advisor. Consequence: the production
 * {@code AsyncConfig#taskScheduler} bean (pool of 4, also used by IVR and {@code AgentPresenceSweeper}) is replaced by
 * the mock and is therefore NOT verified here, and the sweeper's startup pass never runs.
 *
 * <p>Database role: the application connects as a restricted role (no superuser, no BYPASSRLS, member of
 * {@code app_user}); Flyway migrates as the owner. The shared database may contain a SUPER_ADMIN created by this
 * test ({@code SuperAdminBootstrapRunner}) - other tests must not assume there is none (see
 * {@link PostgresTestDatabase}). Tagged {@code startup}: skip locally with {@code -DexcludedGroups=startup}.
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(classes = ContactCenterApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("prod")
@Tag("startup")
@DisplayName("Start pełnego kontekstu Springa na profilu prod (BE-227)")
class FullApplicationContextStartupTest {

    private static final String APP_ROLE = "cc_be227_app";
    private static final String APP_ROLE_PASSWORD;

    static {
        try (HikariDataSource superuser = PostgresTestDatabase.superuserPool(1)) {
            APP_ROLE_PASSWORD = PostgresTestDatabase.createRestrictedLoginRole(new JdbcTemplate(superuser), APP_ROLE);
        }
    }

    /** BE-385: prod refuses the repository key pair, so this context runs on its own generated pair. */
    private static final com.contactcenter.support.JwtTestKeys JWT_KEYS = com.contactcenter.support.JwtTestKeys.generate();

    @DynamicPropertySource
    static void externalDependencies(DynamicPropertyRegistry registry) {
        registry.add("jwt.public-key-value", JWT_KEYS::publicPem);
        registry.add("jwt.private-key-value", JWT_KEYS::privatePem);

        registry.add("spring.datasource.url", PostgresTestDatabase::jdbcUrl);
        // The application connects like in production: as a role WITHOUT superuser/BYPASSRLS (member of app_user),
        // so RLS and the GRANTs on shedlock (V149) are really exercised. Flyway migrates as the owner (cc_test).
        registry.add("spring.datasource.username", () -> APP_ROLE);
        registry.add("spring.datasource.password", () -> APP_ROLE_PASSWORD);
        registry.add("spring.flyway.user", () -> "cc_test");
        registry.add("spring.flyway.password", () -> "cc_test");
        // the context is cached for the whole test JVM - keep its footprint on the shared PostgreSQL small
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "5");
        registry.add("spring.datasource.hikari.minimum-idle", () -> "1");
        registry.add("spring.datasource.clickhouse.url", ClickHouseTestContainer::jdbcUrl);

        registry.add("spring.data.redis.host", RedisTestContainer::host);
        registry.add("spring.data.redis.port", RedisTestContainer::port);
        registry.add("spring.data.redis.password", () -> "");

        registry.add("spring.rabbitmq.host", RabbitMqTestContainer::host);
        registry.add("spring.rabbitmq.port", RabbitMqTestContainer::amqpPort);
        registry.add("spring.rabbitmq.username", RabbitMqTestContainer::username);
        registry.add("spring.rabbitmq.password", RabbitMqTestContainer::password);

        // MinIO/S3: the client is lazy, nothing is contacted at startup
        registry.add("s3.endpoint", () -> "http://localhost:1");
        // Twilio: fake credentials, the SDK does not call out at startup
        registry.add("twilio.account-sid", () -> "AC00000000000000000000000000000000");
        registry.add("twilio.auth-token", () -> "00000000000000000000000000000000");
        registry.add("twilio.phone-number", () -> "+48000000000");
        registry.add("twilio.api-key-sid", () -> "SK00000000000000000000000000000000");
        registry.add("twilio.api-key-secret", () -> "fake-secret");
        registry.add("twilio.twiml-app-sid", () -> "AP00000000000000000000000000000000");

        // SuperAdminBootstrapRunner refuses to start outside dev without these
        registry.add("super-admin.email", () -> "be227-startup-test@example.invalid");
        registry.add("super-admin.password", () -> "Be227-startup-Test-Pa55word!");

        // BE-242/BE-249: prod REQUIRES the HMAC secret of the cc:ws:* channels (>= 32 bytes) and an explicit
        // WEBSOCKET_SESSION_ENV; the context must start with exactly these two supplied
        registry.add("websocket.hmac.secret", () -> "startup-test-hmac-secret-0123456789abcdef");
        registry.add("websocket.session.control.environment", () -> "startup-test");

        // BE-183: metrics-only listener on a free port, fast backlog sampling
        registry.add("metrics.scrape.port", () -> "0");
        registry.add("metrics.sample-interval", () -> "500ms");

        // prod writes the log to /var/log/... - keep the test hermetic
        registry.add("logging.file.name", () -> "target/full-context-startup-test.log");

        seedPlaintextMfaSecret();
    }

    /** BE-375: a plaintext TOTP seed present BEFORE the context starts; only the startup backfill can encrypt it. */
    private static final UUID LEGACY_MFA_USER = UUID.randomUUID();
    private static final String LEGACY_MFA_SEED = "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP";

    private static void seedPlaintextMfaSecret() {
        try (HikariDataSource superuser = PostgresTestDatabase.superuserPool(1)) {
            JdbcTemplate jdbc = new JdbcTemplate(superuser);
            jdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash, mfa_secret) "
                            + "VALUES (?, ?, 'AGENT', ?, ?, ?)", LEGACY_MFA_USER,
                    PostgresTestDatabase.insertTenant(jdbc, "BE-375 startup " + LEGACY_MFA_USER),
                    LEGACY_MFA_USER + "@test.local", "h".repeat(60), LEGACY_MFA_SEED);
        }
    }

    /** Scheduler stub: jobs are registered but never executed. */
    @MockitoBean(name = "taskScheduler")
    private TaskScheduler taskScheduler;

    @Autowired
    private ApplicationContext context;
    @Autowired
    private Environment environment;
    @Autowired
    private LockProvider lockProvider;
    @Autowired
    private LockingTaskExecutor lockingTaskExecutor;
    @Autowired
    private Flyway flyway;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private RlsValidationService rlsValidationService;
    @Autowired
    private ScheduledAnnotationBeanPostProcessor scheduledPostProcessor;
    @Autowired
    private TestRestTemplate rest;

    @Test
    @DisplayName("kontekst startuje na profilu prod, a zewnętrzne zależności są prawdziwymi kontenerami")
    void contextStartsOnProdProfile() {
        assertThat(environment.getActiveProfiles()).containsExactly("prod");
        assertThat(environment.getProperty("etl.dw.type")).isEqualTo("clickhouse");
        // BE-375: the context runs on a configured key, not on the public default that prod refuses
        assertThat(environment.getProperty("app.encryption.secret")).isEqualTo(JpaTestContext.TEST_ENCRYPTION_SECRET);
        assertThat(context.containsBean("clickhouseDataSource")).isTrue();
        // BE-390: ClickHouse has its own small Hikari pool; the Postgres pool stays the only primary DataSource
        assertThat(context.getBean("clickhouseDataSource")).isInstanceOfSatisfying(HikariDataSource.class,
                ch -> assertThat(ch.getPoolName()).isEqualTo("clickhouse-dw"));
        assertThat(context.getBean(javax.sql.DataSource.class)).isSameAs(context.getBean("dataSource"));
        assertThat(context.containsBean("entityManagerFactory")).isTrue();
    }

    @Test
    @DisplayName("BE-375: start aplikacji szyfruje jawne ziarno TOTP (rola bez BYPASSRLS)")
    void startupEncryptsPlaintextMfaSecret() {
        try (HikariDataSource superuser = PostgresTestDatabase.superuserPool(1)) {
            String stored = new JdbcTemplate(superuser).queryForObject(
                    "SELECT mfa_secret FROM app_user WHERE user_id = ?", String.class, LEGACY_MFA_USER);
            assertThat(context.getBean(MfaSecretConverter.class).reveal(stored))
                    .isEqualTo(LEGACY_MFA_SEED).isNotEqualTo(stored);
        }
    }

    @Test
    @DisplayName("BE-344: recoverer i error handler bez treści komunikatów są faktycznie podpięte do listenerów")
    void rabbitListenersUseMetadataOnlyFailureHandling() {
        // Boot applies each only when it is the single bean of its type; otherwise the body-logging defaults return
        Object configurer = context.getBean(SimpleRabbitListenerContainerFactoryConfigurer.class);
        assertThat(ReflectionTestUtils.getField(configurer, "messageRecoverer"))
                .isSameAs(context.getBean("metadataOnlyMessageRecoverer"));
        assertThat(context.getBean(RabbitListenerEndpointRegistry.class).getListenerContainers())
                .isNotEmpty()
                .allSatisfy(container -> assertThat(ReflectionTestUtils.getField(container, "errorHandler")
                        .getClass().getName()).startsWith(RabbitListenerFailureConfig.class.getName()));
    }

    @Test
    @DisplayName("LockProvider to MeteredLockProvider (BE-228) opakowujący JdbcTemplateLockProvider, a LockingTaskExecutor jest dostępny")
    void lockProviderIsMeteredJdbcTemplateLockProvider() {
        assertThat(lockProvider).isInstanceOf(com.contactcenter.infrastructure.lock.MeteredLockProvider.class);
        assertThat(((com.contactcenter.infrastructure.lock.MeteredLockProvider) lockProvider).delegate())
                .isInstanceOf(JdbcTemplateLockProvider.class);
        assertThat(lockingTaskExecutor).isNotNull();
    }

    @Test
    @DisplayName("każdy bean z @SchedulerLock jest proxy CGLIB z advisorem ShedLock")
    void jobBeansWithSchedulerLockAreShedLockProxies() {
        List<String> notProxied = new ArrayList<>();
        List<String> inspected = new ArrayList<>();
        for (Map.Entry<String, Object> e : context.getBeansOfType(Object.class).entrySet()) {
            Object bean = e.getValue();
            Class<?> target = AopUtils.getTargetClass(bean);
            if (!hasSchedulerLockMethod(target)) {
                continue;
            }
            inspected.add(target.getSimpleName());
            boolean hasAdvisor = AopUtils.isAopProxy(bean) && bean instanceof Advised advised
                    && java.util.Arrays.stream(advised.getAdvisors())
                    .anyMatch(a -> a.getClass().getName().startsWith("net.javacrumbs.shedlock"));
            if (!hasAdvisor) {
                notProxied.add(target.getSimpleName());
            }
        }
        assertThat(notProxied).as("beany z @SchedulerLock bez advisora ShedLock").isEmpty();
        // Exact list for the prod profile with default env: 5 of these beans are env-gated and ON by default
        // (dialer.enabled: DialerCallbackHandlerImpl/ScheduledCallbackExecutor/OrphanedDialingReaper, agent.presence.enabled:
        // AgentPresenceSweeper, agent.breaks.activator.enabled: AgentBreakActivator). Adding/removing a job
        // bean (or switching a gate off by default) must be a conscious edit here.
        assertThat(inspected).as("beany jobów z @SchedulerLock").containsExactlyInAnyOrder(
                "AgentBreakActivator", "AgentPresenceSweeper", "CampaignArchiveJob", "CampaignWindowActivator",
                "ContactAssignmentMonitor", "DialerCallbackHandlerImpl", "EtlSyncServiceImpl",
                "IdempotencyKeyPurgeJob", "MobileAfterContactReturnJob", "MobileDeviceRetentionJob", "OrphanedDialingReaper", "PartitionMaintenanceJob", "PartitionReclaimJob", "PendingAttachmentSweepJob",
                "RecordingRetentionJob", "RefreshTokenCleanupJob", "RetentionEvaluationJob",
                "ScheduledCallbackExecutor", "ShedLockOrphanCleanupJob", "SocialIntegrationServiceImpl", "SupervisorMetricsService",
                "WaitTimeEstimationServiceImpl");
    }

    @Test
    @DisplayName("wywołanie joba przez proxy faktycznie bierze blokadę w tabeli shedlock (wiersz powstaje TYM wywołaniem)")
    void invokingJobThroughProxyAcquiresLockRow() throws Exception {
        // the job class is package-private, so it is resolved by name
        Class<?> jobClass = Class.forName("com.contactcenter.domain.user.RefreshTokenCleanupJob");
        Object job = context.getBean(jobClass);
        assertThat(AopUtils.isAopProxy(job)).isTrue();
        Method run = ReflectionUtils.findMethod(jobClass, "run");
        assertThat(run).isNotNull();
        ReflectionUtils.makeAccessible(run);

        // shedlock stores UTC timestamps (usingDbTime), hence AT TIME ZONE below. Locks outlive tests by design: remove any previous row, so the assertion proves THIS invocation
        try (HikariDataSource superuser = PostgresTestDatabase.superuserPool(1)) {
            JdbcTemplate owner = new JdbcTemplate(superuser);
            owner.update("DELETE FROM shedlock WHERE name = 'RefreshTokenCleanupJob_run'");
            java.sql.Timestamp before = owner.queryForObject("SELECT clock_timestamp() AT TIME ZONE 'UTC'", java.sql.Timestamp.class);

            run.invoke(job); // executed over the restricted application role

            Map<String, Object> row = owner.queryForMap(
                    "SELECT locked_at, lock_until FROM shedlock WHERE name = 'RefreshTokenCleanupJob_run'");
            assertThat((java.sql.Timestamp) row.get("locked_at")).isAfterOrEqualTo(before);
            assertThat((java.sql.Timestamp) row.get("lock_until"))
                    .isAfterOrEqualTo((java.sql.Timestamp) row.get("locked_at"));
        }
    }

    @Test
    @DisplayName("aplikacja łączy się rolą bez superusera i bez BYPASSRLS")
    void applicationRunsAsRestrictedRole() {
        assertThat(jdbcTemplate.queryForObject("SELECT current_user", String.class)).isEqualTo(APP_ROLE);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT rolsuper OR rolbypassrls FROM pg_roles WHERE rolname = current_user", Boolean.class))
                .isFalse();
    }

    @Test
    @DisplayName("wszystkie metody @Scheduled zarejestrowały się w schedulerze (zamockowanym, więc żaden job nie ruszył)")
    void scheduledMethodsAreRegisteredButNotExecuted() {
        // Exact: 31 @Scheduled methods in the code base (EtlSyncServiceImpl 5, the other 26 beans 1 each, incl. the
        // per-instance plugin runtime reconciliation of BE-178, the WS session sweep of BE-233 and
        // ShedLockOrphanCleanupJob of BE-228, IdempotencyKeyPurgeJob of BE-391, MobileDeviceRetentionJob of BE-350, MobileAfterContactReturnJob of BE-359; all
        // env gates - dialer/email/agent-presence/agent-breaks - are ON by default, also on prod). Beyond the
        // constant, every @Scheduled method found on the beans of the context must have been registered.
        int annotated = 0;
        for (Object bean : context.getBeansOfType(Object.class).values()) {
            int[] n = {0};
            ReflectionUtils.doWithMethods(AopUtils.getTargetClass(bean), m -> n[0]++,
                    m -> m.isAnnotationPresent(org.springframework.scheduling.annotation.Scheduled.class));
            annotated += n[0];
        }
        assertThat(annotated).as("metody @Scheduled na beanach kontekstu").isEqualTo(31);
        assertThat(scheduledPostProcessor.getScheduledTasks()).hasSize(31);
    }

    @Test
    @DisplayName("Flyway jest na najnowszej migracji z classpath i nie ma oczekujących ani nieudanych")
    void flywayIsOnLatestVersion() {
        MigrationVersion latest = flyway.info().all()[flyway.info().all().length - 1].getVersion();
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(flyway.info().current().getVersion()).isEqualTo(latest);
        assertThat(latest.getMajorAsString()).isNotBlank();
        Integer failed = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE success = false", Integer.class);
        assertThat(failed).isZero();
    }

    @Test
    @DisplayName("walidacja RLS: brak naruszeń pokrycia komend na tabelach klasy TENANT")
    void rlsValidationReportsNoViolations() {
        List<String> tables = rlsValidationService.findTenantClassTables();
        assertThat(tables).isNotEmpty();
        assertThat(rlsValidationService.findCommandCoverageViolations(tables)).isEmpty();
        // the ApplicationReadyEvent listener must not throw either
        rlsValidationService.validateRlsPolicies();
    }

    @Test
    @DisplayName("BE-350: terminator sesji wstrzykiwany do serwisów to dekorator unieważniający urządzenia mobilne; AuthService ma hak martwej rodziny")
    void sessionTerminatorIsTheDeviceRevokingDecorator() {
        Object terminator = context.getBean(com.contactcenter.domain.websocket.WebSocketSessionTerminator.class);
        assertThat(AopUtils.getTargetClass(terminator).getSimpleName()).isEqualTo("MobileDeviceRevokingSessionTerminator");
        assertThat(context.getBeansOfType(com.contactcenter.domain.websocket.WebSocketSessionTerminator.class))
                .hasSize(2);
        Object auth = context.getBean(com.contactcenter.domain.user.AuthService.class);
        assertThat(ReflectionTestUtils.getField((Object) AopTestUtils.getUltimateTargetObject(auth), "mobileDeviceRevoker"))
                .isNotNull();
    }

    @Test
    @DisplayName("/actuator/health zwraca UP (db, redis, rabbit)")
    void actuatorHealthIsUp() {
        ResponseEntity<String> response = rest.getForEntity("/actuator/health", String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
    }

    @Autowired
    private PrometheusScrapeServer scrapeServer;
    @Autowired
    private MeterRegistry meterRegistry;

    @Test
    @DisplayName("BE-183: /actuator/prometheus - na porcie aplikacji anonim 401, port metryk obsluguje tylko scrape")
    void prometheusEndpointIsNotPublicOnTheApplicationPort() {
        assertThat(rest.getForEntity("/actuator/prometheus", String.class).getStatusCode().value()).isEqualTo(401);

        String scrapeBase = "http://127.0.0.1:" + scrapeServer.boundPort();
        ResponseEntity<String> scrape = rest.getForEntity(scrapeBase + "/actuator/prometheus", String.class);
        assertThat(scrape.getStatusCode().value()).isEqualTo(200);
        assertThat(rest.getForEntity(scrapeBase + "/actuator/env", String.class).getStatusCode().value())
                .isEqualTo(404);
        assertThat(rest.getForEntity(scrapeBase + "/actuator/prometheus/x", String.class).getStatusCode().value())
                .isEqualTo(404);
    }

    @Test
    @DisplayName("BE-183: metryki pojemnosci sa w scrape, bez tagow tenantId/agentId")
    void capacityMetricsAreExposedWithoutTenantTags() {
        // one HTTP request, so that http.server.requests exists
        rest.getForEntity("/actuator/health", String.class);
        String url = "http://127.0.0.1:" + scrapeServer.boundPort() + "/actuator/prometheus";
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(rest.getForObject(url, String.class))
                        .contains("ws_sessions_active", "ws_sessions_registered_total",
                                "executor_queued_tasks{", "executor_queue_remaining_tasks{",
                                "name=\"applicationTaskExecutor\"", "executor_active_threads",
                                "cc_scheduler_overdue_seconds",
                                "hikaricp_connections_active", "hikaricp_connections_pending",
                                "hikaricp_connections_timeout_total",
                                "cc_rabbitmq_queue_messages{", "queue=\"cc.queue.contact-routing\"",
                                "queue=\"cc.queue.ws-relay-calls\"", "cc_rabbitmq_queue_consumers",
                                "cc_ivr_redis_keys{", "scheduler_lock_skipped_total", "voicebot_slots_active",
                                "http_server_requests_seconds_bucket", "jvm_memory_max_bytes")
                        .doesNotContain("cc_rabbitmq_queue_messages{application=\"contact-center\",queue=\"spring.gen")
                        .containsPattern("cc_rabbitmq_queue_messages\\{[^}]*contact-routing\"} \\d")
                        .containsPattern("cc_ivr_redis_keys\\{[^}]*type=\"session\"} \\d"));
        assertThat(meterRegistry.getMeters())
                .flatExtracting(meter -> meter.getId().getTags())
                .extracting(tag -> tag.getKey().toLowerCase().replace("_", ""))
                .doesNotContain("tenantid", "agentid", "tenant", "agent", "userid");
    }

    @Autowired
    private JwtService jwtService;
    @Autowired
    private WebSocketEventBroadcaster broadcaster;
    @Autowired
    private SimpleBrokerMessageHandler brokerHandler;
    @Autowired
    private WebSocketFanoutHealthIndicator fanoutHealth;
    @LocalServerPort
    private int serverPort;

    @Test
    @DisplayName("BE-178: synchronizacja runtime wtyczek w pelnym kontekscie - beany i subskrypcja Redis kanalu plugin-sync")
    void pluginRuntimeSyncWorksInFullContext() {
        assertThat(context.getBean(com.contactcenter.domain.plugin.runtime.PluginRuntimeSync.class)).isNotNull();
        com.contactcenter.domain.plugin.runtime.PluginSyncBus bus =
                context.getBean(com.contactcenter.domain.plugin.runtime.PluginSyncBus.class);
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(30)).until(bus::isListening);
        // the bus holds the dedicated container, not the shared one used by the cache-invalidation bus
        assertThat(org.springframework.test.util.ReflectionTestUtils.getField(bus, "container"))
                .isSameAs(context.getBean("pluginSyncListenerContainer"));
    }

    @Autowired
    private com.contactcenter.infrastructure.websocket.WebSocketChannelSigner hmacSigner;

    @Test
    @DisplayName("BE-242/BE-249: na prod HMAC kanalow cc:ws:* jest wymagany i aktywny, a TenantStatusGate/TokenRevocationService sa w kontekscie")
    void webSocketHmacIsRequiredAndActiveOnProd() {
        assertThat(environment.getProperty("websocket.hmac.required", Boolean.class)).isTrue();
        assertThat(hmacSigner.isEnabled()).isTrue();
        // BE-245: the plugin-sync channel uses the SAME signer bean (one secret; a missing secret on prod blocks the start for it too)
        assertThat(org.springframework.test.util.ReflectionTestUtils.getField(
                context.getBean(com.contactcenter.domain.plugin.runtime.PluginSyncBus.class), "signer"))
                .isSameAs(hmacSigner);
        assertThat(environment.getProperty("websocket.hmac.accept-unsigned", Boolean.class)).isFalse();
        assertThat(context.getBean(com.contactcenter.domain.tenant.TenantStatusGate.class)).isNotNull();
        assertThat(context.getBean(com.contactcenter.security.TokenRevocationService.class)).isNotNull();
    }

    @Test
    @DisplayName("BE-175: fan-out WS w pelnym kontekscie - beany, subskrypcja Redis, zdarzenie od innej instancji i z broadcastera docieraja do sesji z prawdziwym JWT dokladnie raz")
    void webSocketFanoutWorksInFullContext() throws Exception {
        assertThat(context.getBean(WebSocketFanoutPublisher.class)).isNotNull();
        assertThat(context.getBean(WebSocketFanoutSubscriber.class)).isNotNull();
        // four Redis listener containers (BE-233: + wsSessionControlListenerContainer): the shared one (cache invalidation, @Primary), the WS fan-out one and the
        // plugin runtime sync one (BE-178)
        assertThat(context.getBeansOfType(PubSubListenerContainer.class)).containsOnlyKeys(
                "redisMessageListenerContainer", "wsFanoutListenerContainer", "pluginSyncListenerContainer",
                "wsSessionControlListenerContainer");
        // the cache-invalidation bus must hold the shared (primary) container, not the WS one
        assertThat(org.springframework.test.util.ReflectionTestUtils.getField(
                context.getBean(com.contactcenter.infrastructure.cache.CacheInvalidationBus.class), "listenerContainer"))
                .isSameAs(context.getBean("redisMessageListenerContainer"));
        PubSubListenerContainer wsContainer = context.getBean("wsFanoutListenerContainer", PubSubListenerContainer.class);
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(30)).until(wsContainer::isListening);
        assertThat(fanoutHealth.health().getStatus()).isEqualTo(Status.UP);
        assertThat(fanoutHealth.health().getDetails()).containsEntry("listening", true);

        UUID tenant = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        String token = jwtService.issueAccessToken(AppUser.builder().id(user).tenantId(tenant)
                .email("fanout-" + user + "@example.invalid").role(UserRole.AGENT).build(), "fanout-test", true);
        WebSocketStompClient stomp = new WebSocketStompClient(new StandardWebSocketClient());
        // frames carry content-type application/json; StringMessageConverter accepts only text/plain by default
        stomp.setMessageConverter(new StringMessageConverter() {
            @Override
            protected boolean supportsMimeType(org.springframework.messaging.MessageHeaders headers) {
                return true;
            }
        });
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.initialize();
        stomp.setTaskScheduler(scheduler);
        StompHeaders connect = new StompHeaders();
        connect.add("Authorization", "Bearer " + token);
        StompSession session = stomp.connectAsync("ws://localhost:" + serverPort + "/ws-native",
                new WebSocketHttpHeaders(), connect, new StompSessionHandlerAdapter() { }).get(15, TimeUnit.SECONDS);
        try {
            LinkedBlockingQueue<String> received = new LinkedBlockingQueue<>();
            String queueTopic = "/topic/tenant/" + tenant + "/queue";
            session.subscribe(queueTopic, new StompFrameHandler() {
                @Override
                public Type getPayloadType(StompHeaders headers) {
                    return String.class;
                }

                @Override
                public void handleFrame(StompHeaders headers, Object payload) {
                    received.add((String) payload);
                }
            });
            SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
            accessor.setDestination(queueTopic);
            var probe = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).until(
                    () -> !brokerHandler.getSubscriptionRegistry().findSubscriptions(probe).isEmpty());

            // BE-242: prod signs the envelopes; an UNSIGNED envelope (a forger with Redis access) is NOT delivered,
            // and since the dispatch thread is ordered, the first frame the session sees is the signed one below
            String channel = context.getBean(
                    com.contactcenter.infrastructure.websocket.WebSocketFanoutProperties.class).effectiveChannel();
            String forged = "{\"eventType\":\"FORGED\",\"payload\":null}";
            RedisTestContainer.stringTemplate().convertAndSend(channel, new WebSocketFanoutEnvelope(1,
                    "some-other-instance", queueTopic, tenant, System.currentTimeMillis(), forged).toJson());

            // an event published by ANOTHER instance reaches the session (through the real Redis channel)
            String remote = "{\"eventType\":\"REMOTE\",\"payload\":null}";
            WebSocketFanoutEnvelope unsigned = new WebSocketFanoutEnvelope(1, "some-other-instance", queueTopic,
                    tenant, System.currentTimeMillis(), remote);
            RedisTestContainer.stringTemplate().convertAndSend(channel, unsigned.withSignature(
                    hmacSigner.sign(channel, unsigned.canonicalForSigning())).toJson());
            assertThat(received.poll(15, TimeUnit.SECONDS)).isEqualTo(remote);

            // an event from this instance's broadcaster: delivered locally, echo from Redis ignored -> exactly once
            broadcaster.sendToTenantQueue(tenant, WebSocketEvent.queueUpdate(tenant, UUID.randomUUID(), 5, 1));
            assertThat(received.poll(15, TimeUnit.SECONDS)).contains("QUEUE_UPDATE");
            assertThat(received.poll(1, TimeUnit.SECONDS)).as("brak duplikatu (echo wlasnej koperty)").isNull();
        } finally {
            session.disconnect();
        }
    }

    @Test
    @DisplayName("BE-323: bez zmiennych ELEVENLABS_* aplikacja startuje, bot jest dostepny dla zadnego tenanta, "
            + "trasy na starych sekretach PoC nie istnieja (404), stream-end odrzuca niepodpisane zadanie")
    void startsWithoutElevenLabsVariablesAndKeepsLegacyRoutesClosed() {
        var availability = context.getBean(com.contactcenter.domain.voicebot.VoicebotAvailability.class);
        assertThat(availability.isActive(UUID.randomUUID())).isFalse();
        assertThat(context.getBean(com.contactcenter.domain.voicebot.VoicebotPlatformProperties.class).isEnabled())
                .isTrue();
        assertThat(context.getBeanNamesForType(
                com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsWebhookSignature.class)).isEmpty();
        for (String path : List.of("/api/webhooks/elevenlabs/tools/escalate", "/api/webhooks/elevenlabs/post-call")) {
            assertThat(rest.postForEntity(path, Map.of(), String.class).getStatusCode().value()).as(path).isEqualTo(404);
        }
        // BE-325/BE-326: the per-tenant routes exist without any PoC variable and answer an unknown tenant with a bare 401
        for (String path : List.of("/api/webhooks/elevenlabs/tools/" + UUID.randomUUID() + "/escalate",
                "/api/webhooks/elevenlabs/post-call/" + UUID.randomUUID())) {
            var response = rest.postForEntity(path, Map.of(), String.class);
            assertThat(response.getStatusCode().value()).as(path).isEqualTo(401);
            assertThat(response.getBody()).as(path).isNull();
        }
        String streamEnd = com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsVoicebot.STREAM_END_PATH
                + "?tenantId=" + UUID.randomUUID() + "&CallSid=CA0123456789abcdef0123456789abcdef";
        assertThat(rest.postForEntity(streamEnd, Map.of(), String.class).getStatusCode().value()).isEqualTo(403);
    }

    @Test
    @DisplayName("BE-355: adapter Twilio ma wpiety AgentVoiceAddressResolver (bez cichego fallbacku na WEB)")
    void twilioAdapterHasVoiceAddressResolver() {
        var adapters = context.getBeansOfType(com.contactcenter.domain.telephony.TwilioTelephonyAdapter.class);
        assertThat(adapters).as("TwilioTelephonyAdapter is active (twilio.enabled=true)").hasSize(1);
        adapters.values().forEach(adapter -> assertThat(unwrap(adapter)).extracting("voiceAddressResolver")
                .isInstanceOf(com.contactcenter.domain.mobiledevice.AgentVoiceAddressResolver.class));
    }

    @Test
    @DisplayName("BE-356: ring-first jest wymagany - RoutingServiceImpl i adapter Twilio maja wpiety koordynator, kontroler callbackow nogi istnieje")
    void ringFirstIsWiredIntoRoutingAndAdapter() {
        assertThat(context.getBean(com.contactcenter.domain.telephony.ringfirst.RingFirstService.class))
                .isInstanceOf(com.contactcenter.domain.telephony.ringfirst.RingFirstServiceImpl.class);
        Object routing = unwrap(context.getBean(com.contactcenter.domain.routing.RoutingService.class));
        assertThat(ReflectionTestUtils.getField(routing, "ringFirst"))
                .isInstanceOf(com.contactcenter.domain.telephony.ringfirst.RingFirstService.class);
        context.getBeansOfType(com.contactcenter.domain.telephony.TwilioTelephonyAdapter.class).values()
                .forEach(adapter -> assertThat(ReflectionTestUtils.getField(unwrap(adapter), "ringFirst"))
                        .isInstanceOf(com.contactcenter.domain.telephony.ringfirst.RingFirstService.class));
        assertThat(context.getBeansOfType(com.contactcenter.api.telephony.TwilioAgentLegWebhookController.class))
                .hasSize(1);
    }

    private static Object unwrap(Object bean) {
        Object target = org.springframework.aop.framework.AopProxyUtils.getSingletonTarget(bean);
        return target != null ? target : bean;
    }

    private static boolean hasSchedulerLockMethod(Class<?> type) {
        boolean[] found = {false};
        ReflectionUtils.doWithMethods(type, m -> found[0] = true,
                m -> m.isAnnotationPresent(SchedulerLock.class));
        return found[0];
    }
}
