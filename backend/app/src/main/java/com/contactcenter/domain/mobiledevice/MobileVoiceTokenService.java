package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.exception.BusinessValidationException;
import com.contactcenter.domain.exception.MobileAccessDeniedException;
import com.contactcenter.domain.exception.MobileAccessDeniedException.Code;
import com.contactcenter.domain.exception.PushCredentialException;
import com.contactcenter.domain.tenant.PushCredentialService;
import com.contactcenter.domain.tenant.PushCredentialService.FcmCredentialRef;
import com.contactcenter.domain.tenant.ResolvedTwilioAccount;
import com.twilio.jwt.accesstoken.AccessToken;
import com.twilio.jwt.accesstoken.VoiceGrant;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

/**
 * Twilio Voice access token of the agent's mobile app (BE-352, ADR-18).
 *
 * <p>Differences from the web token: identity is the one stored on the device row ({@code agent_<user>_<8 chars>}),
 * the grant carries {@code push_credential_sid} (FCM) and has NO outgoing application (calls are placed by the server
 * through the conference, the app only receives them). Everything that signs the token (Account SID, API key, secret)
 * and the credential come from ONE {@link ResolvedTwilioAccount} returned by
 * {@link PushCredentialService#requireFcmCredential}; fields are never taken from different accounts.
 *
 * <p>The token is issued only to the caller's own device that is ACTIVE and LIVE (its refresh family alive, owner an
 * active agent, tenant app enabled - all checked by {@link MobileDeviceService#findActiveDevice}) and that is bound to
 * the session family of the access token used for the request. This service does not switch {@code voice_endpoint}.
 *
 * <p>Detecting {@code MOBILE_APP_DISABLED} is best effort: the tenant flag is read separately from the device
 * lookup (no shared snapshot), so a flip between the two reads can yield {@code MOBILE_DEVICE_NOT_ACTIVE}; the app
 * then re-registers and gets {@code MOBILE_APP_DISABLED}.
 *
 * <p>Never log the token, the keys or the push credential SID.
 */
@Slf4j
@Service
public class MobileVoiceTokenService {

    /** Same TTL as the web token (1 hour); the app renews it before expiry (MOB-010). */
    public static final int VOICE_TOKEN_TTL_SECONDS = 3600;

    /** Counters: issued tokens, refusals (tag {@code code}: MOBILE_* or PUSH_* / TWILIO_APIKEY_MISSING) and errors. */
    static final String METRIC_ISSUED = "mobile.voice.token.issued";
    static final String METRIC_DENIED = "mobile.voice.token.denied";
    /** Unexpected failures while building the token (not a refusal): alert on this one. */
    static final String METRIC_ERROR = "mobile.voice.token.error";

    private final MobileDeviceService mobileDeviceService;
    private final PushCredentialService pushCredentialService;
    private final Clock clock;
    private final MeterRegistry meters;

    @Autowired
    public MobileVoiceTokenService(MobileDeviceService mobileDeviceService,
                                   PushCredentialService pushCredentialService, MeterRegistry meters) {
        this(mobileDeviceService, pushCredentialService, Clock.systemUTC(), meters);
    }

    MobileVoiceTokenService(MobileDeviceService mobileDeviceService, PushCredentialService pushCredentialService,
                            Clock clock, MeterRegistry meters) {
        this.mobileDeviceService = mobileDeviceService;
        this.pushCredentialService = pushCredentialService;
        this.clock = clock;
        this.meters = meters != null ? meters : new SimpleMeterRegistry();
    }

    /** Issued token; {@code token} is a secret, do not log. */
    public record IssuedToken(String token, String identity, int ttlSeconds, Instant expiresAt) {
        @Override
        public String toString() {
            return "IssuedToken[identity=" + identity + ", redacted]";
        }
    }

