package com.contactcenter.infrastructure.config;

import lombok.Getter;
import lombok.Setter;
import com.contactcenter.domain.social.SocialPlatform;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * BE-299: configuration of Meta (Facebook / Instagram / WhatsApp) webhook authenticity checks.
 *
 * <pre>
 * social:
 *   webhook:
 *     signature-validation-enabled: ${SOCIAL_WEBHOOK_SIGNATURE_VALIDATION_ENABLED:true}
 *     verify-token: ${META_WEBHOOK_VERIFY_TOKEN:}
 * </pre>
 *
 * <p>Deliberately NO {@code @Data}/{@code toString()}: the two secrets must never end up in logs.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "social.webhook")
public class SocialWebhookProperties {

    /**
     * When {@code true} (default, required in prod) POST requests must carry a valid
     * {@code X-Hub-Signature-256} and GET verification must present a configured verify token.
     * When {@code false} (dev only) both endpoints accept everything, as before BE-299.
     */
    private boolean signatureValidationEnabled = true;

    /**
     * Max accepted body size of a webhook POST in bytes (checked before any parsing / DB access;
     * larger requests get HTTP 413). Meta batches are small - 1 MiB is generous.
     */
    private int maxBodyBytes = 1_048_576;

    /**
     * Platform-level Meta App Secrets (fallback when an integration has no own secret) are the EXISTING
     * per-platform properties {@code social.facebook.app-secret}, {@code social.instagram.app-secret},
     * {@code social.whatsapp.app-secret} - no duplicate configuration. Empty = not set.
     */
    @Value("${social.facebook.app-secret:}")
    private String facebookAppSecret = "";

    @Value("${social.instagram.app-secret:}")
    private String instagramAppSecret = "";

    @Value("${social.whatsapp.app-secret:}")
    private String whatsappAppSecret = "";

    /**
     * Optional platform-level {@code hub.verify_token} accepted in addition to per-integration
     * tokens (one Meta App = one webhook subscription = one verify token). Empty = not set.
     */
    private String verifyToken = "";

    /** @return platform-level app secret for the platform, or empty string when not configured */
    public String fallbackAppSecret(SocialPlatform platform) {
        String v = switch (platform) {
            case FACEBOOK -> facebookAppSecret;
            case INSTAGRAM -> instagramAppSecret;
            case WHATSAPP -> whatsappAppSecret;
        };
        return v == null ? "" : v;
    }

    public boolean hasVerifyToken() {
        return verifyToken != null && !verifyToken.isBlank();
    }
}
