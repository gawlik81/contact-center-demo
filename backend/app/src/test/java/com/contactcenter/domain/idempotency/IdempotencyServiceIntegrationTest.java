package com.contactcenter.domain.idempotency;

import com.contactcenter.domain.email.EmailMessage;
import com.contactcenter.domain.idempotency.IdempotencyConflictException.Code;
import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Connection;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BE-391 on a REAL PostgreSQL under a role without BYPASSRLS (as the application runs with RLS): the reservation is the
 * primary key, so exactly one of several concurrent requests with the same key performs the side effect.
 */
@DisplayName("IdempotencyService (BE-391, real DB + RLS)")
class IdempotencyServiceIntegrationTest {

    private static final String ROLE = "cc_be391_idem";
    private static final String OP = "TEST_OPERATION";

    private static HikariDataSource superuserPool;
    private static HikariDataSource restrictedPool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static IdempotencyKeyRepository repository;

    private UUID tenant;
    private UUID agent;
    private final AtomicInteger sideEffects = new AtomicInteger();
    private final Map<String, String> results = new ConcurrentHashMap<>();
    private IdempotencyService service;

    @BeforeAll
    static void start() {
        superuserPool = PostgresTestDatabase.superuserPool(3);
        jdbc = new JdbcTemplate(superuserPool);
        String password = PostgresTestDatabase.createRestrictedLoginRole(jdbc, ROLE);
        restrictedPool = PostgresTestDatabase.pool(ROLE, password, 8);
        ctx = JpaTestContext.create(restrictedPool, new Class<?>[]{EmailMessage.class},
                new Class<?>[]{IdempotencyKeyRepository.class}, null);
        repository = ctx.getBean(IdempotencyKeyRepository.class);
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        restrictedPool.close();
        superuserPool.close();
    }

