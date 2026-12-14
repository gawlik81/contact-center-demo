package com.contactcenter.domain.voicebot;

import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.infrastructure.cache.CacheInvalidationBus;
import com.contactcenter.infrastructure.cache.CacheInvalidationChannel;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * In-memory set of the tenants that exist, for the UNAUTHENTICATED voicebot webhooks (BE-325/BE-326): an id that is not
 * in it is rejected without any database access and without counting against any budget, so a flood of random UUIDs in
 * the URL costs nothing and cannot lock out a real tenant.
 *
 * <p>Why the {@code tenant} table and not {@code tenant_voicebot_config}: the configuration table is under RLS, so a
 * cross-tenant listing is not possible without a context per tenant; {@code tenant} is global. The set is a SUPERSET of
 * the tenants with a configuration, which is all the guard needs (a tenant without a configuration is rejected by the
 * provider, whose negative cache is bounded by the number of tenants).
 *
 * <p>Freshness: reloaded (one query) when older than {@code voicebot.webhook.known-tenants-ttl} (default 60 s), and
 * every {@link VoicebotConfigChangedEvent} message ({@code CacheInvalidationChannel.VOICEBOT_CONFIG}, published after
 * commit, also for other instances) adds its tenant at once, so a tenant created and configured moments ago is never
 * rejected. Loaded lazily on first use (a restart starts with nothing). <strong>Fail-closed to the database, not to
 * rejection:</strong> while the set has never been loaded (or the load failed and nothing older exists) the answer is
 * {@link Presence#UNKNOWN} and the caller does the normal cached lookup; a failed reload keeps serving the previous
 * set and is retried after a few seconds.
 */
@Slf4j
@Component
public class VoicebotKnownTenants {

    public enum Presence { PRESENT, ABSENT, UNKNOWN }

    static final Duration RETRY_AFTER_FAILURE = Duration.ofSeconds(5);

    private final TenantService tenantService;
    private final CacheInvalidationBus invalidationBus;
    private final Duration ttl;
    private final Clock clock;

    private volatile Set<UUID> ids;           // null = never loaded
    private volatile long loadedAtMillis;
    private volatile long nextAttemptMillis;

    @Autowired
    VoicebotKnownTenants(TenantService tenantService, CacheInvalidationBus invalidationBus,
                         @Value("${voicebot.webhook.known-tenants-ttl:60s}") Duration ttl) {
        this(tenantService, invalidationBus, ttl, Clock.systemUTC());
    }

    VoicebotKnownTenants(TenantService tenantService, CacheInvalidationBus invalidationBus, Duration ttl, Clock clock) {
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalStateException("voicebot.webhook.known-tenants-ttl must be positive");
        }
        this.tenantService = tenantService;
        this.invalidationBus = invalidationBus;
        this.ttl = ttl;
        this.clock = clock;
    }

    @PostConstruct
    void subscribe() {
        // A configuration of this tenant was saved/deleted somewhere: the tenant exists, whatever our snapshot says.
        invalidationBus.subscribe(CacheInvalidationChannel.VOICEBOT_CONFIG, this::add);
    }

    /** Never null, never throws; null id is ABSENT. */
    public Presence presence(UUID tenantId) {
        if (tenantId == null) {
            return Presence.ABSENT;
        }
        refreshIfDue();
        Set<UUID> snapshot = ids;
        if (snapshot == null) {
            return Presence.UNKNOWN;
        }
        return snapshot.contains(tenantId) ? Presence.PRESENT : Presence.ABSENT;
    }

    void add(UUID tenantId) {
        if (tenantId == null) {
            return;
        }
        synchronized (this) {
            Set<UUID> current = ids;
            if (current != null) {
                Set<UUID> copy = new HashSet<>(current);
                copy.add(tenantId);
                ids = copy;
            }
            // not loaded yet: the first load will see the tenant (it is committed)
        }
    }

    private void refreshIfDue() {
        long now = clock.millis();
        if (ids != null && now - loadedAtMillis < ttl.toMillis()) {
            return;
        }
        if (now < nextAttemptMillis) {
            return;
        }
        synchronized (this) {
            now = clock.millis();
            if (ids != null && now - loadedAtMillis < ttl.toMillis() || now < nextAttemptMillis) {
                return;
            }
            try {
                ids = Set.copyOf(tenantService.findAllTenantIds());
                loadedAtMillis = now;
            } catch (RuntimeException e) {
                nextAttemptMillis = now + RETRY_AFTER_FAILURE.toMillis();
                log.warn("[ElevenLabs] known-tenants load failed (webhooks fall back to cached lookups): error={}",
                        e.getClass().getSimpleName());
            }
        }
    }
}
