package com.contactcenter.domain.voicebot;

import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Lets a WARN through at most once per interval PER TENANT, so that one noisy tenant cannot hide the warning of another
 * (BE-327/BE-328). Counts what was suppressed in between. Thread safe; bounded by the number of tenants.
 */
public final class PerTenantWarnLimiter {

    private static final class State {
        final AtomicLong lastNanos;
        final AtomicLong suppressed = new AtomicLong();

        State(long lastNanos) {
            this.lastNanos = new AtomicLong(lastNanos);
        }
    }

    private final Map<UUID, State> states = new ConcurrentHashMap<>();
    private final long intervalNanos;
    private final LongSupplier nanoTime;

    public PerTenantWarnLimiter(long intervalSeconds) {
        this(intervalSeconds, System::nanoTime);
    }

    PerTenantWarnLimiter(long intervalSeconds, LongSupplier nanoTime) {
        this.intervalNanos = TimeUnit.SECONDS.toNanos(intervalSeconds);
        this.nanoTime = nanoTime;
    }

    /** @return the number of occurrences suppressed since the last logged one when the caller may log now, else empty */
    public OptionalLong tryAcquire(UUID tenantId) {
        long now = nanoTime.getAsLong();
        State state = states.computeIfAbsent(tenantId, id -> new State(now - intervalNanos - 1));
        long last = state.lastNanos.get();
        if (now - last >= intervalNanos && state.lastNanos.compareAndSet(last, now)) {
            return OptionalLong.of(state.suppressed.getAndSet(0));
        }
        state.suppressed.incrementAndGet();
        return OptionalLong.empty();
    }
}
