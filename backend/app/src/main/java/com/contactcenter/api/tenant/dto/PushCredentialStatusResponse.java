package com.contactcenter.api.tenant.dto;

import com.contactcenter.domain.tenant.PushCredentialStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/** Push Credential status of a tenant (BE-351). Contains no secret and no credential SID. */
@Schema(description = "Status poswiadczenia push FCM tenanta (bez sekretow i SID-ow)")
public record PushCredentialStatusResponse(

        @Schema(description = "Platforma poswiadczenia (v1: tylko FCM)", example = "FCM")
        String platform,

        @Schema(description = "CONFIGURED = zalozone, MISSING = brak, ERROR = ostatnia proba zakladania nieudana",
                example = "CONFIGURED")
        String status,

        @Schema(description = "Czas ostatniego zalozenia/aktualizacji poswiadczenia (UTC); null gdy nigdy")
        Instant provisionedAt,

        @Schema(description = "Konto Twilio trzymajace poswiadczenie: TENANT (wlasna konfiguracja) lub GLOBAL (fallback)",
                example = "TENANT")
        String account,

        @Schema(description = "Czy klucz FCM platformy jest skonfigurowany w srodowisku (czy zakladanie jest mozliwe)")
        boolean publisherKeyConfigured,

        @Schema(description = "Kod ostatniego bledu (gdy status = ERROR), np. TWILIO_20003 lub TWILIO_NO_RESPONSE")
        String lastErrorCode,

        @Schema(description = "Czas ostatniego bledu (UTC)")
        Instant lastErrorAt,

        @Schema(description = "Wynik wywolania zakladania: CREATED lub UPDATED; null przy odczycie statusu")
        String outcome
) {

    public static PushCredentialStatusResponse from(PushCredentialStatus status) {
        return new PushCredentialStatusResponse("FCM", status.state().name(), status.provisionedAt(),
                status.account().name(), status.publisherKeyConfigured(), status.lastErrorCode(),
                status.lastErrorAt(), status.outcome());
    }
}