    @BeforeEach
    void setUp() {
        tenant = PostgresTestDatabase.insertTenant(jdbc, "Tenant BE-391 idem " + UUID.randomUUID());
        agent = insertUser(tenant);
        service = serviceWith(Duration.ofSeconds(5), Duration.ofMinutes(5));
        TenantContext.setTenantId(tenant);
    }

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
        jdbc.update("DELETE FROM idempotency_key WHERE tenant_id IN (SELECT tenant_id FROM tenant WHERE name LIKE 'Tenant BE-391 idem %')");
        jdbc.update("DELETE FROM app_user WHERE tenant_id IN (SELECT tenant_id FROM tenant WHERE name LIKE 'Tenant BE-391 idem %')");
    }

    private IdempotencyService serviceWith(Duration inProgressWait, Duration staleAfter) {
        return new IdempotencyService(repository, JsonMappers.legacy(), Duration.ofHours(24), inProgressWait, staleAfter,
                Duration.ofMillis(20));
    }

    private UUID insertUser(UUID tenantId) {
        UUID user = UUID.randomUUID();
        jdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) VALUES (?, ?, 'AGENT', ?, ?)",
                user, tenantId, "be391-" + user + "@example.test", "x".repeat(60));
        return user;
    }

    private IdempotencyScope scope(UUID tenantId, UUID userId, String key, String hash) {
        return new IdempotencyScope(tenantId, userId, OP, key, hash);
    }

    /** The "send": counts the side effect and remembers its result under a fresh id. */
    private IdempotencyService.Outcome<String> run(IdempotencyScope scope) {
        return run(scope, 0);
    }

    private IdempotencyService.Outcome<String> run(IdempotencyScope scope, long sideEffectMillis) {
        return service.execute(scope, () -> {
            sideEffects.incrementAndGet();
            sleep(sideEffectMillis);
            String id = UUID.randomUUID().toString();
            results.put(id, "result-" + id);
            return id;
        }, id -> Map.of("id", id), ref -> Optional.ofNullable(results.get(ref.get("id"))).map(v -> ref.get("id")),
                e -> e instanceof IllegalArgumentException);
    }

    private static void sleep(long millis) {
        if (millis > 0) {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Test
    @DisplayName("ten sam klucz kolejno: jedna wysylka, drugie wywolanie zwraca pierwszy wynik (replayed)")
    void sameKeySequential() {
        var first = run(scope(tenant, agent, "k1", "h"));
        var second = run(scope(tenant, agent, "k1", "h"));

        assertThat(sideEffects).hasValue(1);
        assertThat(first.replayed()).isFalse();
        assertThat(second.replayed()).isTrue();
        assertThat(second.value()).isEqualTo(first.value());
    }

    @Test
    @DisplayName("ten sam klucz rownolegle (dwa watki): dokladnie jedna wysylka, drugi dostaje ten sam wynik")
    void sameKeyParallel() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<IdempotencyService.Outcome<String>>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < 4; i++) {
                futures.add(pool.submit((Callable<IdempotencyService.Outcome<String>>) () -> {
                    TenantContext.setTenantId(tenant);
                    try {
                        go.await();
                        return run(scope(tenant, agent, "parallel", "h"), 400);
                    } finally {
                        TenantContext.clear();
                    }
                }));
            }
            go.countDown();
            List<IdempotencyService.Outcome<String>> outcomes = new java.util.ArrayList<>();
            for (Future<IdempotencyService.Outcome<String>> f : futures) {
                outcomes.add(f.get(20, TimeUnit.SECONDS));
            }

            assertThat(sideEffects).as("one side effect for 4 parallel requests").hasValue(1);
            assertThat(outcomes.stream().filter(o -> !o.replayed())).hasSize(1);
            assertThat(outcomes.stream().map(IdempotencyService.Outcome::value).distinct()).hasSize(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM idempotency_key WHERE idempotency_key = 'parallel'",
                    Integer.class)).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("rownolegle, ale pierwsze trwa dluzej niz in-progress-wait: drugie dostaje 409 REQUEST_IN_PROGRESS")
    void parallelBeyondWaitGivesInProgress() throws Exception {
        IdempotencyService impatient = serviceWith(Duration.ofMillis(100), Duration.ofMinutes(5));
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            CountDownLatch started = new CountDownLatch(1);
            Future<?> first = pool.submit(() -> {
                TenantContext.setTenantId(tenant);
                try {
                    impatient.execute(scope(tenant, agent, "slow", "h"), () -> {
                        started.countDown();
                        sleep(1500);
                        sideEffects.incrementAndGet();
                        return "done";
                    }, v -> Map.of("id", v), ref -> Optional.of("done"), e -> false);
                } finally {
                    TenantContext.clear();
                }
            });
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> impatient.execute(scope(tenant, agent, "slow", "h"), () -> {
                sideEffects.incrementAndGet();
                return "second";
            }, v -> Map.of("id", v), ref -> Optional.of("done"), e -> false))
                    .isInstanceOfSatisfying(IdempotencyConflictException.class,
                            e -> assertThat(e.getCode()).isEqualTo(Code.REQUEST_IN_PROGRESS));
            first.get(10, TimeUnit.SECONDS);
            assertThat(sideEffects).hasValue(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("ten sam klucz z inna trescia (hash): 409 KEY_REUSED_WITH_DIFFERENT_REQUEST, bez drugiej wysylki")
    void sameKeyDifferentPayload() {
        run(scope(tenant, agent, "k2", "hash-A"));

        assertThatThrownBy(() -> run(scope(tenant, agent, "k2", "hash-B")))
                .isInstanceOfSatisfying(IdempotencyConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.KEY_REUSED_WITH_DIFFERENT_REQUEST));
        assertThat(sideEffects).hasValue(1);
    }

    @Test
    @DisplayName("ten sam klucz u innego agenta lub innego tenanta nie koliduje: obie wysylki wychodza")
    void otherAgentAndOtherTenantDoNotCollide() {
        run(scope(tenant, agent, "shared", "h"));

        UUID otherAgent = insertUser(tenant);
        run(scope(tenant, otherAgent, "shared", "h"));

        UUID otherTenant = PostgresTestDatabase.insertTenant(jdbc, "Tenant BE-391 idem other " + UUID.randomUUID());
        UUID otherTenantAgent = insertUser(otherTenant);
        TenantContext.setTenantId(otherTenant);
        run(scope(otherTenant, otherTenantAgent, "shared", "h"));

        assertThat(sideEffects).hasValue(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM idempotency_key WHERE idempotency_key = 'shared'",
                Integer.class)).isEqualTo(3);
    }

    @Test
    @DisplayName("blad pewnie przed wysylka: klucz zwolniony, ponowienie z tym samym kluczem wysyla")
    void definiteFailureReleasesKey() {
        IdempotencyScope s = scope(tenant, agent, "k3", "h");
        assertThatThrownBy(() -> service.execute(s, () -> {
            throw new IllegalArgumentException("validation failed before sending");
        }, v -> Map.of(), ref -> Optional.empty(), e -> e instanceof IllegalArgumentException))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM idempotency_key WHERE idempotency_key = 'k3'",
                Integer.class)).isZero();

        var retry = run(s);

        assertThat(retry.replayed()).isFalse();
        assertThat(sideEffects).hasValue(1);
    }

    @Test
    @DisplayName("nieznany wynik (blad po mozliwej wysylce): ponowienie dostaje 409 OUTCOME_UNKNOWN i NIE wysyla")
    void unknownOutcomeIsNotRetriedSilently() {
        IdempotencyScope s = scope(tenant, agent, "k4", "h");
        assertThatThrownBy(() -> service.execute(s, () -> {
            sideEffects.incrementAndGet();
            throw new IllegalStateException("SMTP timeout after DATA");
        }, v -> Map.of(), ref -> Optional.empty(), e -> false)).isInstanceOf(IllegalStateException.class);

        assertThatThrownBy(() -> run(s)).isInstanceOfSatisfying(IdempotencyConflictException.class,
                e -> assertThat(e.getCode()).isEqualTo(Code.OUTCOME_UNKNOWN));
        assertThat(sideEffects).as("no second send").hasValue(1);
        assertThat(jdbc.queryForObject("SELECT state FROM idempotency_key WHERE idempotency_key = 'k4'", String.class))
                .isEqualTo("OUTCOME_UNKNOWN");
    }

    @Test
    @DisplayName("IN_PROGRESS starsze niz stale-after (instancja padla): traktowane jak nieznany wynik, bez wysylki")
    void staleInProgressIsUnknown() {
        IdempotencyScope s = scope(tenant, agent, "k5", "h");
        assertThat(repository.reserve(s, 3600)).isTrue();
        jdbc.update("UPDATE idempotency_key SET updated_at = NOW() - INTERVAL '10 minutes' WHERE idempotency_key = 'k5'");

        assertThatThrownBy(() -> run(s)).isInstanceOfSatisfying(IdempotencyConflictException.class,
                e -> assertThat(e.getCode()).isEqualTo(Code.OUTCOME_UNKNOWN));
        assertThat(sideEffects).hasValue(0);
    }

    @Test
    @DisplayName("wygasly klucz jest wolny: nowe zadanie z tym kluczem (nawet z inna trescia) wysyla")
    void expiredKeyIsReusable() {
        run(scope(tenant, agent, "k6", "hash-old"));
        jdbc.update("UPDATE idempotency_key SET expires_at = NOW() - INTERVAL '1 minute' WHERE idempotency_key = 'k6'");

        var again = run(scope(tenant, agent, "k6", "hash-new"));

        assertThat(again.replayed()).isFalse();
        assertThat(sideEffects).hasValue(2);
    }

    @Test
    @DisplayName("wynik pierwszego zadania nie istnieje juz (retencja): 409 RESULT_UNAVAILABLE")
    void resultGone() {
        IdempotencyScope s = scope(tenant, agent, "k7", "h");
        run(s);
        results.clear();

        assertThatThrownBy(() -> run(s)).isInstanceOfSatisfying(IdempotencyConflictException.class,
                e -> assertThat(e.getCode()).isEqualTo(Code.RESULT_UNAVAILABLE));
    }

    @Test
    @DisplayName("RLS: sesja tenanta A widzi tylko swoje klucze; wiersz innego tenanta jest niewidoczny")
    void rowLevelSecurityIsolatesTenants() throws Exception {
        run(scope(tenant, agent, "rls", "h"));
        UUID otherTenant = PostgresTestDatabase.insertTenant(jdbc, "Tenant BE-391 idem rls " + UUID.randomUUID());
        UUID otherAgent = insertUser(otherTenant);
        TenantContext.setTenantId(otherTenant);
        run(scope(otherTenant, otherAgent, "rls", "h"));

        try (Connection c = restrictedPool.getConnection()) {
            c.setAutoCommit(false);
            try (var set = c.prepareStatement("SELECT set_tenant_context(CAST(? AS uuid))")) {
                set.setString(1, tenant.toString());
                set.execute();
            }
            try (var q = c.createStatement(); ResultSet rs = q.executeQuery(
                    "SELECT count(*), count(*) FILTER (WHERE tenant_id = '" + tenant + "') FROM idempotency_key")) {
                rs.next();
                assertThat(rs.getInt(1)).isEqualTo(rs.getInt(2)).isEqualTo(1);
            }
            c.rollback();
        }
    }

    @Test
    @DisplayName("IdempotencyKeyPurgeJob usuwa wygasle klucze per tenant i zostawia zywe oraz klucze innych tenantow")
    void purgeJobDeletesOnlyExpired() {
        UUID otherTenant = PostgresTestDatabase.insertTenant(jdbc, "Tenant BE-391 idem purge " + UUID.randomUUID());
        UUID otherAgent = insertUser(otherTenant);
        run(scope(tenant, agent, "expired", "h"));
        run(scope(tenant, agent, "live", "h"));
        TenantContext.setTenantId(otherTenant);
        run(scope(otherTenant, otherAgent, "expired", "h"));
        jdbc.update("UPDATE idempotency_key SET expires_at = NOW() - INTERVAL '1 hour' WHERE idempotency_key = 'expired' "
                + "AND tenant_id = ?", tenant);
        TenantContext.clear();

        TenantService tenants = mock(TenantService.class);
        when(tenants.getActiveTenants()).thenReturn(List.of(Tenant.builder().id(tenant).build()));
        new IdempotencyKeyPurgeJob(repository, tenants).run();

        List<String> remaining = jdbc.queryForList("SELECT idempotency_key || '@' || (tenant_id = ?) FROM idempotency_key "
                + "WHERE tenant_id IN (?, ?) ORDER BY 1", String.class, tenant, tenant, otherTenant);
        assertThat(remaining).containsExactlyInAnyOrder("live@true", "expired@false");
        assertThat(TenantContext.getTenantIdOrNull()).as("the job clears its TenantContext").isNull();
    }

    @Test
    @DisplayName("klucz spoza zakresu (pusty, za dlugi, ze spacja) jest odrzucany przez IdempotencyScope")
    void invalidKeysAreRejected() {
        assertThatThrownBy(() -> scope(tenant, agent, "", "h")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> scope(tenant, agent, "x".repeat(256), "h")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> scope(tenant, agent, "with space", "h")).isInstanceOf(IllegalArgumentException.class);
        assertThat(scope(tenant, agent, "x".repeat(255), "h").key()).hasSize(255);
    }
}
