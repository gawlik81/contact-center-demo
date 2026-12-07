package com.contactcenter.domain.social;

import com.contactcenter.infrastructure.config.SocialWebhookProperties;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * BE-299: authenticity checks for Meta webhooks (Facebook / Instagram / WhatsApp).
 *
 * <p>Public facade over the package-private repository and encryption service, used by
 * {@code api.social.SocialWebhookController} (which has no JWT and therefore no tenant context).
 *
 * <ul>
 *   <li><b>POST</b> - {@link #authenticatePost}: the {@code X-Hub-Signature-256} must verify with the
 *       app secret of at least one resolved integration; only entries of integrations sharing that
 *       secret are processed (per-integration secret wins over the platform-level fallback).</li>
 *   <li><b>GET</b> - {@link #verifySubscription}: {@code hub.verify_token} is compared in constant
 *       time with the verify tokens of that platform's integrations (and the optional platform token).</li>
 * </ul>
 *
 * <p>Failure reasons are logged at WARN (never secrets, never the body) but are NOT returned to the
 * caller - the controller answers a uniform 403.
 *
 * <p>When {@code social.webhook.signature-validation-enabled=false} (dev only) everything is accepted.
 */
@Slf4j
@Service
public class SocialWebhookAuthService {

    private final SocialIntegrationRepository repository;
    private final SocialTokenEncryptionService encryptionService;
    private final SocialWebhookProperties properties;

    SocialWebhookAuthService(SocialIntegrationRepository repository,
                             SocialTokenEncryptionService encryptionService,
                             SocialWebhookProperties properties) {
        this.repository = repository;
        this.encryptionService = encryptionService;
        this.properties = properties;
    }

    @PostConstruct
    void warnIfValidationDisabled() {
        if (!properties.isSignatureValidationEnabled()) {
            log.warn("[SocialWebhookAuth] *** SECURITY WARNING *** "
                    + "social.webhook.signature-validation-enabled=false - X-Hub-Signature-256 and "
                    + "hub.verify_token are NOT verified on /api/webhooks/{facebook,instagram,whatsapp}. "
                    + "Anyone can inject fake messages. Use only locally - NEVER expose this instance "
                    + "through a tunnel without enabling validation.");
        }
    }

    /** @return {@code true} when the signature checks are active (the default). */
    public boolean isValidationEnabled() {
        return properties.isSignatureValidationEnabled();
    }

    /** Max distinct integration ids accepted in one webhook request (DoS guard, checked before the DB is hit). */
    static final int MAX_DISTINCT_IDS = 50;

    /** @return max accepted POST body size in bytes ({@code social.webhook.max-body-bytes}) */
    public int maxBodyBytes() {
        return properties.getMaxBodyBytes();
    }

    /**
     * Authenticates a (possibly batched) Meta POST. Meta signs the whole request with ONE app secret
     * but may batch entries of many pages, so:
     * <ol>
     *   <li>all distinct ids are resolved with a single query; unresolved ids (unknown / disconnected /
     *       blank) are skipped, they do not block the others;</li>
     *   <li>the effective secret of each resolved integration = its own (decrypted) secret, else the
     *       platform-level fallback ({@code social.<platform>.app-secret}), else none;</li>
     *   <li>the request is authentic if the signature matches ONE of the distinct effective secrets S;</li>
     *   <li>only integrations whose effective secret equals S are returned - the others are skipped
     *       with a sanitized WARN.</li>
     * </ol>
     *
     * @param platform        platform of the webhook path
     * @param rawBody         RAW request bytes exactly as received
     * @param signatureHeader value of {@code X-Hub-Signature-256} (format already checked by the caller,
     *                        re-checked here defensively)
     * @param pageIds         distinct ids carried by the payload (UNVERIFIED input)
     * @return page ids whose entries may be processed; empty = reject the whole request
     */
    public Set<String> authenticatePost(SocialPlatform platform, byte[] rawBody,
                                        String signatureHeader, Set<String> pageIds) {
        if (!MetaSignatureVerifier.hasValidFormat(signatureHeader)) {
            log.warn("[SocialWebhookAuth] Rejected {} webhook: missing or malformed {} header",
                    platform, MetaSignatureVerifier.HEADER_NAME);
            return Set.of();
        }
        if (pageIds == null || pageIds.isEmpty()) {
            log.warn("[SocialWebhookAuth] Rejected {} webhook: payload carries no entry id", platform);
            return Set.of();
        }
        if (pageIds.size() > MAX_DISTINCT_IDS) {
            log.warn("[SocialWebhookAuth] Rejected {} webhook: {} distinct entry ids exceed the limit of {}",
                    platform, pageIds.size(), MAX_DISTINCT_IDS);
            return Set.of();
        }

        List<SocialIntegration> resolved = repository.findAllByPlatformAndPageIdIn(platform, pageIds);

        // effective secret per resolved page id
        Map<String, String> secretByPageId = new LinkedHashMap<>();
        for (SocialIntegration si : resolved) {
            resolveAppSecret(platform, si).ifPresentOrElse(
                    secret -> secretByPageId.put(si.getPageId(), secret),
                    () -> log.warn("[SocialWebhookAuth] {} integrationId={} has no usable app secret "
                                    + "(not configured / undecryptable, no platform fallback) - entry skipped",
                            platform, si.getIntegrationId()));
        }

        String matchingSecret = null;
        for (String candidate : new LinkedHashSet<>(secretByPageId.values())) {
            if (MetaSignatureVerifier.isValid(signatureHeader, rawBody, candidate)) {
                matchingSecret = candidate;
                break;
            }
        }
        if (matchingSecret == null) {
            log.warn("[SocialWebhookAuth] Rejected {} webhook: signature matches no configured app secret "
                    + "({} of {} ids resolved)", platform, resolved.size(), pageIds.size());
            return Set.of();
        }

        Set<String> authentic = new LinkedHashSet<>();
        for (String pageId : pageIds) {
            String secret = secretByPageId.get(pageId);
            if (secret != null && MessageDigest.isEqual(
                    secret.getBytes(StandardCharsets.UTF_8), matchingSecret.getBytes(StandardCharsets.UTF_8))) {
                authentic.add(pageId);
            } else {
                log.warn("[SocialWebhookAuth] {} entry skipped: pageId={} is unknown, has no usable secret, "
                                + "or its secret differs from the one that signed the request",
                        platform, MetaSignatureVerifier.sanitizeForLog(pageId));
            }
        }
        return authentic;
    }

    /**
     * Verifies the GET subscription handshake ({@code hub.mode} + {@code hub.verify_token}).
     * The challenge must be reflected only when this returns {@code true}.
     */
    public boolean verifySubscription(SocialPlatform platform, String mode, String verifyToken) {
        if (!"subscribe".equals(mode)) {
            log.warn("[SocialWebhookAuth] Rejected {} verification: hub.mode is not 'subscribe'", platform);
            return false;
        }
        if (!properties.isSignatureValidationEnabled()) {
            return true;
        }
        if (verifyToken == null || verifyToken.isEmpty()) {
            log.warn("[SocialWebhookAuth] Rejected {} verification: missing hub.verify_token", platform);
            return false;
        }
        // Evaluate EVERY candidate (no early exit) so timing does not reveal which one matched.
        boolean matched = false;
        for (String candidate : candidateVerifyTokens(platform)) {
            matched |= MetaSignatureVerifier.secretsEqual(candidate, verifyToken);
        }
        if (!matched) {
            log.warn("[SocialWebhookAuth] Rejected {} verification: hub.verify_token does not match any "
                    + "configured token", platform);
        }
        return matched;
    }

    private List<String> candidateVerifyTokens(SocialPlatform platform) {
        List<String> candidates = new ArrayList<>();
        for (SocialIntegration si : repository.findAllByPlatformWithVerifyToken(platform)) {
            decryptOrNull(si.getVerifyTokenEncrypted(), si, "verify token").ifPresent(candidates::add);
        }
        if (properties.hasVerifyToken()) {
            candidates.add(properties.getVerifyToken());
        }
        return candidates;
    }

    /** Per-integration secret wins; the platform-level secret is used only when the integration has none. */
    private Optional<String> resolveAppSecret(SocialPlatform platform, SocialIntegration integration) {
        byte[] encrypted = integration.getAppSecretEncrypted();
        if (encrypted != null && encrypted.length > 0) {
            // A stored but undecryptable secret is a misconfiguration: do NOT silently fall back.
            return decryptOrNull(encrypted, integration, "app secret");
        }
        String fallback = properties.fallbackAppSecret(platform);
        return fallback.isBlank() ? Optional.empty() : Optional.of(fallback);
    }

    private Optional<String> decryptOrNull(byte[] encrypted, SocialIntegration si, String what) {
        if (encrypted == null || encrypted.length == 0) {
            return Optional.empty();
        }
        try {
            return Optional.of(encryptionService.decrypt(encrypted));
        } catch (RuntimeException e) {
            log.warn("[SocialWebhookAuth] Cannot decrypt {} of integrationId={} (wrong encryption key?)",
                    what, si.getIntegrationId());
            return Optional.empty();
        }
    }
}
