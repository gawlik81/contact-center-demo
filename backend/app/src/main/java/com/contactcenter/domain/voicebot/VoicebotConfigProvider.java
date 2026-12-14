package com.contactcenter.domain.voicebot;

import java.util.Optional;
import java.util.UUID;

/**
 * Read access to the per-tenant voicebot configuration for the RUNTIME (webhooks, voice flow, slot service).
 *
 * <p><strong>Security rule (S1): runtime/webhook paths ONLY.</strong> {@link #find} returns the DECRYPTED API key and
 * webhook secret for ANY {@code tenantId}, without comparing it to {@code TenantContext} (a cache hit bypasses RLS and
 * {@code assertSameTenant}). Classes in {@code com.contactcenter.api..} (controllers) must not depend on
 * {@link VoicebotRuntimeConfig} or call {@link #find}: a controller that passes a path/body {@code tenantId} here would
 * leak secrets across tenants. REST uses the service of BE-321 that returns a masked view. There is no ArchUnit
 * infrastructure in the project to enforce this automatically; code review must.
 *
 * <p><strong>Caching and staleness (SLA).</strong> Local cache, TTL {@code voicebot.config-cache.ttl} (default 60 s,
 * hard upper bound 5 min), including negative results ("no row"/"not allowed"). Negative caching only absorbs repeated
 * lookups of the SAME tenantId; it is NOT a defence against an unauthenticated flood of random UUIDs (each is a new
 * key = one query) - webhook paths must authenticate/rate-limit before calling {@link #find}. A change is visible on the
 * instance that made it immediately after commit, on the others immediately after the Redis invalidation message
 * (best effort) and in the worst case (message lost) after one TTL: <em>enabling AND disabling (the kill switch of
 * {@code ai_agents_enabled}/{@code enabled}, and deleting the secrets) may take up to the TTL to take effect on another
 * instance.</em> The cached values are decrypted, so they live only in process memory, never in Redis.
 *
 * <p>Callable from any thread/path: the implementation sets the DB GUC (through the repository, in its own transaction,
 * so a caller's open transaction keeps its GUC) and {@code TenantContext} explicitly and restores the caller's previous
 * context afterwards.
 */
public interface VoicebotConfigProvider {

    /** The tenant's configuration regardless of its enabled/complete state; empty when none exists. */
    Optional<VoicebotRuntimeConfig> find(UUID tenantId);

    /** Platform permission {@code tenant.ai_agents_enabled}; false for an unknown tenant. Cached like {@link #find}. */
    boolean isAiAgentsAllowed(UUID tenantId);

    /** Drops the tenant's entries from this instance's caches (idempotent). */
    void invalidate(UUID tenantId);
}
