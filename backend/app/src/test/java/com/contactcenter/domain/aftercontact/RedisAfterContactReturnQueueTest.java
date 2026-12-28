package com.contactcenter.domain.aftercontact;

import com.contactcenter.support.RedisTestContainer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** {@link RedisAfterContactReturnQueue} on a REAL Redis (BE-359): delay queue semantics and the phone-leg marker. */
@DisplayName("RedisAfterContactReturnQueue na prawdziwym Redis (BE-359)")
class RedisAfterContactReturnQueueTest {

    private final StringRedisTemplate redis = RedisTestContainer.stringTemplate();
    private final RedisAfterContactReturnQueue queue = new RedisAfterContactReturnQueue(redis, Duration.ofHours(2));
    private final UUID tenant = UUID.randomUUID();
    private final Instant now = Instant.parse("2030-01-01T10:00:00Z");

    /** Entries of OTHER tests live in the shared Redis (random ids): look only at this test's tenant. */
    private List<AfterContactReturnQueue.Entry> mine(Instant at) {
        return queue.due(at, 10_000).stream().filter(e -> e.tenantId().equals(tenant)).toList();
    }

    @Test
    @DisplayName("wpis jest zwracany dopiero gdy wymagalny; round-trip zachowuje tenant, agenta, since (mikrosekundy) i termin")
    void dueOnlyWhenDueAndRoundTrips() {
        UUID agent = UUID.randomUUID();
        Instant since = now.plusNanos(123_456_000); // microsecond precision, like status_changed_at
        queue.schedule(tenant, agent, since, now.plusSeconds(30));

        assertThat(mine(now.plusSeconds(29))).isEmpty();
        assertThat(mine(now.plusSeconds(30))).singleElement().satisfies(e -> {
            assertThat(e.agentId()).isEqualTo(agent);
            assertThat(e.since()).isEqualTo(since.truncatedTo(ChronoUnit.MICROS));
            assertThat(e.dueAt()).isEqualTo(now.plusSeconds(30));
        });
    }

    @Test
    @DisplayName("to samo (tenant, agent, since) = jeden wpis (idempotentne planowanie); inny since = osobny wpis")
    void schedulingIsIdempotent() {
        UUID agent = UUID.randomUUID();
        queue.schedule(tenant, agent, now, now.plusSeconds(30));
        queue.schedule(tenant, agent, now, now.plusSeconds(30));
        queue.schedule(tenant, agent, now.plusSeconds(100), now.plusSeconds(130));

        assertThat(mine(now.plusSeconds(1000))).hasSize(2);
    }

    @Test
    @DisplayName("wpisy wymagalne są oddawane od najstarszych, z limitem; remove i cancel usuwają, nieznany wpis to no-op")
    void orderingLimitRemoveAndCancel() {
        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();
        UUID a3 = UUID.randomUUID();
        queue.schedule(tenant, a1, now, now.plusSeconds(30));
        queue.schedule(tenant, a2, now, now.plusSeconds(10));
        queue.schedule(tenant, a3, now, now.plusSeconds(20));

        assertThat(mine(now.plusSeconds(60))).extracting(AfterContactReturnQueue.Entry::agentId)
                .containsExactly(a2, a3, a1);
        assertThat(queue.due(now.plusSeconds(60), 1)).hasSize(1);

        queue.remove(new AfterContactReturnQueue.Entry(tenant, a2, now, now.plusSeconds(10)));
        queue.cancel(tenant, a3, now);
        queue.cancel(tenant, UUID.randomUUID(), now);
        queue.remove(new AfterContactReturnQueue.Entry(tenant, UUID.randomUUID(), now, now));

        assertThat(mine(now.plusSeconds(60))).extracting(AfterContactReturnQueue.Entry::agentId).containsExactly(a1);
    }

    @Test
    @DisplayName("nieprawidłowy wpis w zbiorze jest pomijany i usuwany (nie blokuje kolejki)")
    void malformedMemberIsDropped() {
        redis.opsForZSet().add(RedisAfterContactReturnQueue.DUE_KEY, "garbage-" + tenant, 1.0);

        queue.due(now, 10_000);

        assertThat(redis.opsForZSet().score(RedisAfterContactReturnQueue.DUE_KEY, "garbage-" + tenant)).isNull();
    }

    @Test
    @DisplayName("znacznik nogi telefonu jest związany z połączeniem: tylko to samo callId go zużywa, raz; WEB go kasuje")
    void phoneLegMarkerIsBoundToTheCall() {
        UUID agent = UUID.randomUUID();
        assertThat(queue.consumeMobileCallMark(tenant, agent, "CA1")).isFalse();

        queue.markCallLeg(tenant, agent, "CA1", true);
        assertThat(queue.consumeMobileCallMark(tenant, agent, "CA2")).as("another call").isFalse();
        assertThat(queue.consumeMobileCallMark(tenant, agent, null)).isFalse();
        assertThat(queue.consumeMobileCallMark(tenant, agent, "CA1")).isTrue();
        assertThat(queue.consumeMobileCallMark(tenant, agent, "CA1")).as("single use").isFalse();

        queue.markCallLeg(tenant, agent, "CA3", true);
        queue.markCallLeg(tenant, agent, "CA4", false); // the last dial went to the browser
        assertThat(queue.consumeMobileCallMark(tenant, agent, "CA3")).isFalse();
    }

    @Test
    @DisplayName("retryLater przesuwa wpis (nie dubluje go): niewymagalny do nowego terminu")
    void retryLaterMovesTheEntry() {
        UUID agent = UUID.randomUUID();
        queue.schedule(tenant, agent, now, now.plusSeconds(30));
        AfterContactReturnQueue.Entry entry = mine(now.plusSeconds(30)).get(0);

        queue.retryLater(entry, now.plusSeconds(90));

        assertThat(mine(now.plusSeconds(60))).isEmpty();
        assertThat(mine(now.plusSeconds(90))).singleElement().satisfies(e ->
                assertThat(e.dueAt()).isEqualTo(now.plusSeconds(90)));
    }

    @Test
    @DisplayName("znacznik ma TTL (nie wisi w nieskończoność)")
    void markerHasTtl() {
        UUID agent = UUID.randomUUID();
        queue.markCallLeg(tenant, agent, "CA1", true);

        Long ttl = redis.getExpire(RedisAfterContactReturnQueue.MARK_KEY.formatted(tenant, agent));

        assertThat(ttl).isNotNull().isPositive().isLessThanOrEqualTo(Duration.ofHours(2).toSeconds());
    }
}
