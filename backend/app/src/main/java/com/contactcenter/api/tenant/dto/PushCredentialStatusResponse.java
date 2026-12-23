package com.contactcenter.api.tenant.dto;

import com.contactcenter.domain.tenant.PushCredentialStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/** Push Credential status of a tenant (BE-351). Contains no secret and no credential SID. */
@Schema(description = "Status poświadczenia push FCM tenanta (bez sekretów i SID-ów)")
public record PushCredentialStatusResponse(

        @Schema(description = "Platforma poświadczenia (v1: tylko FCM)", example = "FCM")
        String platform,

        @Schema(description = "CONFIGURED = założone, MISSING = brak, ERROR = ostatnia próba zakładania nieudana, "
                + "UNKNOWN = nie udało się teraz odczytać statusu z Twilio (to nie jest błąd zakładania)",
                example = "CONFIGURED")
        String status,

        @Schema(description = "Czas ostatniego założenia/aktualizacji poświadczenia (UTC); null gdy nigdy")
        Instant provisionedAt,

        @Schema(description = "Konto Twilio trzymające poświadczenie: TENANT (własna konfiguracja) lub GLOBAL (fallback)",
                example = "TENANT")
        String account,

        @Schema(description = "Czy klucz FCM platformy jest skonfigurowany w środowisku (czy zakładanie jest możliwe)")
        boolean publisherKeyConfigured,

        @Schema(description = "Czy konto Twilio tenanta ma klucz API (można podpisać token Voice dla aplikacji mobilnej). "
                + "false = aplikacja mobilna niedostępna (TWILIO_APIKEY_MISSING); FE-202 powinien ostrzec")
        boolean signingKeyConfigured,

        @Schema(description = "Kod ostatniego błędu zakładania (gdy status = ERROR), np. TWILIO_20003 lub TWILIO_NO_RESPONSE")
        String lastErrorCode,

        @Schema(description = "Czas ostatniego błędu zakładania (UTC)")
        Instant lastErrorAt,

        @Schema(description = "Kod przejściowego błędu odczytu statusu (gdy status = UNKNOWN), np. TWILIO_20003")
        String statusReadErrorCode,

        @Schema(description = "Wynik wywołania zakładania: CREATED lub UPDATED; null przy odczycie statusu")
        String outcome
) {

    public static PushCredentialStatusResponse from(PushCredentialStatus status) {
        return new PushCredentialStatusResponse("FCM", status.state().name(), status.provisionedAt(),
                status.account().name(), status.publisherKeyConfigured(), status.signingKeyConfigured(),
                status.lastErrorCode(), status.lastErrorAt(), status.statusReadErrorCode(), status.outcome());
    }
}
