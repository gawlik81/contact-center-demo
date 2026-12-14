package com.contactcenter.domain.exception;

/**
 * An agent asked for the transcripts of a contact that is not assigned to them (BE-313). Answered like any
 * {@link InvalidOperationException} (HTTP 409), but it is an expected refusal: the contact details ask for the
 * transcripts on their own, so it is not logged as a warning.
 */
public class TranscriptAccessDeniedException extends InvalidOperationException {

    public TranscriptAccessDeniedException(String message) {
        super(message);
    }
}
