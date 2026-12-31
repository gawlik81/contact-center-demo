package com.contactcenter.domain.telephony.ringfirst;

import com.contactcenter.support.RedisTestContainer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** {@link RedisAgentLegStore} on a REAL Redis: round trip, contact pointer, TTL and the atomic compare-and-set. */
@DisplayName("RedisAgentLegStore na prawdziwym Redis (BE-356)")
class RedisAgentLegStoreTest {

    private final StringRedisTemplate redis = RedisTestContainer.stringTemplate();
    private final RingFirstProperties properties = new RingFirstProperties();
    private final RedisAgentLegStore store = new RedisAgentLegStore(redis, properties);

    private static AgentLeg newLeg() {
        return AgentLeg.builder().attemptId(UUID.randomUUID()).tenantId(UUID.randomUUID())
                .contactId(UUID.randomUUID()).agentId(UUID.randomUUID()).status(AgentLegStatus.DIALING)
                .createdAt(Instant.parse("2026-12-27T10:00:00Z")).build();
    }

    @Test
    @DisplayName("BE-360: proba wychodzaca pod obserwacja - zwracana dopiero po terminie, do usuniecia")
    void outboundWatchRoundTrip() {
        redis.delete(RedisAgentLegStore.OUTBOUND_WATCH_KEY);
        var watch = new AgentLegStore.OutboundWatch(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        Instant due = Instant.parse("2026-12-30T10:00:00Z");

        store.watchOutbound(watch, due);

        assertThat(store.dueOutbound(due.minusSeconds(1), 10)).isEmpty();
        // another instance (or the same one after a restart) sees it
        assertThat(new RedisAgentLegStore(redis, properties).dueOutbound(due, 10)).containsExactly(watch);
        store.unwatchOutbound(watch);
        assertThat(store.dueOutbound(due, 10)).isEmpty();
    }

    @Test
    @DisplayName("create + find: pola puste wracają jako null, wersja 0")
    void roundTrip() {
        AgentLeg leg = newLeg();

        store.create(leg);

        AgentLeg loaded = store.find(leg.attemptId()).orElseThrow();
        assertThat(loaded).isEqualTo(leg.toBuilder().version(0).build());
        assertThat(loaded.legSid()).isNull();
        assertThat(loaded.lastSequence()).isNull();
        assertThat(loaded.outcome()).isNull();
    }

    @Test
    @DisplayName("BE-357: nowe pola (ringTimeoutSeconds, dispositionStage, reconcileAttempts) przechodza round-trip i zmiane przez CAS")
    void newFieldsRoundTrip() {
        AgentLeg leg = newLeg().toBuilder().ringTimeoutSeconds(45).dispositionStage(1).reconcileAttempts(2)
                .orphanEndPending(true).takeover(true).build();

        store.create(leg);

        AgentLeg loaded = store.find(leg.attemptId()).orElseThrow();
        assertThat(loaded.ringTimeoutSeconds()).isEqualTo(45);
        assertThat(loaded.dispositionStage()).isEqualTo(1);
        assertThat(loaded.reconcileAttempts()).isEqualTo(2);
        assertThat(loaded.orphanEndPending()).isTrue();
        assertThat(loaded.takeover()).isTrue();
        assertThat(store.compareAndSet(0, loaded.toBuilder().dispositionStage(2).reconcileAttempts(3).build()))
                .isTrue();
        AgentLeg updated = store.find(leg.attemptId()).orElseThrow();
        assertThat(updated.dispositionStage()).isEqualTo(2);
        assertThat(updated.reconcileAttempts()).isEqualTo(3);
        assertThat(updated.ringTimeoutSeconds()).isEqualTo(45);
    }

    @Test
    @DisplayName("BE-357: proba zapisana przed zmiana (bez nowych pol) czyta sie jako 0 / 0 / 0 (zgodnosc wsteczna)")
    void legacyEntryWithoutNewFieldsReadsAsZero() {
        AgentLeg leg = newLeg();
        store.create(leg);
        redis.opsForHash().delete(RedisAgentLegStore.LEG_KEY.formatted(leg.attemptId()), "ringTimeoutSeconds",
                "dispositionStage", "reconcileAttempts", "takeover");

        AgentLeg loaded = store.find(leg.attemptId()).orElseThrow();
        assertThat(loaded.ringTimeoutSeconds()).isZero();
        assertThat(loaded.dispositionStage()).isZero();
        assertThat(loaded.reconcileAttempts()).isZero();
        assertThat(loaded.takeover()).as("BE-433").isFalse();
    }

    @Test
    @DisplayName("wskaźnik kontaktu -> bieżąca próba; nowa próba tego samego kontaktu go przejmuje")
    void contactPointerFollowsLatestAttempt() {
        AgentLeg first = newLeg();
        AgentLeg second = first.toBuilder().attemptId(UUID.randomUUID()).build();

        store.create(first);
        assertThat(store.findCurrentByContact(first.tenantId(), first.contactId()).orElseThrow().attemptId())
                .isEqualTo(first.attemptId());
        store.create(second);

        assertThat(store.findCurrentByContact(first.tenantId(), first.contactId()).orElseThrow().attemptId())
                .isEqualTo(second.attemptId());
        assertThat(store.find(first.attemptId())).isPresent();
        assertThat(store.findCurrentByContact(UUID.randomUUID(), first.contactId())).isEmpty();
    }

    @Test
    @DisplayName("klucze mają TTL")
    void keysExpire() {
        AgentLeg leg = newLeg();
        store.create(leg);

        assertThat(redis.getExpire(RedisAgentLegStore.LEG_KEY.formatted(leg.attemptId()), TimeUnit.SECONDS))
                .isBetween(1L, properties.getAttemptTtl().toSeconds());
        assertThat(redis.getExpire(RedisAgentLegStore.CONTACT_KEY.formatted(leg.tenantId(), leg.contactId()),
                TimeUnit.SECONDS)).isBetween(1L, properties.getAttemptTtl().toSeconds());
    }

    @Test
    @DisplayName("create nadpisuje cały hash atomowo (brak resztek starego rekordu), a completeOnEnd przechodzi przez CAS")
    void createIsAtomicAndCompleteOnEndRoundTrips() {
        AgentLeg leg = newLeg();
        store.create(leg.toBuilder().legSid("CA_STALE").build());
        store.create(leg);
        assertThat(store.find(leg.attemptId()).orElseThrow().legSid()).isNull();

        assertThat(store.compareAndSet(0, leg.toBuilder().endRequested(true).completeOnEnd(true).build())).isTrue();

        AgentLeg loaded = store.find(leg.attemptId()).orElseThrow();
        assertThat(loaded.completeOnEnd()).isTrue();
        assertThat(loaded.endRequested()).isTrue();
        assertThat(redis.getExpire(RedisAgentLegStore.LEG_KEY.formatted(leg.attemptId()), TimeUnit.SECONDS))
                .isPositive();
    }

    @Test
    @DisplayName("compareAndSet: dobra wersja zapisuje i podnosi wersję; stara wersja jest odrzucona")
    void compareAndSetChecksVersion() {
        AgentLeg leg = newLeg();
        store.create(leg);

        AgentLeg ringing = leg.toBuilder().status(AgentLegStatus.RINGING).legSid("CA0001").lastSequence(1L)
                .ringingAt(Instant.parse("2026-12-27T10:00:02Z")).build();
        assertThat(store.compareAndSet(0, ringing)).isTrue();
        assertThat(store.compareAndSet(0, leg.toBuilder().status(AgentLegStatus.ENDED).build()))
                .as("stara wersja").isFalse();

        AgentLeg loaded = store.find(leg.attemptId()).orElseThrow();
        assertThat(loaded.version()).isEqualTo(1);
        assertThat(loaded.status()).isEqualTo(AgentLegStatus.RINGING);
        assertThat(loaded.legSid()).isEqualTo("CA0001");
        assertThat(loaded.lastSequence()).isEqualTo(1L);
        assertThat(loaded.ringingAt()).isEqualTo(ringing.ringingAt());
    }

    @Test
    @DisplayName("compareAndSet na nieistniejącej próbie (wygasła): false, nic nie powstaje")
    void compareAndSetOnMissingAttempt() {
        AgentLeg gone = newLeg();

        assertThat(store.compareAndSet(0, gone)).isFalse();
        assertThat(store.find(gone.attemptId())).isEmpty();
    }

    @Test
    @DisplayName("wyścig na tej samej wersji: dokładnie jeden zapis wygrywa")
    void exactlyOneWriterWins() throws Exception {
        AgentLeg leg = newLeg();
        store.create(leg);
        int writers = 8;
        AtomicInteger winners = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(writers);
        try {
            for (int i = 0; i < writers; i++) {
                String sid = "CA" + i;
                pool.submit(() -> {
                    start.await();
                    if (store.compareAndSet(0, leg.toBuilder().legSid(sid).build())) {
                        winners.incrementAndGet();
                    }
                    return null;
                });
            }
            start.countDown();
        } finally {
            pool.shutdown();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(winners.get()).isEqualTo(1);
        assertThat(store.find(leg.attemptId()).orElseThrow().version()).isEqualTo(1);
    }

    @Test
    @DisplayName("Duration TTL z właściwości jest respektowane")
    void ttlComesFromProperties() {
        properties.setAttemptTtl(Duration.ofSeconds(5));
        AgentLeg leg = newLeg();

        store.create(leg);

        assertThat(redis.getExpire(RedisAgentLegStore.LEG_KEY.formatted(leg.attemptId()), TimeUnit.SECONDS))
                .isBetween(1L, 5L);
    }
}
