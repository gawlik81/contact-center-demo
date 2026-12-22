package com.contactcenter.domain.email;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Startup check of the BE-401 invariant: {@code idempotency.stale-after} must be greater than
 * {@code connect + read + write} SMTP timeouts, otherwise a retry could meet a still running first request whose
 * IN_PROGRESS row already counts as abandoned (false OUTCOME_UNKNOWN). The application does not start when violated.
 *
 * <p>Budget: {@code connect + 12 x read + write} ({@link SmtpTimeouts#MAX_REPLIES}, the replies of one full
 * TLS/AUTH/MAIL/RCPT/DATA/end transaction). The limits are per reply and per blocked write, and {@code stale-after}
 * also covers attachment download and database work. Exceeding it never causes a duplicate: the retry only gets a
 * false 409 OUTCOME_UNKNOWN. Defaults: 10 + 12 x 15 + 30 = 220 s < 300 s.
 */
@Component
public class SmtpTimeoutsValidator {

    public SmtpTimeoutsValidator(SmtpTimeouts timeouts,
                                 @Value("${idempotency.stale-after}") Duration staleAfter) {
        validate(timeouts, staleAfter);
    }

    /** @throws IllegalStateException when {@code staleAfter} is not strictly greater than the sum of the limits */
    static void validate(SmtpTimeouts timeouts, Duration staleAfter) {
        if (staleAfter == null || staleAfter.compareTo(timeouts.sum()) <= 0) {
            throw new IllegalStateException("idempotency.stale-after (" + staleAfter + ") must be greater than the budget"
                    + " of email.smtp.connect-timeout + " + SmtpTimeouts.MAX_REPLIES + " x read-timeout + write-timeout (" + timeouts.sum() + ")."
                    + " Raise idempotency.stale-after (IDEMPOTENCY_STALE_AFTER) or lower the SMTP timeouts.");
        }
    }
}
