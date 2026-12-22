package com.contactcenter.domain.email;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Startup check of the BE-401 invariant: {@code idempotency.stale-after} must be greater than
 * {@code connect + read + write} SMTP timeouts, otherwise a retry could meet a still running first request whose
 * IN_PROGRESS row already counts as abandoned (false OUTCOME_UNKNOWN). The application does not start when violated.
 *
 * <p>The sum is the contract, not a hard bound: the read limit applies to every server reply, so a server that
 * answers each command just in time could stretch one send beyond it. The default margin (5 min vs 70 s) covers the
 * handful of replies of one SMTP transaction; a deployment that raises the timeouts must raise stale-after too.
 */
@Component
public class SmtpTimeoutsValidator {

    public SmtpTimeoutsValidator(SmtpTimeouts timeouts,
                                 @Value("${idempotency.stale-after:PT5M}") Duration staleAfter) {
        validate(timeouts, staleAfter);
    }

    /** @throws IllegalStateException when {@code staleAfter} is not strictly greater than the sum of the limits */
    static void validate(SmtpTimeouts timeouts, Duration staleAfter) {
        if (staleAfter == null || staleAfter.compareTo(timeouts.sum()) <= 0) {
            throw new IllegalStateException("idempotency.stale-after (" + staleAfter + ") must be greater than the sum"
                    + " of email.smtp.connect-timeout + read-timeout + write-timeout (" + timeouts.sum() + ")."
                    + " Raise idempotency.stale-after (IDEMPOTENCY_STALE_AFTER) or lower the SMTP timeouts.");
        }
    }
}
