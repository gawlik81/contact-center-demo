package com.contactcenter.domain.email;

import com.contactcenter.domain.exception.BusinessValidationException;
import com.contactcenter.domain.exception.CrossTenantAccessException;
import com.contactcenter.domain.exception.ResourceNotFoundException;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.SendFailedException;
import org.eclipse.angus.mail.util.MailConnectException;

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
                    || cause instanceof EmailEncryptionService.EmailEncryptionException
                    || cause instanceof AuthenticationFailedException
                    || cause instanceof MailConnectException
                    || isRejectedWithoutDelivery(cause);
        }
        return false;
    }

    /** The server refused every recipient (or the data) and accepted the message for none of them. */
    private static boolean isRejectedWithoutDelivery(Throwable cause) {
        return cause instanceof SendFailedException sf
                && (sf.getValidSentAddresses() == null || sf.getValidSentAddresses().length == 0);
    }
}
