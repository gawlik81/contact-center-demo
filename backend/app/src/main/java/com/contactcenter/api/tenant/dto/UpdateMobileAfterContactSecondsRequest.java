package com.contactcenter.api.tenant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Request body of {@code PATCH /api/tenants/{id}/mobile-after-contact-seconds} (EPIC-36, BE-359).
 */
@Schema(description = "Czas pracy po rozmowie agenta mobilnego")
public record UpdateMobileAfterContactSecondsRequest(

        @Schema(description = "Czas w sekundach, 0-600 (domyslnie 30). Po jego uplywie od konca rozmowy serwer "
                + "przywraca agenta mobilnego na AVAILABLE; 0 = od razu.", example = "30",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "mobileAfterContactSeconds jest wymagane")
        @Min(value = 0, message = "mobileAfterContactSeconds musi byc w zakresie 0-600")
        @Max(value = 600, message = "mobileAfterContactSeconds musi byc w zakresie 0-600")
        Integer mobileAfterContactSeconds

) {
}
