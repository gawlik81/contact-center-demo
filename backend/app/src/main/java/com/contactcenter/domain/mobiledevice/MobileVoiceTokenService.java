package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.exception.BusinessValidationException;
import com.contactcenter.domain.tenant.PushCredentialService;
import com.contactcenter.domain.tenant.PushCredentialService.FcmCredentialRef;
import com.contactcenter.domain.tenant.ResolvedTwilioAccount;
import com.twilio.jwt.accesstoken.AccessToken;
import com.twilio.jwt.accesstoken.VoiceGrant;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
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
 * <p>Never log the token, the keys or the push credential SID.
 */
@Slf4j
@Service
public class MobileVoiceTokenService {

    /** Same TTL as the web token (1 hour); the app renews it before expiry (MOB-010). */
    public static final int VOICE_TOKEN_TTL_SECONDS = 3600;

    private final MobileDeviceService mobileDeviceService;
    private final PushCredentialService pushCredentialService;
    private final Clock clock;

    @Autowired
    public MobileVoiceTokenService(MobileDeviceService mobileDeviceService,
                                   PushCredentialService pushCredentialService) {
        this(mobileDeviceService, pushCredentialService, Clock.systemUTC());
    }

    MobileVoiceTokenService(MobileDeviceService mobileDeviceService, PushCredentialService pushCredentialService,
                            Clock clock) {
        this.mobileDeviceService = mobileDeviceService;
        this.pushCredentialService = pushCredentialService;
        this.clock = clock;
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
     * @throws AccessDeniedException no active, live device of the caller for this installation, or it belongs to
     *         another session family (403)
     * @throws com.contactcenter.domain.exception.PushCredentialException TWILIO_APIKEY_MISSING (404),
     *         PUSH_NOT_CONFIGURED (409)
     */
    public IssuedToken issue(UUID tenantId, UUID userId, UUID sessionId, UUID installationId, String platform) {
        String normalized = platform == null ? null : platform.trim().toUpperCase(Locale.ROOT);
        if (normalized == null || !MobileDeviceServiceImpl.SUPPORTED_PLATFORMS.contains(normalized)) {
            throw new BusinessValidationException("Nieobsługiwana platforma urządzenia");
        }
        if (sessionId == null) {
            throw new BusinessValidationException("Token dostępu nie zawiera identyfikatora sesji");
        }

        MobileDeviceView device = mobileDeviceService.findActiveDevice(tenantId, userId, installationId)
                .orElseThrow(() -> {
                    log.info("[MobileVoiceToken] Odmowa: brak aktywnego urządzenia, tenant={}, user={}", tenantId, userId);
                    return new AccessDeniedException("Urządzenie nie jest aktywne");
                });
        if (!normalized.equals(device.platform()) || !sessionId.equals(device.authSessionId())) {
            log.info("[MobileVoiceToken] Odmowa: urządzenie niezwiązane z tą sesją/platformą, tenant={}, user={}",
                    tenantId, userId);
            throw new AccessDeniedException("Urządzenie nie jest powiązane z bieżącą sesją");
        }

        FcmCredentialRef ref = pushCredentialService.requireFcmCredential(tenantId);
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
        log.info("[MobileVoiceToken] Token wydany, tenant={}, user={}, identity={}", tenantId, userId,
                device.voiceIdentity());
        return new IssuedToken(token.toJwt(), device.voiceIdentity(), VOICE_TOKEN_TTL_SECONDS, expiresAt);
    }
}
