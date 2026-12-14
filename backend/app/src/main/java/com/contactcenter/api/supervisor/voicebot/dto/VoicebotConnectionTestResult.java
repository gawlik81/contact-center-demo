package com.contactcenter.api.supervisor.voicebot.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** Result of "test connection" (BE-330): codes only, never a message or body of the provider. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record VoicebotConnectionTestResult(

        boolean success,

        @Schema(description = "null when success=true", nullable = true)
        ErrorCode errorCode,

        @Schema(description = "Only with success=true: BURST_ENABLED, QUEUEING_ENABLED, AGENT_LIMIT_BELOW_OURS, "
                + "NO_POST_CALL_WEBHOOK, TRANSCRIPT_EVENT_MISSING")
        List<String> warnings,

        @Schema(description = "Only with NOT_CONFIGURED: agentId and/or apiKey")
        List<String> missing,

        @Schema(description = "Our own advice in Polish (UNAUTHORIZED, region change without a key); never provider text",
                nullable = true)
        String hint
) {

    public enum ErrorCode {
        NOT_CONFIGURED, UNAUTHORIZED, AGENT_NOT_FOUND, TIMEOUT, UNREACHABLE, RATE_LIMITED, UNKNOWN
    }

    static final String UNAUTHORIZED_HINT = "ElevenLabs odrzucił klucz: sprawdź klucz API, jego uprawnienia (odczyt "
            + "agentów) oraz region konta - klucz działa tylko w swoim regionie.";
    static final String OTHER_REGION_HINT = "Zapisany klucz należy do innego regionu - wpisz klucz API dla wybranego "
            + "regionu.";

    public static VoicebotConnectionTestResult ok(List<String> warnings) {
        return new VoicebotConnectionTestResult(true, null, List.copyOf(warnings), List.of(), null);
    }

    public static VoicebotConnectionTestResult failed(ErrorCode errorCode) {
        return new VoicebotConnectionTestResult(false, errorCode, List.of(), List.of(),
                errorCode == ErrorCode.UNAUTHORIZED ? UNAUTHORIZED_HINT : null);
    }

    public static VoicebotConnectionTestResult notConfigured(List<String> missing, boolean otherRegion) {
        return new VoicebotConnectionTestResult(false, ErrorCode.NOT_CONFIGURED, List.of(), List.copyOf(missing),
                otherRegion ? OTHER_REGION_HINT : null);
    }
}
