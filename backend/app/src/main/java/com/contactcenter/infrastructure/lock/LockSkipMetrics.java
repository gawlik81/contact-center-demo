package com.contactcenter.infrastructure.lock;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Counter of passes SKIPPED because the per-campaign / per-queue lock was held elsewhere (BE-173).
 *
 * <p>Metric {@value #METRIC}, tag {@code type} = {@value #TYPE_DIALER} | {@value #TYPE_ROUTING}. Deliberately NO
 * {@code tenantId}/{@code campaignId}/{@code queueId} tags: their cardinality is unbounded (every tenant, every
 * campaign) and would blow up the time-series store; per-entity detail is in the DEBUG log of the skipping pass.
 * The raw counter feeds the dashboard of BE-183.
 */
@Component
public class LockSkipMetrics {

    public static final String METRIC = "scheduler.lock.skipped";
    public static final String TYPE_DIALER = "dialer";
    public static final String TYPE_ROUTING = "routing";

    /**
     * A call was placed but its Redis state could not be saved (record moved out of DIALING). BE-238: tag {@code source}
     * ({@value #SOURCE_DIALER} | {@value #SOURCE_MANUAL} | {@value #SOURCE_CALLBACK}).
     */
    public static final String METRIC_CALL_STATE_LOST = "dialer.call_state_lost";
    /**
     * Dialer reaper: DIALING records without a live call released to NO_ANSWER / NOT_REACHED (never PENDING). BE-238: tag {@code source} =
     * {@value #SOURCE_MANUAL} (campaign {@code dialer_type = MANUAL}) | {@value #SOURCE_DIALER} (progressive claim) |
     * {@value #SOURCE_CALLBACK} (record released after a stuck PROCESSING callback, BE-237) |
     * {@value #SOURCE_CALLBACK_COMPLETED} (record left DIALING after its callback finished, BE-265). Sum over the tag for the total.
     */
    public static final String METRIC_CALL_OUTCOME_UNKNOWN = "dialer.call_outcome_unknown";
    public static final String METRIC_DIALING_REAPED = "dialer.orphaned_dialing.reaped";

    /**
     * BE-230: an assignment lost the race for an agent - the agent already holds a voice contact / DIALING record
     * (REAL contention only). Tag {@code source}.
     */
    public static final String METRIC_AGENT_CONTENTION = "agent.assignment.contention";
    /**
     * BE-230 S6: an assignment skipped an agent for a reason that is NOT contention. Tags {@code source} and
     * {@code reason} ({@value #REASON_STATUS_CHANGED} | {@value #REASON_LOCK_TIMEOUT}).
     */
    public static final String METRIC_AGENT_SKIPPED = "agent.assignment.skipped";
    /**
     * BE-237: callbacks stuck in PROCESSING reset by the reaper. Tag {@code outcome}: {@value #OUTCOME_COMPLETED}
     * (a contact carries the callback id, the call was placed) | {@value #OUTCOME_FAILED} (no contact: marked FAILED,
     * never retried automatically - a second call to the customer is the worse failure; V154 allows the status).
     */
    public static final String METRIC_CALLBACK_RESET = "callback.processing.reset";
    public static final String OUTCOME_COMPLETED = "completed";
    public static final String OUTCOME_FAILED = "failed";
    public static final String SOURCE_ROUTING = "routing";
    public static final String SOURCE_DIALER = "dialer";
    public static final String SOURCE_CALLBACK = "callback";
    public static final String SOURCE_MANUAL = "manual";
    /**
     * BE-232: sources of {@link #METRIC_CALL_STATE_LOST} / {@link #METRIC_CALL_LOOKUP} that are not dialer paths:
     * the Twilio adapter (lost {@code create()} response) and the orphaned-DIALING reaper.
     */
    public static final String SOURCE_ADAPTER = "adapter";
    public static final String SOURCE_REAPER = "reaper";
    /**
     * BE-232: Twilio lookup "does the call exist" on the uncertain path. Tags {@code source}
     * ({@value #SOURCE_ADAPTER} | {@value #SOURCE_REAPER}) and {@code result} (FOUND | NOT_FOUND | UNKNOWN).
     */
    public static final String METRIC_CALL_LOOKUP = "dialer.call_lookup";
    /**
     * BE-265: only for {@link #METRIC_DIALING_REAPED} - a campaign record left in DIALING (no owner) after its callback
     * already finished (crash between the contact INSERT and the Redis keys), released by the reaper.
     */
    public static final String SOURCE_CALLBACK_COMPLETED = "callback_completed";
    /** The agent was no longer AVAILABLE when the dialer claimed (status changed between trigger and claim). */
    public static final String REASON_STATUS_CHANGED = "status_changed";
    /** The per-agent lock was not obtained within the lock timeout (stuck holder). */
    public static final String REASON_LOCK_TIMEOUT = "lock_timeout";

    private static final List<String> SOURCES = List.of(SOURCE_ROUTING, SOURCE_DIALER, SOURCE_CALLBACK, SOURCE_MANUAL);
    /** Sources valid for {@link #METRIC_DIALING_REAPED}: the common ones plus {@link #SOURCE_CALLBACK_COMPLETED}. */
    private static final List<String> REAPED_SOURCES = List.of(SOURCE_ROUTING, SOURCE_DIALER, SOURCE_CALLBACK,
            SOURCE_MANUAL, SOURCE_CALLBACK_COMPLETED);
    private static final List<String> STATE_LOST_SOURCES = List.of(SOURCE_ROUTING, SOURCE_DIALER, SOURCE_CALLBACK,
            SOURCE_MANUAL, SOURCE_ADAPTER, SOURCE_REAPER);
    private static final List<String> LOOKUP_SOURCES = List.of(SOURCE_ADAPTER, SOURCE_REAPER);
    private static final List<String> LOOKUP_RESULTS = List.of("FOUND", "NOT_FOUND", "UNKNOWN");
    private static final List<String> REASONS = List.of(REASON_STATUS_CHANGED, REASON_LOCK_TIMEOUT);

    private final Map<String, Counter> agentContention = new HashMap<>();
    private final Map<String, Counter> agentSkipped = new HashMap<>();
    private final Counter dialerSkipped;
    private final Counter routingSkipped;
    private final Map<String, Counter> callStateLost = new HashMap<>();
    private final Map<String, Counter> callOutcomeUnknown = new HashMap<>();
    private final Map<String, Counter> callLookup = new HashMap<>();
    private final Map<String, Counter> dialingReaped = new HashMap<>();
    private final Counter callbackResetCompleted;
    private final Counter callbackResetFailed;

    public LockSkipMetrics(MeterRegistry meterRegistry) {
        for (String source : SOURCES) {
            agentContention.put(source, meterRegistry.counter(METRIC_AGENT_CONTENTION, "source", source));
            callOutcomeUnknown.put(source, meterRegistry.counter(METRIC_CALL_OUTCOME_UNKNOWN, "source", source));
            for (String reason : REASONS) {
                agentSkipped.put(source + '/' + reason,
                        meterRegistry.counter(METRIC_AGENT_SKIPPED, "source", source, "reason", reason));
            }
        }
        for (String source : STATE_LOST_SOURCES) {
            callStateLost.put(source, meterRegistry.counter(METRIC_CALL_STATE_LOST, "source", source));
        }
        for (String source : LOOKUP_SOURCES) {
            for (String result : LOOKUP_RESULTS) {
                callLookup.put(source + '/' + result,
                        meterRegistry.counter(METRIC_CALL_LOOKUP, "source", source, "result", result));
            }
        }
        for (String source : REAPED_SOURCES) {
            dialingReaped.put(source, meterRegistry.counter(METRIC_DIALING_REAPED, "source", source));
        }
        this.dialerSkipped = meterRegistry.counter(METRIC, "type", TYPE_DIALER);
        this.routingSkipped = meterRegistry.counter(METRIC, "type", TYPE_ROUTING);
        this.callbackResetCompleted = meterRegistry.counter(METRIC_CALLBACK_RESET, "outcome", OUTCOME_COMPLETED);
        this.callbackResetFailed = meterRegistry.counter(METRIC_CALLBACK_RESET, "outcome", OUTCOME_FAILED);
    }

    /** Increments the skip counter for the given type (counters are registered once, no per-call lookup). */
    public void recordSkipped(String type) {
        (TYPE_DIALER.equals(type) ? dialerSkipped : routingSkipped).increment();
    }

    /** BE-230: raw counter of real contention - the agent was taken by another path (no per-entity tags). */
    public void recordAgentContention(String source) {
        agentContention.get(source).increment();
    }

    /** BE-230 S6: agent skipped for a non-contention {@code reason} ({@code REASON_*}); source = {@code SOURCE_*}. */
    public void recordAgentSkipped(String source, String reason) {
        agentSkipped.get(source + '/' + reason).increment();
    }

    /** BE-232: one Twilio existence lookup; {@code result} = FOUND | NOT_FOUND | UNKNOWN. */
    public void recordCallLookup(String source, String result) {
        counter(callLookup, source + '/' + result).increment();
    }

    /** @param source {@code SOURCE_DIALER} | {@code SOURCE_MANUAL} | {@code SOURCE_CALLBACK} | {@code SOURCE_ADAPTER} | {@code SOURCE_REAPER} */
    public void recordCallStateLost(String source) {
        counter(callStateLost, source).increment();
    }

    /** R1 (BE-238): {@code initiateCall} failed with an unknown outcome (the call may exist). */
    public void recordCallOutcomeUnknown(String source) {
        counter(callOutcomeUnknown, source).increment();
    }

    private static Counter counter(Map<String, Counter> counters, String source) {
        Counter counter = source == null ? null : counters.get(source);
        if (counter == null) {
            throw new IllegalArgumentException("Unknown metric source: " + source);
        }
        return counter;
    }

    /** @param source {@code SOURCE_MANUAL} | {@code SOURCE_DIALER} | {@code SOURCE_CALLBACK} | {@code SOURCE_CALLBACK_COMPLETED} */
    public void recordDialingReaped(String source, int count) {
        counter(dialingReaped, source).increment(count);
    }

    /** BE-237: stuck PROCESSING callbacks reset by the reaper, per outcome ({@code OUTCOME_*}). */
    public void recordCallbackReset(String outcome, int count) {
        (OUTCOME_FAILED.equals(outcome) ? callbackResetFailed : callbackResetCompleted).increment(count);
    }
}
