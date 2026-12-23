package com.contactcenter.api.mobiledevice;

import com.contactcenter.api.mobiledevice.dto.MobileDeviceResponse;
import com.contactcenter.api.mobiledevice.dto.RegisterMobileDeviceRequest;
import com.contactcenter.domain.mobiledevice.MobileDeviceService;
import com.contactcenter.domain.mobiledevice.RegisterMobileDeviceCommand;
import com.contactcenter.security.JwtParser;
import com.contactcenter.security.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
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

    private static final String BEARER_PREFIX = "Bearer ";

    private final MobileDeviceService mobileDeviceService;
    private final JwtParser jwtParser;

    @PutMapping("/{installationId}")
    @Operation(summary = "Zarejestruj urządzenie mobilne (idempotentnie)",
            description = """
                    Rejestruje urządzenie bieżącego agenta i wiąże je z jego sesją logowania (rodzina refresh, claim
                    sid). Jedno aktywne urządzenie na agenta: poprzednie urządzenie agenta oraz wiersze innych agentów
                    z tym samym installationId (współdzielony telefon) są unieważniane. Ponowna rejestracja po
                    unieważnieniu reaktywuje ten sam wiersz z tą samą identity. 403: rola inna niż AGENT albo tenant bez
                    włączonej aplikacji mobilnej; 422: nieobsługiwana platforma lub token bez sid.""",
            responses = {@ApiResponse(responseCode = "200", description = "Urządzenie zarejestrowane")})
    public ResponseEntity<MobileDeviceResponse> register(@PathVariable UUID installationId,
                                                         @Valid @RequestBody RegisterMobileDeviceRequest request,
                                                         HttpServletRequest httpRequest) {
        UUID tenantId = TenantContext.getTenantId();
        UUID userId = TenantContext.getUserId();
        var device = mobileDeviceService.register(new RegisterMobileDeviceCommand(tenantId, userId, installationId,
                request.platform(), sessionIdOf(httpRequest), request.appVersion(), request.osVersion(),
                request.deviceModel()));
        return ResponseEntity.ok(MobileDeviceResponse.from(device));
    }

    @DeleteMapping("/{installationId}")
    @Operation(summary = "Wyrejestruj własne urządzenie mobilne",
            description = "Unieważnia urządzenie bieżącego agenta o tym installationId i przełącza kanał głosowy na WEB. "
                    + "Idempotentne (204 także gdy urządzenia nie ma); cudzego urządzenia nie da się wyrejestrować.",
            responses = {@ApiResponse(responseCode = "204", description = "Urządzenie wyrejestrowane lub nie istniało")})
    public ResponseEntity<Void> unregister(@PathVariable UUID installationId) {
        mobileDeviceService.unregister(TenantContext.getTenantId(), TenantContext.getUserId(), installationId);
        return ResponseEntity.noContent().build();
    }

    /** Claim {@code sid} of the (already verified) access token of this request; {@code null} when it has none. */
    private UUID sessionIdOf(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (!StringUtils.hasText(header) || !header.startsWith(BEARER_PREFIX)) {
            return null;
        }
        JwtParser.JwtClaims claims = jwtParser.parseQuiet(header.substring(BEARER_PREFIX.length()).trim());
        return claims == null ? null : claims.sessionId();
    }
}
