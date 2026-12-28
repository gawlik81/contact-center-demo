package com.contactcenter.api.mobiledevice;

import com.contactcenter.api.mobiledevice.dto.MobileDeviceResponse;
import com.contactcenter.api.mobiledevice.dto.RegisterMobileDeviceRequest;
import com.contactcenter.domain.mobiledevice.MobileDeviceService;
import com.contactcenter.domain.mobiledevice.RegisterMobileDeviceCommand;
import com.contactcenter.security.AccessTokenSessionResolver;
import com.contactcenter.security.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Registration of the agent's mobile device (BE-350, EPIC-36). Only the {@code AGENT} role, and only in a tenant with
 * {@code mobile_app_enabled}; both endpoints act on the CALLER's own device (user and tenant come from the token).
 *
 * <p>Both endpoints are authenticated (not public).
 */
@Slf4j
@RestController
@RequestMapping("/api/agent/me/mobile-devices")
@RequiredArgsConstructor
@PreAuthorize("hasRole('AGENT')")
@SecurityRequirement(name = "Bearer Authentication")
@Tag(name = "Agent Mobile Devices", description = "Rejestracja urządzeń mobilnych agenta (aplikacja mobilna)")
public class AgentMobileDeviceController {

    private final MobileDeviceService mobileDeviceService;
    private final AccessTokenSessionResolver sessionResolver;

    @PutMapping("/{installationId}")
    @Operation(summary = "Zarejestruj urządzenie mobilne (idempotentnie)",
            description = """
                    Rejestruje urządzenie bieżącego agenta i wiąże je z jego sesją logowania (rodzina refresh, claim
                    sid). Jedno aktywne urządzenie na agenta: poprzednie urządzenie agenta oraz wiersze innych agentów
                    z tym samym installationId (współdzielony telefon) są unieważniane. Ponowna rejestracja po
                    unieważnieniu reaktywuje ten sam wiersz z tą samą identity. 403 z polem code: MOBILE_APP_DISABLED
                    (tenant bez włączonej aplikacji mobilnej) albo MOBILE_ROLE_NOT_ALLOWED (konto nie jest aktywnym
                    agentem tenanta); 422: nieobsługiwana platforma lub token bez sid.""",
            responses = {
                    @ApiResponse(responseCode = "200", description = "Urządzenie zarejestrowane"),
                    @ApiResponse(responseCode = "403", description = "ProblemDetail z polem code: "
                            + "MOBILE_APP_DISABLED (aplikacja wyłączona w tenancie, nie rejestruj ponownie) albo "
                            + "MOBILE_ROLE_NOT_ALLOWED (to nie agent)")})
    public ResponseEntity<MobileDeviceResponse> register(@PathVariable UUID installationId,
                                                         @Valid @RequestBody RegisterMobileDeviceRequest request,
                                                         HttpServletRequest httpRequest) {
        UUID tenantId = TenantContext.getTenantId();
        UUID userId = TenantContext.getUserId();
        var device = mobileDeviceService.register(new RegisterMobileDeviceCommand(tenantId, userId, installationId,
                request.platform(), sessionResolver.sessionIdOf(httpRequest), request.appVersion(), request.osVersion(),
                request.deviceModel()));
        return ResponseEntity.ok(MobileDeviceResponse.from(device));
    }

    @PostMapping("/{installationId}/heartbeat")
    @Operation(summary = "Sygnał obecności aplikacji (powrót na pierwszy plan)",
            description = """
                    Odświeża last_seen_at własnego urządzenia (BE-358). Aplikacja wywołuje to przy każdym powrocie na
                    pierwszy plan i okresowo, gdy działa; zapis jest ograniczany po stronie serwera (domyślnie raz na
                    60 s), więc wywołanie jest tanie. Agent mobilny jest obecny, dopóki ostatni sygnał jest młodszy niż
                    limit ciszy tenanta (domyślnie 8 h); po nim system przełącza go na OFFLINE. Bez WebSocketu.
                    Heartbeat NIE przywraca statusu po OFFLINE z powodu ciszy: agent musi sam ustawić status.
                    204 także gdy zapis został pominięty przez ograniczenie; 403 z code MOBILE_DEVICE_NOT_ACTIVE, gdy
                    urządzenie nie jest aktywne (zarejestruj je ponownie).""",
            responses = {
                    @ApiResponse(responseCode = "204", description = "Sygnał przyjęty"),
                    @ApiResponse(responseCode = "403", description = "ProblemDetail z polem code: "
                            + "MOBILE_DEVICE_NOT_ACTIVE (zarejestruj urządzenie ponownie)")})
    public ResponseEntity<Void> heartbeat(@PathVariable UUID installationId) {
        mobileDeviceService.heartbeat(TenantContext.getTenantId(), TenantContext.getUserId(), installationId);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{installationId}")
    @Operation(summary = "Wyrejestruj własne urządzenie mobilne",
            description = "Unieważnia urządzenie bieżącego agenta o tym installationId i przełącza kanał głosowy na WEB. "
                    + "Idempotentne (204 także gdy urządzenia nie ma); cudzego urządzenia nie da się wyrejestrować.",
            responses = {
                    @ApiResponse(responseCode = "204", description = "Urządzenie wyrejestrowane lub nie istniało"),
                    @ApiResponse(responseCode = "403", description = "ProblemDetail z polem code: "
                            + "MOBILE_ROLE_NOT_ALLOWED (konto nie jest aktywnym agentem tenanta)")})
    public ResponseEntity<Void> unregister(@PathVariable UUID installationId) {
        mobileDeviceService.unregister(TenantContext.getTenantId(), TenantContext.getUserId(), installationId);
        return ResponseEntity.noContent().build();
    }
}
