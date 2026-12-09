package com.contactcenter.api.contact.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

/**
 * One transcript of a contact (BE-313). Nulls are part of the contract, so they are serialised although the
 * application omits them by default.
 */
@Schema(description = "Transcript of a contact")
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ContactTranscriptionResponse(

        UUID transcriptionId,

        @Schema(description = "VOICEBOT: conversation with the bot; RECORDING: transcript of the call recording")
        Source source,

        @Schema(description = "ISO 639-1 language code", example = "pl", nullable = true)
        String language,

        List<Segment> segments
) {

    public enum Source { VOICEBOT, RECORDING }

    public enum Speaker { BOT, CUSTOMER }

    @Schema(name = "ContactTranscriptionSegment")
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Segment(
            @Schema(description = "Null when the transcript does not tell speakers apart", nullable = true)
            Speaker speaker,
            String text
    ) {}
}
