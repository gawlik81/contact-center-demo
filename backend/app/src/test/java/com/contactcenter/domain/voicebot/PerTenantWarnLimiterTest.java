package com.contactcenter.domain.voicebot;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("PerTenantWarnLimiter (BE-327/BE-328)")
class PerTenantWarnLimiterTest {

    private final AtomicLong nanos = new AtomicLong(1_000_000_000_000L);
    private final PerTenantWarnLimiter limiter = new PerTenantWarnLimiter(30, nanos::get);

    @Test
    @DisplayName("limit jest per tenant: halasliwy tenant nie ukrywa ostrzezenia innego")
    void perTenant() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();

        assertThat(limiter.tryAcquire(a)).hasValue(0);
        assertThat(limiter.tryAcquire(a)).isEmpty();
        assertThat(limiter.tryAcquire(a)).isEmpty();
        assertThat(limiter.tryAcquire(b)).hasValue(0);
    }

    @Test
    @DisplayName("po uplywie interwalu ostrzezenie przechodzi i niesie liczbe pominietych")
    void reportsSuppressed() {
        UUID a = UUID.randomUUID();
        limiter.tryAcquire(a);
        limiter.tryAcquire(a);
        limiter.tryAcquire(a);

        nanos.addAndGet(31_000_000_000L);

        assertThat(limiter.tryAcquire(a)).hasValue(2);
    }
}
