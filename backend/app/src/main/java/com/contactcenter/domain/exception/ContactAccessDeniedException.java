package com.contactcenter.domain.exception;

/**
 * An agent asked for data of, or tried to act on, a contact that is not assigned to them (BE-313, BE-315,
 * BE-316). Answered like any {@link InvalidOperationException} (HTTP 409), but it is an expected refusal (the
 * client often asks without knowing who owns the contact), so it is logged at DEBUG, not as a warning.
 */
public class ContactAccessDeniedException extends InvalidOperationException {

    public ContactAccessDeniedException(String message) {
        super(message);
    }
}
