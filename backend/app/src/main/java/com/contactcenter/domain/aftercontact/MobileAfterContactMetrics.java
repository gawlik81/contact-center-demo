package com.contactcenter.domain.aftercontact;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * Metrics of the server-side after-call work of mobile agents (BE-359). NO personal data and NO high-cardinality tags:
 * no tenant, agent or contact ids; the only tags are bounded values.
 *
 * <ul>
 *   <li>{@value #CALL_ENDED}: a mobile call ended, tag {@code result} = {@code after_contact} | {@code available}
 *       (ACW time 0) | {@code skipped} (the agent was no longer BUSY);</li>
 *   <li>{@value #AUTO_RETURNED}: agents returned to AVAILABLE after the ACW time;</li>
 *   <li>{@value #RETURN_SKIPPED}: due returns that changed nothing (the agent had moved on: manual change, BREAK,
 *       OFFLINE, a newer call);</li>
 *   <li>{@value #RETURN_FAILED}: due returns that failed and stay queued for the next tick;</li>
 *   <li>{@value #SCHEDULE_FAILED}: the return could not be scheduled (Redis); the agent then goes straight to
 *       AVAILABLE instead of risking AFTER_CONTACT forever.</li>
 *   <li>{@value #DROPPED}: entries given up after failing for longer than the retry age (the agent stays in
 *       AFTER_CONTACT until they change status by hand): alert on this one;</li>
 *   <li>{@value #NOT_BUSY}: a completed call whose agent was not BUSY (the completed-before-BUSY race of ring-first, or
 *       an implied answer on an ended leg): the agent is left as they are.</li>
 * </ul>
 */
@Component
public class MobileAfterContactMetrics {

    public static final String CALL_ENDED = "mobile.aftercontact.call_ended";
    public static final String AUTO_RETURNED = "mobile.aftercontact.auto_returned";
    public static final String RETURN_SKIPPED = "mobile.aftercontact.return_skipped";
    public static final String RETURN_FAILED = "mobile.aftercontact.return_failed";
    public static final String SCHEDULE_FAILED = "mobile.aftercontact.schedule_failed";
    public static final String DROPPED = "mobile.aftercontact.dropped";
    public static final String NOT_BUSY = "mobile.aftercontact.not_busy";

    private final MeterRegistry registry;

    public MobileAfterContactMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void callEnded(String result) {
        Counter.builder(CALL_ENDED).tag("result", result).register(registry).increment();
    }

    public void autoReturned() {
        Counter.builder(AUTO_RETURNED).register(registry).increment();
    }

    public void returnSkipped() {
        Counter.builder(RETURN_SKIPPED).register(registry).increment();
    }

    public void returnFailed() {
        Counter.builder(RETURN_FAILED).register(registry).increment();
    }

    public void dropped() {
        Counter.builder(DROPPED).register(registry).increment();
    }

    public void notBusy() {
        Counter.builder(NOT_BUSY).register(registry).increment();
    }

    public void scheduleFailed() {
        Counter.builder(SCHEDULE_FAILED).register(registry).increment();
    }
}
