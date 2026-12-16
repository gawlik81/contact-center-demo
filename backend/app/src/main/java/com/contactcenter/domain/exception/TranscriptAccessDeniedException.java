package com.contactcenter.domain.exception;

/**
 * An agent asked for the transcripts of a contact that is not assigned to them (BE-313). Same refusal as
 * {@link ContactAccessDeniedException} (HTTP 409); kept as a subtype so the transcript case stays identifiable.
 */
public class TranscriptAccessDeniedException extends ContactAccessDeniedException {

    public TranscriptAccessDeniedException(String message) {
        super(message);
    }
}
