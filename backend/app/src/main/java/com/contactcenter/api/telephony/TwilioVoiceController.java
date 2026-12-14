package com.contactcenter.api.telephony;

import com.contactcenter.domain.tenant.TenantTwilioConfigDecrypted;
import com.contactcenter.domain.tenant.TenantTwilioConfigService;
import com.contactcenter.infrastructure.config.TwilioProperties;
import com.contactcenter.security.TenantContext;
import com.twilio.jwt.accesstoken.AccessToken;
import com.twilio.jwt.accesstoken.VoiceGrant;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.util.StringUtils;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

/**
 * Kontroler Twilio Voice SDK – generowanie Access Token i TwiML dla hold music.
 *
 * <p>Endpoint {@code GET /api/telephony/voice-token} zwraca Twilio Access Token
 * z {@link VoiceGrant}, który jest wymagany przez Twilio Voice JS SDK w przeglądarce
 * agenta do rejestracji urządzenia i odbioru połączeń przychodzących.
 *
 * <p>Endpoint {@code GET /api/telephony/hold-music} zwraca TwiML z komunikatem
 * oczekiwania – zastępuje zewnętrzny serwis twimlets.com jako {@code waitUrl}
 * w konferencji Twilio.
 */
@Slf4j
@RestController
@RequestMapping("/api/telephony")
@RequiredArgsConstructor
@Tag(name = "Twilio Voice SDK",
        description = "Generowanie Twilio Access Token dla Voice JS SDK oraz TwiML helper endpoints.")
public class TwilioVoiceController {

    /** TTL tokenu Voice SDK w sekundach (1 godzina). */
    private static final int VOICE_TOKEN_TTL_SECONDS = 3600;

    /** Prefix kluczy statystyk kolejek w Redis. Pełny klucz: {@code cache:queue:stats:{queueId}}. */
    private static final String QUEUE_STATS_KEY_PREFIX = "cache:queue:stats:";

    @Value("${app.hold-music-url:}")
    private String holdMusicUrl;

    @Value("${app.base-url:http://localhost:8080}")
    private String appBaseUrl;

    private final TwilioProperties twilioProperties;
    private final RedisTemplate<String, Object> redisTemplate;
    private final TenantTwilioConfigService tenantTwilioConfigService;

    // =========================================================================
    // Voice Token
    // =========================================================================

    /**
     * Generuje Twilio Access Token z {@link VoiceGrant} dla zalogowanego agenta.
     *
     * <p>Token jest wymagany przez Twilio Voice JS SDK do rejestracji urządzenia
     * ({@code Device.register()}) i odbioru połączeń przychodzących do identity
     * {@code agent-{userId}}.
     *
     * <p>Identity agenta to {@code agent-{userId}} – musi być zgodne z wartością
     * używaną przez {@code TwilioTelephonyAdapter.dialAgentIntoConference()},
     * który tworzy połączenie do {@code client:agent-{userId}}.
     *
     * @return JSON z polami {@code token} (JWT) i {@code identity} (agent identity)
     */
    @GetMapping("/features")
    // SUPER_ADMIN: the tenant edit dialog of the platform panel reads this non-sensitive flag to decide
    // whether to show the per-tenant status callback field (without it every open ended in a 403 toast).
    @PreAuthorize("hasAnyRole('AGENT', 'SUPERVISOR', 'ADMIN', 'SUPER_ADMIN')")
    @SecurityRequirement(name = "Bearer Authentication")
    @Operation(summary = "Feature flags modułu telefonii")
    public ResponseEntity<Map<String, Object>> getFeatureFlags() {
        return ResponseEntity.ok(Map.of(
                "perTenantCallbackUrlEnabled", twilioProperties.isPerTenantCallbackUrlEnabled()
        ));
    }

