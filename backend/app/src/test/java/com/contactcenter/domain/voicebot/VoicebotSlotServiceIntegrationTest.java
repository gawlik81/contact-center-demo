package com.contactcenter.domain.voicebot;

import com.contactcenter.domain.voicebot.VoicebotSlotService.Acquisition;
import com.contactcenter.support.MutableClock;
import com.contactcenter.support.RedisTestContainer;
import com.contactcenter.support.TcpForwarder;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-327 on a REAL Redis (Testcontainers): atomicity of the Lua script under 100 parallel acquires, idempotence, expiry
 * with a controlled clock, pause/no-limit semantics, lowering the limit, tenant isolation of release, Redis down.
 * The global set is shared by every tenant, so each test starts by clearing it (no other test class touches it).
 */
@DisplayName("BE-327: VoicebotSlotService (prawdziwy Redis, skrypt Lua)")
class VoicebotSlotServiceIntegrationTest {

    private static final Instant T0 = Instant.parse("2026-12-10T10:00:00Z");

    private static StringRedisTemplate redis;

    private final MutableClock clock = new MutableClock(T0);
    private final VoicebotPlatformProperties platform = new VoicebotPlatformProperties();
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private VoicebotSlotServiceImpl slots;

    @BeforeAll
    static void start() {
        redis = RedisTestContainer.stringTemplate();
    }

    @BeforeEach
    void setUp() {
        redis.delete(VoicebotSlotServiceImpl.GLOBAL_KEY);
        platform.setSlotTtl(Duration.ofMinutes(20));
        platform.setGlobalMaxConcurrentCalls(null);
        slots = new VoicebotSlotServiceImpl(redis, platform, meters, clock);
    }

    @AfterEach
    void cleanUp() {
        redis.delete(VoicebotSlotServiceImpl.GLOBAL_KEY);
    }

    @Test
    @DisplayName("BE-339: releaseCall zwalnia callSid i wszystkie numerowane sesje; releaseOtherSessions zostawia wskazana")
    void releasesNumberedSessions() {
        UUID tenant = UUID.randomUUID();
        String callSid = call();
        assertThat(slots.acquire(tenant, VoicebotSlotService.member(callSid, 1), 5)).isEqualTo(Acquisition.ACQUIRED);
        assertThat(slots.activeCount(tenant)).hasValue(1);

        slots.releaseOtherSessions(tenant, callSid, 2);
        assertThat(slots.activeCount(tenant)).hasValue(0);

        assertThat(slots.acquire(tenant, VoicebotSlotService.member(callSid, 2), 5)).isEqualTo(Acquisition.ACQUIRED);
        slots.releaseOtherSessions(tenant, callSid, 2);
        assertThat(slots.activeCount(tenant)).hasValue(1);

        slots.releaseCall(tenant, callSid);
        assertThat(slots.activeCount(tenant)).hasValue(0);
        assertThat(slots.activeCountGlobal()).hasValue(0);
    }

    @Test
    @DisplayName("BE-339: member() - numer 0 to stary klucz, numer >0 dopisuje #N")
    void memberNaming() {
        assertThat(VoicebotSlotService.member("CA1", 0)).isEqualTo("CA1");
        assertThat(VoicebotSlotService.member("CA1", 3)).isEqualTo("CA1#3");
    }

    private static String call() {
        return "CA" + UUID.randomUUID().toString().replace("-", "");
    }

