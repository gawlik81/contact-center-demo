package com.contactcenter.domain.telephony.ringfirst;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Metrics of ring-first (BE-357). NO personal data and NO high-cardinality tags: no tenant, agent, contact or leg ids;
 * the only tags are bounded enums ({@link AgentLegOutcome}, reconcile result, callback status class). Per-attempt
 * detail is in the (PII-free) log lines.
 *
 * <ul>
 *   <li>{@value #TIME_TO_RINGING}: time from creating the attempt to the provider's {@code ringing} callback;</li>
 *   <li>{@value #LEGS_UNANSWERED}: attempts that ended without the agent taking the call, tags {@code outcome} and
 *       {@code ringed} (whether the phone ever rang: an unreachable phone does not ring);</li>
 *   <li>{@value #RECONCILE}: reconciliation passes of the assignment monitor, tag {@code result};</li>
 *   <li>{@value #CALLBACK_FAILED}: status callbacks that failed to apply and were answered 5xx. The provider's retry of
 *       such a callback is NOT guaranteed (unverified), so every one is an alarm: the attempt is only settled by
 *       the reconciliation.</li>
 * </ul>
 */
@Component
public class RingFirstMetrics {

    public static final String TIME_TO_RINGING = "ringfirst.time_to_ringing";
    public static final String LEGS_UNANSWERED = "ringfirst.legs.unanswered";
    public static final String RECONCILE = "ringfirst.reconcile";
    public static final String CALLBACK_FAILED = "ringfirst.callback.failed";

    private final MeterRegistry registry;

    public RingFirstMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void timeToRinging(Duration elapsed) {
        Timer.builder(TIME_TO_RINGING).description("Time from creating the ring-first attempt to ringing")
                .publishPercentileHistogram().register(registry).record(elapsed.isNegative() ? Duration.ZERO : elapsed);
    }

    public void unanswered(AgentLegOutcome outcome, boolean ringed) {
        Counter.builder(LEGS_UNANSWERED).tag("outcome", outcome.name()).tag("ringed", Boolean.toString(ringed))
                .register(registry).increment();
    }

    public void reconcile(String result) {
        Counter.builder(RECONCILE).tag("result", result).register(registry).increment();
    }

    /** @param statusClass {@code state-changing} or {@code progress}: bounded, never the raw provider text */
    public void callbackFailed(String statusClass) {
        Counter.builder(CALLBACK_FAILED).tag("status_class", statusClass).register(registry).increment();
    }
}
