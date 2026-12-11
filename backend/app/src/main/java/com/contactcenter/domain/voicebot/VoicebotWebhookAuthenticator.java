package com.contactcenter.domain.voicebot;

import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsSignatureVerifier;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Authentication of the per-tenant webhooks of the ElevenLabs agent (BE-325 tool {@code escalate}, BE-326 post-call).
 * The tenant comes from the URL, which is untrusted until the request proves it knows that tenant's secret; so this
 * class is the only place that touches the tenant's configuration on these routes, and it hands the controllers a
 * verdict, never the configuration (controllers must not see {@link VoicebotRuntimeConfig}: see
 * {@link VoicebotConfigProvider}, rule S1).
 *
 * <p><strong>No oracle.</strong> An unknown tenant, a tenant without a configuration and (tool) one without a secret are compared against a dummy value and get exactly the answer of a wrong secret. The
 * tenant in the URL is used for nothing but the configuration lookup (the provider sets and restores
 * {@code TenantContext} around its read).
 *
 * <p><strong>Lookups of random tenant ids.</strong> {@link VoicebotConfigProvider#find} caches per tenant id, which
 * does not stop a flood of random UUIDs (each one is a database query). So an id is first checked against
 * {@link VoicebotKnownTenants} (in memory): one that is not a tenant is rejected without the database and without
 * counting against anything, hence no budget exists that an attacker could spend to lock a real tenant out. While that
 * set is not available (right after a restart, database trouble) the normal cached lookup runs instead (fail to the
 * database, never to rejection).
 *
 * <p>Rejections are counted in {@code voicebot.webhook.auth.rejected{route,reason}} and logged as a WARN limited to
 * one per route and reason (per tenant for a known one) per minute, with the PARSED tenant id (never the raw path
 * segment).
 *
 * <p>Nothing here logs a secret, a digest or a signature.
 */
@Slf4j
@Component
public class VoicebotWebhookAuthenticator {

    /** Compared against when there is nothing to compare with; never equal to a digest of anything issued. */
    private static final byte[] DUMMY_DIGEST = randomDigest();

    private final VoicebotConfigProvider configProvider;
    private final VoicebotKnownTenants knownTenants;
    private final MeterRegistry meters;
    private final Clock clock;
    /** One WARN per key per minute; a key is route+reason, plus the tenant when the tenant exists. */
    private final Cache<String, AtomicInteger> warnedRecently = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(1)).maximumSize(2000).build();

    @Autowired
    VoicebotWebhookAuthenticator(VoicebotConfigProvider configProvider, VoicebotKnownTenants knownTenants,
                                 MeterRegistry meters) {
        this(configProvider, knownTenants, meters, Clock.systemUTC());
    }

    VoicebotWebhookAuthenticator(VoicebotConfigProvider configProvider, VoicebotKnownTenants knownTenants,
                                 MeterRegistry meters, Clock clock) {
        this.configProvider = configProvider;
        this.knownTenants = knownTenants;
        this.meters = meters;
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------------------ tool (BE-325)

    /**
     * True when {@code presentedSecret} (the {@code X-CC-Tool-Secret} header) is the current tool secret of the tenant
     * in the URL or, inside its transition window, the previous one. Comparison of SHA-256 digests in constant time
     * ({@link VoicebotToolSecrets#matchesAny}). Unknown tenant, no configuration, a DISABLED configuration or none
     * with a secret: compared with a dummy, false.
     *
     * <p>A DISABLED configuration still authenticates with a correct secret: disabling the bot stops new calls only,
     * calls in progress finish (OD-16, BE-324). Deleting the configuration (no row) rejects.
     *
     * @param tenantIdFromUrl the raw path segment: a malformed one is simply an unknown tenant
     */
    public boolean authenticateTool(String tenantIdFromUrl, String presentedSecret) {
        return authenticateTool(tenantIdFromUrl, presentedSecret, "escalate");
    }

    /**
     * The same check for another tool of the agent.
     *
     * @param route tag of the rejection metric and log
     */
    public boolean authenticateTool(String tenantIdFromUrl, String presentedSecret, String route) {
        UUID tenantId = parseTenantId(tenantIdFromUrl);
        boolean wellFormed = presentedSecret != null && !presentedSecret.isEmpty()
                && presentedSecret.length() <= VoicebotToolSecrets.MAX_PRESENTED_LENGTH;
        byte[] presentedDigest = VoicebotToolSecrets.sha256(wellFormed ? presentedSecret : "");

        VoicebotRuntimeConfig config = lookup(tenantId);
        Instant now = clock.instant();
        List<byte[]> accepted = config != null ? config.acceptedToolSecretDigests(now) : List.of();
        boolean eligible = !accepted.isEmpty();
        boolean matched = VoicebotToolSecrets.matchesAny(eligible ? accepted : List.of(DUMMY_DIGEST), presentedDigest);

        boolean authenticated = matched && eligible && wellFormed;
        if (!authenticated) {
            reject(route, config == null ? "unknown_tenant" : "wrong_secret", config == null ? null : tenantId,
                    "missing or wrong tool secret");
        }
        return authenticated;
    }

    // ------------------------------------------------------------------------------------------------ post-call (BE-326)

    /**
     * Verifier of one post-call delivery for the tenant in the URL. A tenant without a configuration, an unknown one and
     * a malformed id yield a verifier that rejects everything after dummy work; a configuration WITHOUT a webhook secret
     * yields one with {@link PostCallVerifier#secretMissing()} (the controller answers 503: the tenant exists but the
     * administrator has not set the secret yet). A disabled configuration still verifies: late deliveries of calls in
     * progress are accepted (OD-16).
     */
    public PostCallVerifier postCallVerifier(String tenantIdFromUrl) {
        UUID tenantId = parseTenantId(tenantIdFromUrl);
        VoicebotRuntimeConfig config = lookup(tenantId);
        if (config == null) {
            return new PostCallVerifier(this, tenantId, null, false);
        }
        return new PostCallVerifier(this, tenantId, config.hasWebhookSecret() ? config.webhookSecret() : null, true);
    }

    /** Result of {@link #postCallVerifier}; holds the tenant's webhook secret privately and never prints it. */
    public static final class PostCallVerifier {

        private final VoicebotWebhookAuthenticator owner;
        private final UUID tenantId;
        private final String secret;
        private final boolean tenantKnown;

        private PostCallVerifier(VoicebotWebhookAuthenticator owner, UUID tenantId, String secret, boolean tenantKnown) {
            this.owner = owner;
            this.tenantId = tenantId;
            this.secret = secret;
            this.tenantKnown = tenantKnown;
        }

        /** An existing configuration with no webhook secret set. */
        public boolean secretMissing() {
            return tenantKnown && secret == null;
        }

        /** Header-only check (the request is rejected before its body is read when it fails). Counts a failure. */
        public boolean headerAcceptable(String header) {
            boolean ok = ElevenLabsSignatureVerifier.hasAcceptableHeader(header, owner.clock.instant());
            if (!ok) {
                owner.reject("post-call", "bad_header", tenantKnown ? tenantId : null,
                        "missing, expired or malformed signature header");
            }
            return ok;
        }

        /** Full check against the raw body; for an unusable tenant only dummy work is done and the answer is false. */
        public boolean verify(String header, byte[] body) {
            Instant now = owner.clock.instant();
            boolean ok;
            if (secret == null) {
                ElevenLabsSignatureVerifier.dummyWork(header, body, now);
                ok = false;
            } else {
                ok = ElevenLabsSignatureVerifier.isValid(secret, header, body, now);
            }
            if (!ok) {
                owner.reject("post-call", tenantKnown ? "wrong_signature" : "unknown_tenant",
                        tenantKnown ? tenantId : null, "wrong signature");
            }
            return ok;
        }

        @Override
        public String toString() {
            return "PostCallVerifier[tenantKnown=" + tenantKnown + ", secretSet=" + (secret != null) + "]";
        }
    }

    // ------------------------------------------------------------------------------------------------ internals

    private VoicebotRuntimeConfig lookup(UUID tenantId) {
        if (tenantId == null || knownTenants.presence(tenantId) == VoicebotKnownTenants.Presence.ABSENT) {
            return null;
        }
        return configProvider.find(tenantId).orElse(null);
    }

    /** Counts every rejection; logs one WARN per key per minute. {@code tenantId} only for a tenant that exists. */
    private void reject(String route, String reason, UUID knownTenantId, String message) {
        meters.counter("voicebot.webhook.auth.rejected", "route", route, "reason", reason).increment();
        String key = route + '|' + reason + '|' + (knownTenantId == null ? "" : knownTenantId);
        if (warnedRecently.asMap().putIfAbsent(key, new AtomicInteger()) == null) {
            log.warn("[ElevenLabs] {} rejected: {} (tenant={}; further identical rejections are counted, not logged, "
                    + "for a minute)", route, message, knownTenantId == null ? "unknown" : knownTenantId);
        }
    }

    private static UUID parseTenantId(String raw) {
        if (raw == null || raw.length() != 36) {
            return null;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static byte[] randomDigest() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }
}