    @GetMapping("/voice-token")
    @PreAuthorize("hasAnyRole('AGENT', 'SUPERVISOR', 'ADMIN')")
    @SecurityRequirement(name = "Bearer Authentication")
    @Operation(
            summary = "Generuj Twilio Access Token dla Voice JS SDK",
            description = """
                    Zwraca Twilio Access Token z VoiceGrant dla zalogowanego agenta.
                    Token jest wymagany przez Twilio Voice JS SDK w przeglądarce agenta
                    do rejestracji urządzenia i odbioru połączeń przychodzących.
                    Identity agenta: agent-{userId}.
                    TTL tokenu: 3600 sekund (1 godzina).
                    """,
            responses = {
                    @ApiResponse(responseCode = "200", description = "Token wygenerowany pomyślnie"),
                    @ApiResponse(responseCode = "403", description = "Brak JWT lub niewystarczająca rola"),
                    @ApiResponse(responseCode = "404", description = "Brak konfiguracji Twilio dla tenanta")
            }
    )
    public ResponseEntity<Map<String, String>> getVoiceToken() {
        UUID userId = TenantContext.getUserId();
        UUID tenantId = TenantContext.getTenantId();
        String identity = "agent-" + userId.toString();

        log.debug("[TwilioVoice] Generowanie Access Token dla identity={}, tenant={}", identity, tenantId);

        TenantTwilioConfigDecrypted perTenantConfig = tenantTwilioConfigService
                .getDecryptedConfig(tenantId)
                .orElse(null);

        String accountSid   = resolve(perTenantConfig != null ? perTenantConfig.accountSid()   : null, twilioProperties.getAccountSid());
        String apiKeySid    = resolve(perTenantConfig != null ? perTenantConfig.apiKeySid()    : null, twilioProperties.getApiKeySid());
        String apiKeySecret = resolve(perTenantConfig != null ? perTenantConfig.apiKeySecret() : null, twilioProperties.getApiKeySecret());
        String twimlAppSid  = resolve(perTenantConfig != null ? perTenantConfig.twimlAppSid()  : null, twilioProperties.getTwimlAppSid());

        log.debug("[TwilioVoice] Używam {} konfiguracji Twilio dla tenant={}",
                perTenantConfig != null ? "per-tenant" : "globalnej", tenantId);

        if (!StringUtils.hasText(accountSid)) {
            log.info("[TwilioVoice] Brak konfiguracji Twilio (accountSid) dla tenant={} – Voice SDK wyłączony", tenantId);
            return ResponseEntity.status(404).<Map<String, String>>body(Map.of("code", "TWILIO_NOT_CONFIGURED"));
        }
        if (!StringUtils.hasText(apiKeySid) || !StringUtils.hasText(apiKeySecret)) {
            log.warn("[TwilioVoice] Konfiguracja Twilio dla tenant={} nie zawiera API Key (apiKeySid/apiKeySecret) – " +
                    "Voice SDK wyłączony. Dodaj API Key w konsoli Twilio i uzupełnij konfigurację tenanta.", tenantId);
            return ResponseEntity.status(404).<Map<String, String>>body(Map.of("code", "TWILIO_APIKEY_MISSING"));
        }

        VoiceGrant grant = new VoiceGrant();
        grant.setOutgoingApplicationSid(twimlAppSid);
        grant.setIncomingAllow(true);

        AccessToken token = new AccessToken.Builder(
                accountSid,
                apiKeySid,
                apiKeySecret != null ? apiKeySecret.getBytes(StandardCharsets.UTF_8) : new byte[0]
        )
                .identity(identity)
                .ttl(VOICE_TOKEN_TTL_SECONDS)
                .grant(grant)
                .build();

        String jwt = token.toJwt();
        log.info("[TwilioVoice] Access Token wygenerowany dla identity={}, tenant={}", identity, tenantId);

        return ResponseEntity.ok(Map.of(
                "token", jwt,
                "identity", identity
        ));
    }

    private static String resolve(String perTenant, String global) {
        return StringUtils.hasText(perTenant) ? perTenant : global;
    }

    // =========================================================================
    // Hold Music (waitUrl fallback)
    // =========================================================================

    /**
     * Zwraca TwiML z komunikatem oczekiwania i szacowanym czasem oczekiwania (EWT) – zastępuje zewnętrzny twimlets.com.
     *
     * <p>Używany jako {@code waitUrl} w TwiML {@code <Conference>} gdy klient czeka
     * na dołączenie agenta (moderatora). Endpoint jest <strong>publiczny</strong> –
     * Twilio wywołuje go bez JWT.
     *
     * <p>Gdy podany jest {@code queueId}, endpoint odczytuje EWT z Redis
     * ({@code cache:queue:stats:{queueId}}, pole {@code ewtSeconds}) i dołącza
     * stosowny komunikat TTS do odpowiedzi TwiML.
     *
     * @param queueId opcjonalny UUID kolejki – gdy podany, EWT jest odczytywany z Redis
     * @return TwiML XML z komunikatem {@code <Say>} i pauzą
     */
    @GetMapping(value = "/hold-music", produces = MediaType.APPLICATION_XML_VALUE)
    @Operation(
            summary = "TwiML muzyka oczekiwania (waitUrl dla konferencji)",
            description = """
                    Publiczny endpoint zwracający TwiML z komunikatem oczekiwania.
                    Używany przez Twilio jako waitUrl w Conference TwiML, gdy klient
                    czeka na połączenie z agentem. Zastępuje zewnętrzny twimlets.com.
                    Gdy podany jest queueId, dołącza komunikat EWT z Redis.
                    """,
            responses = {
                    @ApiResponse(responseCode = "200", description = "TwiML XML z komunikatem oczekiwania")
            }
    )
    public ResponseEntity<String> holdMusic(
            @RequestParam(value = "queueId", required = false) UUID queueId) {
        log.debug("[TwilioVoice] Zwracam hold music TwiML, queueId={}", queueId);

        String ewtSayBlock = buildEwtSayBlock(queueId);
        String selfUrl = buildSelfUrl(queueId);
        String musicBlock = (holdMusicUrl != null && !holdMusicUrl.isBlank())
                ? "<Play>" + holdMusicUrl + "</Play>"
                : "<Pause length=\"25\"/>";

        String twiml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<Response>"
                + "<Say language=\"pl-PL\">"
                + "Prosimy o chwile cierpliwosci. Laczymy z konsultantem."
                + "</Say>"
                + ewtSayBlock
                + musicBlock
                + "<Redirect method=\"GET\">" + selfUrl + "</Redirect>"
                + "</Response>";
        return ResponseEntity.ok(twiml);
    }

