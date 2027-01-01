package com.contactcenter.api.telephony.dto;

import com.contactcenter.api.contact.dto.ContactResponse;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

/**
 * Response of {@code POST /api/telephony/calls/{callId}/answer}: the fields of {@link ContactResponse}, flat, plus
 * the attempt id of the first confirmed answer (BE-471).
 *
 * @param contact             the agent's contact
 * @param answeredByAttemptId {@code X-Answer-Attempt-Id} of the FIRST confirmed answer; absent when that answer
 *                            carried none
 */
public record AnswerCallResponse(
        @JsonUnwrapped ContactResponse contact,
        @JsonInclude(JsonInclude.Include.NON_NULL) String answeredByAttemptId
) {
}
