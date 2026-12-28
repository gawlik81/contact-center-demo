package com.contactcenter.api.tenant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Request body of {@code PATCH /api/tenants/{id}/mobile-ring-timeout} (EPIC-36, BE-357).
 */
@Schema(description = "Czas dzwonienia telefonu agenta mobilnego")
public record UpdateMobileRingTimeoutRequest(

        @Schema(description = "Czas dzwonienia w sekundach, 10-60 (domyslnie 30). Po jego uplywie brak odpowiedzi: "
                + "kontakt trafia do innego agenta.", example = "30", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "mobileRingTimeoutSeconds jest wymagane")
        @Min(value = 10, message = "mobileRingTimeoutSeconds musi byc w zakresie 10-60")
        @Max(value = 60, message = "mobileRingTimeoutSeconds musi byc w zakresie 10-60")
        Integer mobileRingTimeoutSeconds

) {
}