    /**
     * @param sessionId session family ({@code sid}) of the access token of this request
     * @throws BusinessValidationException unsupported platform or access token without {@code sid} (422)
     * @throws MobileAccessDeniedException 403 with a stable code: {@code MOBILE_APP_DISABLED} (tenant switch off),
     *         {@code MOBILE_DEVICE_NOT_ACTIVE} (no live own device for the installation, or the registered platform
     *         differs: the app must re-register), {@code MOBILE_DEVICE_SESSION_MISMATCH} (device bound to another
     *         session family)
     * @throws com.contactcenter.domain.exception.PushCredentialException TWILIO_APIKEY_MISSING (404),
     *         PUSH_NOT_CONFIGURED (409)
     */
    public IssuedToken issue(UUID tenantId, UUID userId, UUID sessionId, UUID installationId, String platform) {
        try {
            return doIssue(tenantId, userId, sessionId, installationId, platform);
        } catch (MobileAccessDeniedException | BusinessValidationException | PushCredentialException e) {
            throw e; // expected outcomes, already mapped to 4xx/502 (denials are counted where they are raised)
        } catch (RuntimeException e) {
            meters.counter(METRIC_ERROR).increment();
            log.error("[MobileVoiceToken] Nieoczekiwany błąd wydania tokenu, tenant={}, user={}", tenantId, userId, e);
            throw e;
        }
    }

    private IssuedToken doIssue(UUID tenantId, UUID userId, UUID sessionId, UUID installationId, String platform) {
        String normalized = platform == null ? null : platform.trim().toUpperCase(Locale.ROOT);
        if (normalized == null || !MobileDeviceServiceImpl.SUPPORTED_PLATFORMS.contains(normalized)) {
            throw new BusinessValidationException("Nieobsługiwana platforma urządzenia");
        }
        if (sessionId == null) {
            throw new BusinessValidationException("Token dostępu nie zawiera identyfikatora sesji");
        }

        MobileDeviceView device = mobileDeviceService.findActiveDevice(tenantId, userId, installationId)
                .orElseThrow(() -> denied(mobileDeviceService.isMobileAppEnabled(tenantId)
                        ? Code.MOBILE_DEVICE_NOT_ACTIVE : Code.MOBILE_APP_DISABLED, tenantId, userId, installationId));
        if (!normalized.equals(device.platform())) {
            // the row registered for this installation is another platform: nothing to use, registering fixes it
            throw denied(Code.MOBILE_DEVICE_NOT_ACTIVE, tenantId, userId, installationId);
        }
        if (!sessionId.equals(device.authSessionId())) {
            throw denied(Code.MOBILE_DEVICE_SESSION_MISMATCH, tenantId, userId, installationId);
        }

        FcmCredentialRef ref;
        try {
            ref = pushCredentialService.requireFcmCredential(tenantId);
        } catch (PushCredentialException e) {
            meters.counter(METRIC_DENIED, "code", e.getCode().name()).increment();
            throw e;
        }
        ResolvedTwilioAccount account = ref.account();

        VoiceGrant grant = new VoiceGrant();
        grant.setPushCredentialSid(ref.credentialSid());
        grant.setIncomingAllow(true);

        AccessToken token = new AccessToken.Builder(account.accountSid(), account.apiKeySid(),
                account.apiKeySecret().getBytes(StandardCharsets.UTF_8))
                .identity(device.voiceIdentity())
                .ttl(VOICE_TOKEN_TTL_SECONDS)
                .grant(grant)
                .build();

        Instant expiresAt = clock.instant().plusSeconds(VOICE_TOKEN_TTL_SECONDS);
        try {
            mobileDeviceService.touchLastSeen(tenantId, userId, installationId);
        } catch (RuntimeException e) {
            // best effort: a failed "last seen" write must not deny a valid token
            log.debug("[MobileVoiceToken] touchLastSeen nie powiodło się: {}", e.getClass().getSimpleName());
        }
        meters.counter(METRIC_ISSUED).increment();
        log.info("[MobileVoiceToken] Token wydany, tenant={}, user={}, identity={}", tenantId, userId,
                device.voiceIdentity());
        return new IssuedToken(token.toJwt(), device.voiceIdentity(), VOICE_TOKEN_TTL_SECONDS, expiresAt);
    }

    /** Counts and logs a refusal (installation id is the caller's own UUID, not a secret) and builds the 403. */
    private MobileAccessDeniedException denied(Code code, UUID tenantId, UUID userId, UUID installationId) {
        meters.counter(METRIC_DENIED, "code", code.name()).increment();
        log.info("[MobileVoiceToken] Odmowa {}: tenant={}, user={}, installation={}", code, tenantId, userId,
                installationId);
        return new MobileAccessDeniedException(code, "Odmowa tokenu Voice aplikacji mobilnej");
    }
}
