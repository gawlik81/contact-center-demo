package com.contactcenter.domain.voicebot;

import com.contactcenter.api.supervisor.voicebot.dto.VoicebotUsageResponse;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.MutableClock;
import com.contactcenter.support.RedisTestContainer;
import com.contactcenter.support.TcpForwarder;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** BE-329 on a REAL Redis: the usage view agrees with {@link VoicebotSlotService} after a series of calls. */
@DisplayName("BE-329: wykorzystanie na prawdziwym Redis")
class VoicebotUsageSlotsIntegrationTest {

    private static final Instant T0 = Instant.parse("2026-12-10T10:00:00Z");

    private final StringRedisTemplate redis = RedisTestContainer.stringTemplate();
    private final MutableClock clock = new MutableClock(T0);
    private final VoicebotPlatformProperties platform = new VoicebotPlatformProperties();
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final VoicebotConfigProvider configs = mock(VoicebotConfigProvider.class);
    private final VoicebotProviderUsage provider = mock(VoicebotProviderUsage.class);
    private final UUID tenant = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        redis.delete(VoicebotSlotServiceImpl.GLOBAL_KEY);
        TenantContext.setTenantId(tenant);
    }

    @AfterEach
    void tearDown() {
        redis.delete(VoicebotSlotServiceImpl.GLOBAL_KEY);
        TenantContext.clear();
    }

    private VoicebotUsageService usage(VoicebotSlotService slots) {
        return new VoicebotUsageServiceImpl(configs, slots, platform, provider);
    }

    @Test
    @DisplayName("brak danych: zera")
    void noData() {
        VoicebotUsageResponse r = usage(new VoicebotSlotServiceImpl(redis, platform, meters, clock)).get(tenant);

        assertThat(r.available()).isTrue();
        assertThat(r.activeCalls()).isZero();
        assertThat(r.skippedToday()).isZero();
        assertThat(r.skippedLast7Days()).isZero();
    }

    @Test
    @DisplayName("seria rozmow: aktywne, pominiete dzis i w 7 dniach UTC; obcy tenant niewidoczny")
    void seriesOfCalls() {
        VoicebotSlotServiceImpl slots = new VoicebotSlotServiceImpl(redis, platform, meters, clock);
        // 7 days ago (just outside the window) and 6 days ago (the oldest day inside)
        clock.advance(Duration.ofDays(-7));
        slots.recordSkipped(tenant, "CAPACITY");
        clock.advance(Duration.ofDays(1));
        slots.recordSkipped(tenant, "CAPACITY");
        slots.recordSkipped(tenant, "PAUSED");
        clock.advance(Duration.ofDays(6));
        slots.recordSkipped(tenant, "CAPACITY");
        slots.recordSkipped(other, "CAPACITY");
        slots.acquire(tenant, "CA-1", 5);
        slots.acquire(tenant, "CA-2", 5);
        slots.acquire(tenant, "CA-3", 5);
        slots.release(tenant, "CA-2");
        slots.acquire(other, "CA-other", 5);
        platform.setGlobalMaxConcurrentCalls(3);

        VoicebotUsageResponse r = usage(slots).get(tenant);

        assertThat(r.activeCalls()).isEqualTo(slots.activeCount(tenant).getAsLong()).isEqualTo(2L);
        assertThat(r.skippedToday()).isEqualTo(1L);
        assertThat(r.skippedLast7Days()).isEqualTo(3L);
        assertThat(r.globalCeilingReached()).isTrue();
        assertThat(meters.get("voicebot.slots.active").gauge().value()).isEqualTo(3.0);
        assertThat(meters.get("voicebot.slots.active").gauge().getId().getTags()).isEmpty();
    }

    @Test
    @DisplayName("Redis lezy: available=false bez wyjatku, gauge = NaN")
    void redisDown() throws Exception {
        TcpForwarder forwarder = new TcpForwarder(0, RedisTestContainer.host(), RedisTestContainer.port());
        LettuceConnectionFactory factory = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration("127.0.0.1", forwarder.port()),
                LettuceClientConfiguration.builder().commandTimeout(Duration.ofSeconds(1)).build());
        factory.afterPropertiesSet();
        try {
            StringRedisTemplate template = new StringRedisTemplate(factory);
            template.afterPropertiesSet();
            VoicebotSlotServiceImpl slots = new VoicebotSlotServiceImpl(template, platform, meters, clock);
            assertThat(usage(slots).get(tenant).available()).isTrue();

            forwarder.close();

            assertThat(slots.skippedCalls(tenant)).isEqualTo(Optional.empty());
            VoicebotUsageResponse r = usage(slots).get(tenant);
            assertThat(r.available()).isFalse();
            assertThat(r.activeCalls()).isNull();
            assertThat(meters.get("voicebot.slots.active").gauge().value()).isNaN();
        } finally {
            factory.destroy();
            forwarder.close();
        }
    }
}
