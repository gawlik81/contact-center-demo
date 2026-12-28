package com.contactcenter.domain.telephony.ringfirst;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Ring-first settings (EPIC-36, BE-356). Prefix {@code telephony.ring-first}.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "telephony.ring-first")
public class RingFirstProperties {

    /**
     * Seconds the provider rings the agent's phone before it gives up ({@code no-answer}). Set explicitly on the
     * created leg so that the bound below is deterministic (the provider default is 60 s).
     */
    private int ringTimeoutSeconds = 30;

    /**
     * Extra time after {@link #ringTimeoutSeconds} during which {@code ContactAssignmentMonitor} still leaves the
     * contact alone (callback delivery delay). After {@code ringTimeout + monitorSkipGrace} a leg without a terminal
     * callback no longer shields the contact: the monitor goes on as before BE-356 (re-sends, then re-queues and asks
     * for the leg to be ended). BE-357 replaces this safety net with its own no-callback timeout.
     */
    private Duration monitorSkipGrace = Duration.ofSeconds(30);

    /** How long an attempt (and the contact -> attempt pointer) stays in Redis; covers a late callback. */
    private Duration attemptTtl = Duration.ofHours(2);

    /** The longest time a leg may shield its contact from the assignment monitor. */
    public Duration monitorSkipMaxAge() {
        return Duration.ofSeconds(ringTimeoutSeconds).plus(monitorSkipGrace);
    }
}
