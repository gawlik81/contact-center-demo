package com.contactcenter.infrastructure.lock;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("LockSkipMetrics - tagi source (BE-238)")
class LockSkipMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final LockSkipMetrics metrics = new LockSkipMetrics(registry);

    @Test
    @DisplayName("znany source zwieksza licznik z tagiem")
    void knownSourceIncrementsTaggedCounter() {
        metrics.recordCallStateLost(LockSkipMetrics.SOURCE_MANUAL);
        metrics.recordCallOutcomeUnknown(LockSkipMetrics.SOURCE_MANUAL);
        metrics.recordDialingReaped(LockSkipMetrics.SOURCE_CALLBACK, 3);

        assertThat(registry.get(LockSkipMetrics.METRIC_CALL_STATE_LOST).tag("source", "manual").counter().count())
                .isEqualTo(1.0);
        assertThat(registry.get(LockSkipMetrics.METRIC_CALL_OUTCOME_UNKNOWN).tag("source", "manual").counter().count())
                .isEqualTo(1.0);
        assertThat(registry.get(LockSkipMetrics.METRIC_DIALING_REAPED).tag("source", "callback").counter().count())
                .isEqualTo(3.0);
    }

    @Test
    @DisplayName("BE-265: source=callback_completed ważny tylko dla orphaned_dialing.reaped")
    void callbackCompletedSourceIsValidOnlyForDialingReaped() {
        metrics.recordDialingReaped(LockSkipMetrics.SOURCE_CALLBACK_COMPLETED, 2);

        assertThat(registry.get(LockSkipMetrics.METRIC_DIALING_REAPED).tag("source", "callback_completed")
                .counter().count()).isEqualTo(2.0);
        assertThatThrownBy(() -> metrics.recordCallStateLost(LockSkipMetrics.SOURCE_CALLBACK_COMPLETED))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("nieznany / null source -> czytelny IllegalArgumentException, nie NPE")
    void unknownSourceIsRejectedClearly() {
        assertThatThrownBy(() -> metrics.recordCallStateLost("nope")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> metrics.recordCallOutcomeUnknown(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> metrics.recordDialingReaped("nope", 1)).isInstanceOf(IllegalArgumentException.class);
    }
}
