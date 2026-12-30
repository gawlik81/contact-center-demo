package com.contactcenter.domain.telephony.ringfirst;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Ring-first settings (EPIC-36, BE-356/BE-357). Prefix {@code telephony.ring-first}.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "telephony.ring-first")
public class RingFirstProperties {

    /**
     * FALLBACK ring time (seconds), used only when the tenant's own value
     * ({@code tenant.mobile_ring_timeout_seconds}, 10-60, BE-357) is unavailable (an attempt stored before BE-357).
     * The effective value of an attempt is stored on it at creation and is what the provider {@code timeout} carries.
     */
    private int ringTimeoutSeconds = 30;

    /**
     * BE-360: how long the leg of an OUTBOUND call ({@code intent=outbound}, auto-accepted by the app) may stay
     * unanswered before the call is given up. Owner decision (2026-12-30): the default {@code 0} means the tenant's
     * {@code mobile_ring_timeout_seconds}, the same ring time as for incoming calls; a positive value overrides it for
     * all tenants. Note that Twilio adds a buffer of about 5 s to the {@code timeout} of an outbound leg.
     */
    private int outboundAnswerTimeoutSeconds = 0;

    /**
     * Margin after the attempt's ring time during which {@code ContactAssignmentMonitor} still leaves the contact
     * alone (callback delivery delay). After {@code ringTimeout + monitorSkipGrace} a leg without a terminal callback no
     * longer shields the contact: the monitor first RECONCILES it (fetches the leg from the provider) and only then
     * releases the contact (BE-357).
     */
    private Duration monitorSkipGrace = Duration.ofSeconds(15);

    /** How long an attempt (and the contact -> attempt pointer) stays in Redis; covers a late callback. */
    private Duration attemptTtl = Duration.ofHours(2);

    /**
     * Timeouts of the request that CREATES the agent leg. It runs on the routing listener thread, so it must not wait
     * for the SDK defaults (connect 10 s / read 30.5 s); a timeout here is an UNKNOWN outcome (the leg may exist), which
     * is handled without releasing the contact. The request is sent once (no SDK retry of a 5xx).
     */
    private Duration createConnectTimeout = Duration.ofSeconds(2);
    private Duration createReadTimeout = Duration.ofSeconds(3);

    /** Timeouts of the reconciliation fetch of a leg by SID (runs on the assignment monitor thread). */
    private Duration fetchConnectTimeout = Duration.ofSeconds(2);
    private Duration fetchReadTimeout = Duration.ofSeconds(3);

    /**
     * How many monitor passes a reconciliation may fail to reach the provider before the contact is released anyway
     * (the leg is then ended with {@code completed}, which also hangs up an answered call: see
     * {@code onContactReleased}).
     */
    private int reconcileMaxAttempts = 3;

    /** The longest time a leg of {@code ringTimeoutSeconds} may shield its contact from the assignment monitor. */
    public Duration monitorSkipMaxAge(int ringTimeoutSeconds) {
        return Duration.ofSeconds(ringTimeoutSeconds > 0 ? ringTimeoutSeconds : this.ringTimeoutSeconds)
                .plus(monitorSkipGrace);
    }

    /** The shield for the fallback ring time. */
    public Duration monitorSkipMaxAge() {
        return monitorSkipMaxAge(ringTimeoutSeconds);
    }
}
