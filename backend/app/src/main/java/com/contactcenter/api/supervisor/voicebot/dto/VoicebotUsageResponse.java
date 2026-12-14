package com.contactcenter.api.supervisor.voicebot.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Usage of the tenant's voicebot limit (BE-329). No personal data, no call identifiers, no numbers of other tenants.
 * Every field is always present (explicit null), except {@code providerLiveCount}.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record VoicebotUsageResponse(
        @Schema(description = "false: liczniki (Redis) chwilowo niedostępne; pola liczników są wtedy null")
        boolean available,
        @Schema(description = "false: bot wyłączony globalnie przez platformę")
        boolean platformEnabled,
        @Schema(description = "false: tenant nie ma zapisanej konfiguracji")
        boolean configured,
        @Schema(description = "Przełącznik bota z konfiguracji tenanta")
        boolean enabled,
        @Schema(description = "Rozmowy z botem w toku", nullable = true)
        Long activeCalls,
        @Schema(description = "Limit tenanta; null = bez limitu (lub brak konfiguracji), 0 = bot wstrzymany", nullable = true)
        Integer maxConcurrentCalls,
        @Schema(description = "min(limit tenanta, sufit platformy); null = żadnego z nich", nullable = true)
        Integer effectiveMaxConcurrentCalls,
        @Schema(description = "Osiągnięty sufit platformy", nullable = true)
        Boolean globalCeilingReached,
        @Schema(description = "Rozmowy pominięte dziś (doba UTC) z powodu limitu lub pauzy", nullable = true)
        Long skippedToday,
        @Schema(description = "Jak wyżej, 7 dni UTC łącznie z dziś", nullable = true)
        Long skippedLast7Days,
        @Schema(description = "Rozmowy w toku wg ElevenLabs (orientacyjnie); pole nieobecne, gdy niedostępne")
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Long providerLiveCount) {
}
