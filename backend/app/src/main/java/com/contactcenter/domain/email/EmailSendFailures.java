package com.contactcenter.domain.email;

import com.contactcenter.domain.exception.BusinessValidationException;
import com.contactcenter.domain.exception.CrossTenantAccessException;
import com.contactcenter.domain.exception.ResourceNotFoundException;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.SendFailedException;

/**
 * Classifies a failed outbound e-mail request for idempotency (BE-391): did the message certainly NOT leave?
 *
 * <p>Only those failures qualify, because only then may a retry with the same {@code Idempotency-Key} send. The other
 * failures (an SMTP error after the data was handed over, a timeout, a database error after the send, a failed commit)
 * may have delivered the message, so the key is kept as "outcome unknown" and a retry is not repeated.
 */
public final class EmailSendFailures {

    private EmailSendFailures() {
    }

    /** @return true when the failure happened before any SMTP data was sent */
    public static boolean certainlyNotSent(RuntimeException e) {
        // Decided by PHASE first: whatever the type, a failure after the SMTP server accepted the message is final.
        if (e instanceof EmailSendService.EmailPostSendFailureException) {
            return false;
        }
        if (e instanceof ResourceNotFoundException
                || e instanceof BusinessValidationException
                || e instanceof EmailAttachmentAccessDeniedException
                || e instanceof CrossTenantAccessException) {
            return true; // rejected by validation before SMTP
        }
        if (e instanceof EmailSendService.EmailSendException) {
            Throwable cause = e.getCause();
            // no cause: no SMTP account / password cannot be decrypted (both before SMTP);
            // login or connection failure: the server never got the message
            return cause == null
                    || cause instanceof EmailSendServiceImpl.EmailNotSentException // connect phase (BE-401)
                    || cause instanceof EmailEncryptionService.EmailEncryptionException
                    || cause instanceof AuthenticationFailedException
                    || isRejectedWithoutDelivery(cause);
        }
        return false;
    }

    /**
     * The server refused every recipient and accepted none. A rejection after DATA arrives with the recipients accepted
     * at RCPT as valid-sent, so it is NOT matched here (unknown outcome, conservative).
     */
    private static boolean isRejectedWithoutDelivery(Throwable cause) {
        return cause instanceof SendFailedException sf
                && !hasIoCause(sf) // an I/O failure (timeout, reset) is not a server answer: unknown outcome
                && (sf.getValidSentAddresses() == null || sf.getValidSentAddresses().length == 0);
    }

    private static boolean hasIoCause(Throwable t) {
        for (Throwable c = t.getCause(); c != null && c != c.getCause(); c = c.getCause()) {
            if (c instanceof java.io.IOException) {
                return true;
            }
        }
        return false;
    }
}