    private List<Acquisition> acquireInParallel(int calls, int threads, java.util.function.IntFunction<UUID> tenantOf,
                                                Integer limit) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Acquisition>> futures = new ArrayList<>();
        for (int i = 0; i < calls; i++) {
            UUID tenant = tenantOf.apply(i);
            String callSid = call();
            futures.add(pool.submit((Callable<Acquisition>) () -> {
                go.await();
                return slots.acquire(tenant, callSid, limit);
            }));
        }
        go.countDown();
        List<Acquisition> results = new ArrayList<>();
        for (Future<Acquisition> future : futures) {
            results.add(future.get());
        }
        pool.shutdownNow();
        return results;
    }

    private static Map<Acquisition, Long> counts(List<Acquisition> results) {
        Map<Acquisition, Long> counts = new EnumMap<>(Acquisition.class);
        results.forEach(r -> counts.merge(r, 1L, Long::sum));
        return counts;
    }

    @Test
    @DisplayName("100 rownoleglych acquire przy limicie 5: dokladnie 5 ACQUIRED, reszta TENANT_LIMIT")
    void exactlyLimitAcquiredUnderConcurrency() throws Exception {
        UUID tenant = UUID.randomUUID();

        List<Acquisition> results = acquireInParallel(100, 32, i -> tenant, 5);

        assertThat(counts(results)).containsEntry(Acquisition.ACQUIRED, 5L).containsEntry(Acquisition.TENANT_LIMIT, 95L)
                .hasSize(2);
        assertThat(slots.activeCount(tenant)).hasValue(5);
        assertThat(slots.activeCountGlobal()).hasValue(5);
        assertThat(meters.counter("voicebot.slots.acquired").count()).isEqualTo(5.0);
        assertThat(meters.counter("voicebot.slots.rejected", "reason", "TENANT_LIMIT").count()).isEqualTo(95.0);
        assertThat(meters.timer("voicebot.slots.script").count()).isEqualTo(100L);
    }

    @Test
    @DisplayName("sufit globalny 10 przy 4 tenantach bez limitu (200 rownoleglych): dokladnie 10 ACQUIRED, reszta GLOBAL_CEILING")
    void globalCeilingAcrossTenants() throws Exception {
        platform.setGlobalMaxConcurrentCalls(10);
        List<UUID> tenants = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

        List<Acquisition> results = acquireInParallel(200, 32, i -> tenants.get(i % 4), null);

        assertThat(counts(results)).containsEntry(Acquisition.ACQUIRED, 10L).containsEntry(Acquisition.GLOBAL_CEILING, 190L);
        assertThat(slots.activeCountGlobal()).hasValue(10);
        long perTenant = tenants.stream().mapToLong(t -> slots.activeCount(t).orElse(0)).sum();
        assertThat(perTenant).isEqualTo(10);
    }

    @Test
    @DisplayName("limit tenanta i sufit razem: wyzszy tenant dalej ograniczony wlasnym limitem; odmowa limitem tenanta nie zuzywa sufitu")
    void tenantLimitAndCeilingTogether() {
        platform.setGlobalMaxConcurrentCalls(3);
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();

        assertThat(slots.acquire(a, call(), 1)).isEqualTo(Acquisition.ACQUIRED);
        assertThat(slots.acquire(a, call(), 1)).isEqualTo(Acquisition.TENANT_LIMIT);
        assertThat(slots.acquire(b, call(), null)).isEqualTo(Acquisition.ACQUIRED);
        assertThat(slots.acquire(b, call(), null)).isEqualTo(Acquisition.ACQUIRED);
        assertThat(slots.acquire(b, call(), null)).isEqualTo(Acquisition.GLOBAL_CEILING);
        assertThat(slots.activeCountGlobal()).hasValue(3);
    }

    @Test
    @DisplayName("ponowne acquire tego samego callSid: ACQUIRED bez zwiekszenia licznika; release dwa razy nie schodzi ponizej stanu")
    void idempotentAcquireAndRelease() {
        UUID tenant = UUID.randomUUID();
        String callSid = call();
        String other = call();

        assertThat(slots.acquire(tenant, callSid, 2)).isEqualTo(Acquisition.ACQUIRED);
        assertThat(slots.acquire(tenant, callSid, 2)).isEqualTo(Acquisition.ALREADY_HELD);
        assertThat(slots.acquire(tenant, other, 2)).isEqualTo(Acquisition.ACQUIRED);
        assertThat(slots.activeCount(tenant)).hasValue(2);

        slots.release(tenant, callSid);
        slots.release(tenant, callSid);

        assertThat(slots.activeCount(tenant)).hasValue(1);
        assertThat(slots.activeCountGlobal()).hasValue(1);
        assertThat(meters.counter("voicebot.slots.released").count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("powtorzone acquire trzymajacego slot callSid przechodzi nawet po obnizeniu limitu do 0 (rozmowa w toku nie jest przerywana)")
    void heldSlotSurvivesLoweringTheLimit() {
        UUID tenant = UUID.randomUUID();
        String callSid = call();
        assertThat(slots.acquire(tenant, callSid, 5)).isEqualTo(Acquisition.ACQUIRED);

        assertThat(slots.acquire(tenant, callSid, 0)).isEqualTo(Acquisition.ALREADY_HELD);
        assertThat(slots.acquire(tenant, call(), 0)).isEqualTo(Acquisition.PAUSED);
        assertThat(slots.activeCount(tenant)).hasValue(1);
    }

    @Test
    @DisplayName("release jest ograniczony do tenanta: obcy tenant nie zwalnia cudzego slotu (ani z zestawu globalnego)")
    void releaseIsTenantScoped() {
        UUID owner = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();
        String callSid = call();
        slots.acquire(owner, callSid, 5);

        slots.release(stranger, callSid);

        assertThat(slots.activeCount(owner)).hasValue(1);
        assertThat(slots.activeCountGlobal()).hasValue(1);
    }

    @Test
    @DisplayName("slot bez release wygasa po slot-ttl (zegar kontrolowany) i nie blokuje kolejnych rozmow")
    void expiredSlotIsFreed() {
        platform.setSlotTtl(Duration.ofMinutes(5));
        UUID tenant = UUID.randomUUID();
        assertThat(slots.acquire(tenant, call(), 1)).isEqualTo(Acquisition.ACQUIRED);
        assertThat(slots.acquire(tenant, call(), 1)).isEqualTo(Acquisition.TENANT_LIMIT);

        clock.advance(Duration.ofMinutes(4));
        assertThat(slots.acquire(tenant, call(), 1)).isEqualTo(Acquisition.TENANT_LIMIT);
        assertThat(slots.activeCount(tenant)).hasValue(1);

        clock.advance(Duration.ofMinutes(2));
        assertThat(slots.activeCount(tenant)).hasValue(0);
        assertThat(slots.activeCountGlobal()).hasValue(0);
        assertThat(slots.acquire(tenant, call(), 1)).isEqualTo(Acquisition.ACQUIRED);
        assertThat(slots.activeCount(tenant)).hasValue(1);
    }

    @Test
    @DisplayName("limit 0 = PAUSED (nawet bez sufitu); null = bez limitu tenanta (tylko sufit)")
    void pausedAndUnlimited() {
        UUID paused = UUID.randomUUID();
        UUID unlimited = UUID.randomUUID();

        assertThat(slots.acquire(paused, call(), 0)).isEqualTo(Acquisition.PAUSED);
        assertThat(slots.activeCount(paused)).hasValue(0);
        for (int i = 0; i < 50; i++) {
            assertThat(slots.acquire(unlimited, call(), null)).isEqualTo(Acquisition.ACQUIRED);
        }
        assertThat(slots.activeCount(unlimited)).hasValue(50);
        assertThat(meters.counter("voicebot.slots.rejected", "reason", "PAUSED").count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("brak sufitu nie blokuje rozmow, ustawiony sufit dziala jak dotad (oba warianty)")
    void ceilingOptional() {
        UUID tenant = UUID.randomUUID();
        for (int i = 0; i < 30; i++) {
            assertThat(slots.acquire(tenant, call(), null)).isEqualTo(Acquisition.ACQUIRED);
        }
        platform.setGlobalMaxConcurrentCalls(30);
        assertThat(slots.acquire(tenant, call(), null)).isEqualTo(Acquisition.GLOBAL_CEILING);
        platform.setGlobalMaxConcurrentCalls(0);
        assertThat(slots.acquire(tenant, call(), null)).isEqualTo(Acquisition.ACQUIRED);
    }

    @Test
    @DisplayName("obnizenie limitu ponizej liczby aktywnych: sloty zostaja, nowe zablokowane do spadku licznika")
    void loweringTheLimit() {
        UUID tenant = UUID.randomUUID();
        List<String> calls = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            calls.add(call());
            assertThat(slots.acquire(tenant, calls.get(i), 5)).isEqualTo(Acquisition.ACQUIRED);
        }

        assertThat(slots.acquire(tenant, call(), 2)).isEqualTo(Acquisition.TENANT_LIMIT);
        assertThat(slots.activeCount(tenant)).hasValue(5);

        slots.release(tenant, calls.get(0));
        slots.release(tenant, calls.get(1));
        slots.release(tenant, calls.get(2));
        assertThat(slots.activeCount(tenant)).hasValue(2);
        assertThat(slots.acquire(tenant, call(), 2)).isEqualTo(Acquisition.TENANT_LIMIT);

        slots.release(tenant, calls.get(3));
        assertThat(slots.acquire(tenant, call(), 2)).isEqualTo(Acquisition.ACQUIRED);
    }

    @Test
    @DisplayName("ujemny limit (zepsute dane) to pauza, nie brak limitu")
    void negativeLimitIsPause() {
        assertThat(slots.acquire(UUID.randomUUID(), call(), -3)).isEqualTo(Acquisition.PAUSED);
        // counted under its own reason, not as an ordinary pause
        assertThat(meters.counter("voicebot.slots.rejected", "reason", "INVALID_LIMIT").count()).isEqualTo(1.0);
        assertThat(meters.find("voicebot.slots.rejected").tag("reason", "PAUSED").counter()).isNull();
    }

    @Test
    @DisplayName("recordSkipped: hash per tenant i dzien (voicebot:skipped:{tenant}:{yyyyMMdd}), pole = powod, TTL 8 dni, bez wyjatku")
    void recordsSkippedCalls() {
        UUID tenant = UUID.randomUUID();

        slots.recordSkipped(tenant, "CAPACITY");
        slots.recordSkipped(tenant, "CAPACITY");
        slots.recordSkipped(tenant, "PAUSED");

        String key = "voicebot:skipped:" + tenant + ":20261210";
        assertThat(redis.opsForHash().entries(key)).containsEntry("CAPACITY", "2").containsEntry("PAUSED", "1");
        assertThat(redis.getExpire(key)).isBetween(7 * 86400L, 8 * 86400L);
    }

    @Test
    @DisplayName("klucze: tylko tenantId i callSid, wspolny hash tag; klucz dostaje TTL Redis")
    void keysCarryNoPersonalData() {
        UUID tenant = UUID.randomUUID();
        String callSid = call();
        slots.acquire(tenant, callSid, 1);

        String tenantKey = VoicebotSlotServiceImpl.TENANT_KEY_PREFIX + tenant;
        assertThat(redis.keys("voicebot:{slots}:*")).contains(tenantKey, VoicebotSlotServiceImpl.GLOBAL_KEY);
        assertThat(redis.opsForZSet().range(tenantKey, 0, -1)).containsExactly(callSid);
        assertThat(redis.getExpire(tenantKey)).isPositive();
        assertThat(redis.getExpire(VoicebotSlotServiceImpl.GLOBAL_KEY)).isPositive();
    }

    @Test
    @DisplayName("Redis wylaczony: UNAVAILABLE szybko (poza budzetem webhooka glosowego), release i liczniki nie rzucaja")
    void redisDownIsFastAndSilent() throws Exception {
        TcpForwarder forwarder = new TcpForwarder(0, RedisTestContainer.host(), RedisTestContainer.port());
        LettuceConnectionFactory factory = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration("127.0.0.1", forwarder.port()),
                LettuceClientConfiguration.builder().commandTimeout(Duration.ofSeconds(1)).build());
        factory.afterPropertiesSet();
        try {
            StringRedisTemplate template = new StringRedisTemplate(factory);
            template.afterPropertiesSet();
            VoicebotSlotServiceImpl service = new VoicebotSlotServiceImpl(template, platform, meters, clock);
            UUID tenant = UUID.randomUUID();
            String callSid = call();
            assertThat(service.acquire(tenant, callSid, 3)).isEqualTo(Acquisition.ACQUIRED);

            forwarder.close();

            long started = System.nanoTime();
            Acquisition result = service.acquire(tenant, call(), 3);
            Duration took = Duration.ofNanos(System.nanoTime() - started);

            assertThat(result).isEqualTo(Acquisition.UNAVAILABLE);
            assertThat(took).isLessThan(Duration.ofSeconds(3));
            service.release(tenant, callSid);
            assertThat(service.activeCount(tenant)).isEmpty();
            assertThat(service.activeCountGlobal()).isEmpty();
            org.assertj.core.api.Assertions.assertThatCode(() -> service.recordSkipped(tenant, "CAPACITY"))
                    .doesNotThrowAnyException();
            assertThat(meters.counter("voicebot.slots.rejected", "reason", "UNAVAILABLE").count()).isEqualTo(1.0);
        } finally {
            forwarder.close();
            factory.destroy();
        }
    }
}
