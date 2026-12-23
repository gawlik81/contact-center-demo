package com.contactcenter.api.telephony;

import com.contactcenter.api.telephony.dto.MobileVoiceTokenRequest;
import com.contactcenter.api.telephony.dto.MobileVoiceTokenResponse;
import com.contactcenter.domain.mobiledevice.MobileVoiceTokenService;
import com.contactcenter.security.AccessTokenSessionResolver;
import com.contactcenter.security.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;


/**
 * Voice token for the mobile app (BE-352, EPIC-36). Authenticated, AGENT only; the web endpoint
 * {@code GET /api/telephony/voice-token} is a different controller and stays unchanged.
 */
@RestController
@RequestMapping("/api/telephony/voice-token/mobile")
@RequiredArgsConstructor
@PreAuthorize("hasRole('AGENT')")
@SecurityRequirement(name = "Bearer Authentication")
@Tag(name = "Twilio Voice SDK", description = "Generowanie Twilio Access Token dla Voice JS SDK oraz TwiML helper endpoints.")
public class MobileVoiceTokenController {

    private final MobileVoiceTokenService tokenService;
    private final AccessTokenSessionResolver sessionResolver;

    @PostMapping
    @Operation(summary = "Token Twilio Voice dla aplikacji mobilnej",
            description = """
                    Wydaje token (TTL 3600 s) wyłącznie dla własnego, aktywnego i żywego urządzenia powiązanego z bieżącą
                    sesją (claim sid). VoiceGrant: push_credential_sid (FCM), incoming allow, BEZ outgoing. Identity z
                    wiersza urządzenia (agent_<userId>_<8 znaków>). Token podpisany kontem Twilio, w którym leży Push
                    Credential. Nie zmienia kanału głosowego.
                    Błędy (pole code w ProblemDetail): 403 MOBILE_DEVICE_NOT_ACTIVE - brak żywego własnego urządzenia
                    (unieważnione, nieznane, martwa sesja, inna platforma) -> zarejestruj urządzenie ponownie;
                    403 MOBILE_DEVICE_SESSION_MISMATCH - urządzenie związane z inną sesją -> zarejestruj ponownie w tej
                    sesji; 403 MOBILE_APP_DISABLED - administrator wyłączył aplikację mobilną -> pokaż "wyłączona", NIE
                    rejestruj w pętli; 403 bez code - rola inna niż AGENT. 404 TWILIO_APIKEY_MISSING: konto bez API key;
                    409 PUSH_NOT_CONFIGURED: brak Push Credential; 422: nieobsługiwana platforma lub token bez sid;
                    502: chwilowa awaria Twilio przy ustalaniu Push Credential (konto globalne, brak w cache) ->
                    ponów z backoffem, nie rejestruj ponownie. Token Twilio nie jest odwoływalny: ważny do exp (TTL
                    3600 s) także po wylogowaniu; połączenia kieruje się wg stanu w bazie, nie wg rejestracji w Twilio.""",
            responses = {
                    @ApiResponse(responseCode = "200", description = "Token wydany"),
                    @ApiResponse(responseCode = "401", description = "Brak lub nieważny token dostępu"),
                    @ApiResponse(responseCode = "403", description = "code: MOBILE_DEVICE_NOT_ACTIVE | "
                            + "MOBILE_DEVICE_SESSION_MISMATCH | MOBILE_APP_DISABLED (bez code: rola inna niż AGENT)"),
                    @ApiResponse(responseCode = "404", description = "TWILIO_APIKEY_MISSING"),
                    @ApiResponse(responseCode = "409", description = "PUSH_NOT_CONFIGURED (i inne PUSH_*)"),
                    @ApiResponse(responseCode = "422", description = "Nieobsługiwana platforma lub token bez sid"),
                    @ApiResponse(responseCode = "502", description = "PUSH_PROVISIONING_FAILED / błąd odpytania Twilio "
                            + "(konto globalne, cache miss): ponów z backoffem")})
    public ResponseEntity<MobileVoiceTokenResponse> issue(@Valid @RequestBody MobileVoiceTokenRequest request,
                                                          HttpServletRequest httpRequest) {
        var issued = tokenService.issue(TenantContext.getTenantId(), TenantContext.getUserId(),
                sessionResolver.sessionIdOf(httpRequest), request.installationId(), request.platform());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new MobileVoiceTokenResponse(issued.token(), issued.identity(), issued.ttlSeconds(),
                        issued.expiresAt()));
    }
}
