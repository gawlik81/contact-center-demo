package com.contactcenter.api.contact.dto;

import com.contactcenter.domain.contact.ContactHandoverData;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Schema(description = "IVR and voicebot data of a handed over contact (BE-345)")
public record ContactHandoverDataResponse(
        UUID contactId,
        @Schema(description = "bot_reason; absent when unknown") String reason,
        @Schema(description = "bot_summary; absent when unknown") String summary,
        @Schema(description = "Declared bot_input_variables by name") Map<String, String> ivrVariables,
        @Schema(description = "Declared bot_variables by key, without the bot_ prefix") Map<String, String> botVariables,
        Instant capturedAt,
        Instant updatedAt) {

    public static ContactHandoverDataResponse from(UUID contactId, ContactHandoverData data) {
        return new ContactHandoverDataResponse(contactId, data.reason(), data.summary(), data.ivrVariables(),
                data.botVariables(), data.capturedAt(), data.updatedAt());
    }
}
