package com.contactcenter.api.telephony;

import com.contactcenter.api.telephony.dto.MobileVoiceTokenRequest;
import com.contactcenter.api.telephony.dto.MobileVoiceTokenResponse;
import com.contactcenter.domain.mobiledevice.MobileVoiceTokenService;
import com.contactcenter.security.JwtParser;
import com.contactcenter.security.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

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

    private static final String BEARER_PREFIX = "Bearer ";

    private final MobileVoiceTokenService tokenService;
    private final JwtParser jwtParser;

    @PostMapping
    @Operation(summary = "Token Twilio Voice dla aplikacji mobilnej",
            description = """
                    Wydaje token (TTL 3600 s) wyłącznie dla własnego, aktywnego i żywego urządzenia powiązanego z bieżącą
                    sesją (claim sid). VoiceGrant: push_credential_sid (FCM), incoming allow, BEZ outgoing. Identity z
                    wiersza urządzenia (agent_<userId>_<8 znaków>). Token podpisany kontem Twilio, w którym leży Push
                    Credential. Nie zmienia kanału głosowego. 403: urządzenie nieaktywne/unieważnione/cudze lub inna
                    sesja; 404 TWILIO_APIKEY_MISSING: konto bez API key; 409 PUSH_NOT_CONFIGURED: brak Push Credential;
                    422: nieobsługiwana platforma lub token bez sid.""",
            responses = {
                    @ApiResponse(responseCode = "200", description = "Token wydany"),
                    @ApiResponse(responseCode = "403", description = "Urządzenie nieaktywne lub niepowiązane z sesją"),
                    @ApiResponse(responseCode = "404", description = "TWILIO_APIKEY_MISSING"),
                    @ApiResponse(responseCode = "409", description = "PUSH_NOT_CONFIGURED"),
                    @ApiResponse(responseCode = "422", description = "Nieobsługiwana platforma")})
    public ResponseEntity<MobileVoiceTokenResponse> issue(@Valid @RequestBody MobileVoiceTokenRequest request,
                                                          HttpServletRequest httpRequest) {
        var issued = tokenService.issue(TenantContext.getTenantId(), TenantContext.getUserId(),
                sessionIdOf(httpRequest), request.installationId(), request.platform());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new MobileVoiceTokenResponse(issued.token(), issued.identity(), issued.ttlSeconds(),
                        issued.expiresAt()));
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
