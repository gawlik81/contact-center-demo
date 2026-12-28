package com.contactcenter.api.tenant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Request body of {@code PATCH /api/tenants/{id}/mobile-presence-max-silence} (EPIC-36, BE-358).
 */
@Schema(description = "Maksymalny czas ciszy aplikacji mobilnej agenta")
public record UpdateMobilePresenceMaxSilenceRequest(

        @Schema(description = "Limit w minutach, 15-1440 (domyslnie 480). Po jego uplywie bez sygnalu z aplikacji agent "
                + "mobilny przechodzi na OFFLINE.", example = "480", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "mobilePresenceMaxSilenceMinutes jest wymagane")
        @Min(value = 15, message = "mobilePresenceMaxSilenceMinutes musi byc w zakresie 15-1440")
        @Max(value = 1440, message = "mobilePresenceMaxSilenceMinutes musi byc w zakresie 15-1440")
        Integer mobilePresenceMaxSilenceMinutes

) {
}
