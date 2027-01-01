package com.contactcenter.domain.telephony;

import com.contactcenter.domain.websocket.WebSocketEventBroadcaster;
import com.contactcenter.support.RedisTestContainer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** FE-226 on a real Redis. */
@DisplayName("AgentAnswerClaims (Redis)")
class AgentAnswerClaimsRedisTest {

    private final StringRedisTemplate redis = RedisTestContainer.stringTemplate();
    private final AgentAnswerClaims claims = new AgentAnswerClaims(redis, mock(WebSocketEventBroadcaster.class));
    private final UUID tenant = UUID.randomUUID();
    private final UUID agent = UUID.randomUUID();

    @Test
    @DisplayName("answer and reject exclude each other until released; the fact is per agent and call")
    void exclusion() {
        AgentAnswerClaims.Claim answer = claims.claimAnswer(tenant, agent, "c1").orElseThrow();
        assertThat(claims.claimReject(tenant, agent, "c1")).isEmpty();
        assertThat(claims.claimReject(tenant, UUID.randomUUID(), "c1")).isPresent();
        assertThat(claims.claimReject(tenant, agent, "c2")).isPresent();
        answer.release();

        AgentAnswerClaims.Claim reject = claims.claimReject(tenant, agent, "c1").orElseThrow();
        assertThat(claims.claimAnswer(tenant, agent, "c1")).isEmpty();
        reject.release();
        assertThat(claims.claimAnswer(tenant, agent, "c1")).isPresent();
    }

    @Test
    @DisplayName("a second tab failing to answer does not release the first one's claim or confirmed answer")
    void twoTabs() {
        AgentAnswerClaims.Claim first = claims.claimAnswer(tenant, agent, "c1").orElseThrow();
        AgentAnswerClaims.Claim second = claims.claimAnswer(tenant, agent, "c1").orElseThrow();
        second.release();
        assertThat(claims.claimReject(tenant, agent, "c1")).isEmpty();
        assertThat(claims.isAnswered(tenant, agent, "c1")).as("still in flight").isFalse();

        first.confirm(null);
        AgentAnswerClaims.Claim third = claims.claimAnswer(tenant, agent, "c1").orElseThrow();
        third.release();

        assertThat(claims.claimReject(tenant, agent, "c1")).isEmpty();
        assertThat(redis.getExpire("call-answer-claim:" + tenant + ":" + agent + ":c1"))
                .isGreaterThan(Duration.ofHours(23).toSeconds());
    }

    @Test
    @DisplayName("BE-471: the first confirmation's attempt id is kept, also for a second instance; none stays none")
    void attemptId() {
        AgentAnswerClaims other = new AgentAnswerClaims(redis, mock(WebSocketEventBroadcaster.class));
        AgentAnswerClaims.Claim failed = claims.claimAnswer(tenant, agent, "c1").orElseThrow();
        failed.release();
        assertThat(claims.attemptIdForRead(tenant, agent, "c1")).isNull();

        assertThat(claims.claimAnswer(tenant, agent, "c1").orElseThrow().confirm("a")).isEqualTo("a");
        assertThat(other.claimAnswer(tenant, agent, "c1").orElseThrow().confirm("b")).isEqualTo("a");
        assertThat(other.recordAnswered(tenant, agent, "c1")).isEqualTo("a");
        assertThat(other.attemptIdForRead(tenant, agent, "c0", "c1")).isEqualTo("a");
        assertThat(redis.getExpire("call-answer-attempt-claim:" + tenant + ":" + agent + ":c1"))
                .isGreaterThan(Duration.ofHours(23).toSeconds());

        claims.claimAnswer(tenant, agent, "c3").orElseThrow().confirmRefused();
        assertThat(claims.isAnswered(tenant, agent, "c3")).isTrue();
        assertThat(claims.attemptIdForRead(tenant, agent, "c3")).isNull();
        assertThat(claims.claimAnswer(tenant, agent, "c3").orElseThrow().confirm("c")).isEqualTo("c");

        assertThat(claims.claimAnswer(tenant, agent, "c2").orElseThrow().confirm(null)).isNull();
        assertThat(claims.claimAnswer(tenant, agent, "c2").orElseThrow().confirm("b")).isNull();
        assertThat(claims.attemptIdForRead(tenant, agent, "c2")).isNull();
    }

    @Test
    @DisplayName("a pending token of a dead instance is not an answer and expires")
    void deadInstance() {
        claims.claimAnswer(tenant, agent, "c1").orElseThrow();

        assertThat(claims.isAnswered(tenant, agent, "c1")).isFalse();
        assertThat(redis.getExpire("call-answer-claim:" + tenant + ":" + agent + ":c1"))
                .isBetween(1L, Duration.ofMinutes(5).toSeconds());
    }

    @Test
    @DisplayName("an answer on the phone during a reject is recorded and survives the reject")
    void recordedDuringReject() {
        AgentAnswerClaims.Claim reject = claims.claimReject(tenant, agent, "c1").orElseThrow();
        claims.recordAnswered(tenant, agent, "c1");
        reject.release();

        assertThat(claims.isAnswered(tenant, agent, "c1")).isTrue();
        assertThat(claims.claimReject(tenant, agent, "c1")).isEmpty();
    }

    @Test
    @DisplayName("a Redis failure makes the read false, not an error")
    void readSurvivesRedisFailure() {
        StringRedisTemplate broken = mock(StringRedisTemplate.class);
        org.mockito.Mockito.when(broken.opsForSet()).thenThrow(new IllegalStateException("redis down"));

        assertThat(new AgentAnswerClaims(broken, mock(WebSocketEventBroadcaster.class))
                .isAnsweredForRead(tenant, agent, "c1")).isFalse();
    }

    @Test
    @DisplayName("concurrent answer and reject are never both granted")
    void neverBoth() {
        for (int i = 0; i < 50; i++) {
            String ref = "race-" + i;
            CyclicBarrier start = new CyclicBarrier(2);
            CompletableFuture<Boolean> answer = async(start, () -> claims.claimAnswer(tenant, agent, ref));
            CompletableFuture<Boolean> reject = async(start, () -> claims.claimReject(tenant, agent, ref));

            assertThat(answer.join()).isNotEqualTo(reject.join());
        }
    }

    private static CompletableFuture<Boolean> async(CyclicBarrier start,
                                                    Supplier<Optional<AgentAnswerClaims.Claim>> claim) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                start.await();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            return claim.get().isPresent();
        });
    }
}
