package com.contactcenter.domain.exception;

import java.util.UUID;

/**
 * A user-facing write of personal data (notes, remote address, channel metadata) was refused because the contact's
 * data subject has been anonymised ({@code contact.anonymized_at IS NOT NULL}, BE-314/BE-374). Answered as HTTP 409 with
 * {@code error=CONTACT_ANONYMIZED} (the {@link InvalidOperationException} mapping). The message carries the contact id
 * only - never the refused values.
 */
public class ContactAnonymizedException extends InvalidOperationException {

    /** Machine-readable code exposed as the {@code error} property of the problem+json body. */
    public static final String CODE = "CONTACT_ANONYMIZED";

    public ContactAnonymizedException(UUID contactId) {
        super(CODE, "Kontakt został zanonimizowany, zapis danych jest niedozwolony: " + contactId);
    }
}