    /**
     * Buduje bezwzględny URL powrotny dla <Redirect> w TwiML hold-music.
     * Używa skonfigurowanego app.base-url zamiast nagłówka Host, który może być fałszowany
     * (Header Injection). app.base-url jest kontrolowaną wartością konfiguracyjną.
     */
    private String buildSelfUrl(UUID queueId) {
        String url = appBaseUrl + "/api/telephony/hold-music";
        if (queueId != null) {
            url += "?queueId=" + queueId;
        }
        return url;
    }

    /**
     * Buduje blok TwiML {@code <Say>} z szacowanym czasem oczekiwania (EWT).
     *
     * <p>Odczytuje wartość {@code ewtSeconds} z Redis dla podanego {@code queueId}.
     * Graceful degradation: gdy {@code queueId} jest null, Redis nie zwróci danych
     * lub wystąpi błąd – metoda zwraca pusty string (brak komunikatu EWT).
     *
     * @param queueId UUID kolejki lub null
     * @return fragment TwiML {@code <Say>} z komunikatem EWT lub pusty string
     */
    @SuppressWarnings("unchecked")
    private String buildEwtSayBlock(UUID queueId) {
        if (queueId == null) {
            return "";
        }
        try {
            String statsKey = QUEUE_STATS_KEY_PREFIX + queueId.toString();
            Object raw = redisTemplate.opsForValue().get(statsKey);
            if (raw == null) {
                log.debug("[TwilioVoice] Brak danych EWT w Redis dla queueId={}", queueId);
                return "";
            }
            Map<?, ?> stats = (Map<?, ?>) raw;
            Object ewtRaw = stats.get("ewtSeconds");
            if (ewtRaw == null) {
                return "";
            }
            int ewtSeconds = ((Number) ewtRaw).intValue();

            if (ewtSeconds < 0) {
                // Brak dostępnych agentów (WaitTimeEstimationService zapisuje -1 zamiast Integer.MAX_VALUE)
                log.debug("[TwilioVoice] EWT: brak dostępnych agentów dla queueId={}", queueId);
                return "<Say language=\"pl-PL\">"
                        + "Aktualnie brak dostepnych konsultantow. Prosimy o cierpliwosc."
                        + "</Say>";
            }

            if (ewtSeconds == 0) {
                return "";
            }

            String ewtMessage;
            if (ewtSeconds < 60) {
                ewtMessage = "Szacowany czas oczekiwania wynosi okolo " + ewtSeconds + " sekund.";
            } else {
                int minutes = (ewtSeconds + 30) / 60; // zaokrąglenie do najbliższej minuty
                ewtMessage = "Szacowany czas oczekiwania wynosi okolo " + minutes
                        + (minutes == 1 ? " minuty." : " minut.");
            }

            log.debug("[TwilioVoice] EWT dla queueId={}: {}s -> \"{}\"", queueId, ewtSeconds, ewtMessage);
            // Escape XML aby zapobiec XML injection w TwiML gdy ewtMessage zawiera znaki specjalne
            String safeEwtMessage = ewtMessage
                    .replace("&", "&amp;")
                    .replace("<", "&lt;")
                    .replace(">", "&gt;");
            return "<Say language=\"pl-PL\">" + safeEwtMessage + "</Say>";

        } catch (Exception e) {
            log.warn("[TwilioVoice] Błąd odczytu EWT z Redis dla queueId={}: {}", queueId, e.getMessage());
            return "";
        }
    }
}
