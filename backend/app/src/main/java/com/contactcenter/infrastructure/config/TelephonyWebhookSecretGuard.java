package com.contactcenter.infrastructure.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * BE-386: on the {@code prod} profile the application does not start with a missing, public or too short
 * {@code TELEPHONY_WEBHOOK_SECRET}. The property has a public fallback ({@code dev-secret}) in
 * {@code application.yml}; the secret is the only authentication of {@code POST /api/telephony/webhook}, a public
 * endpoint that publishes call events (for any tenant id, which is not secret) to the event bus.
 *
 * <p>A {@link BeanFactoryPostProcessor}, so it fails before any bean exists. Kept apart from
 * {@link EncryptionSecretGuard}: this is not an encryption key and has its own opt-out.
 *
 * <p>The value is never logged or put into an exception message.
 *
 * <p>{@code telephony.webhook.allow-default-secret=true} lets the default through with a warning. It exists only for
 * the local demo, which runs on the {@code prod} profile and does not use this endpoint (Twilio webhooks are
 * authenticated by their signature).
 */
@Slf4j
@Component
@Profile("prod")
class TelephonyWebhookSecretGuard implements BeanFactoryPostProcessor, EnvironmentAware {

    static final String SECRET_PROPERTY = "telephony.webhook.secret";
    static final String ALLOW_DEFAULT_PROPERTY = "telephony.webhook.allow-default-secret";

    /** Minimum length in characters; {@code openssl rand -hex 32} gives 64. */
    static final int MIN_LENGTH = 32;

    private static final String PUBLIC_DEFAULT = "dev-secret";

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        String secret = environment.getProperty(SECRET_PROPERTY, "").trim();
        String problem = null;
        if (secret.isEmpty()) {
            problem = "is not set";
        } else if (PUBLIC_DEFAULT.equals(secret)) {
            problem = "is the public default";
        } else if (secret.length() < MIN_LENGTH) {
            problem = "is shorter than " + MIN_LENGTH + " characters";
        }
        if (problem == null) {
            return;
        }
        if (environment.getProperty(ALLOW_DEFAULT_PROPERTY, Boolean.class, false)) {
            log.warn("[TelephonyWebhook] TELEPHONY_WEBHOOK_SECRET {}: allowed only because {}=true. "
                    + "POST /api/telephony/webhook accepts events from anyone who knows the value. Local demo only.",
                    problem, ALLOW_DEFAULT_PROPERTY);
            return;
        }
        throw new IllegalStateException("TELEPHONY_WEBHOOK_SECRET " + problem + ". The prod profile needs its own "
                + "secret of at least " + MIN_LENGTH + " characters: generate one with `openssl rand -hex 32` and "
                + "configure the same value on the telephony provider side (header X-Webhook-Secret). See "
                + "DEPLOYMENT.md, section \"TELEPHONY_WEBHOOK_SECRET\".");
    }
}
