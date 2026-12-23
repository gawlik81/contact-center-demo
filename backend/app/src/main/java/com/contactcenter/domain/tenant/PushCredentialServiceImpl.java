package com.contactcenter.domain.tenant;

import com.contactcenter.domain.audit.AuditLogEvent;
import com.contactcenter.domain.audit.AuditLogService;
import com.contactcenter.domain.exception.PushCredentialException;
import com.contactcenter.domain.exception.PushCredentialException.Code;
import com.contactcenter.domain.exception.ResourceNotFoundException;
import com.contactcenter.domain.exception.TwilioApiException;
import com.contactcenter.domain.tenant.PushCredentialGateway.RemoteCredential;
import com.contactcenter.domain.tenant.ResolvedTwilioAccount.Source;
import com.contactcenter.infrastructure.config.MobilePushProperties;
import com.contactcenter.security.TenantContext;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.twilio.exception.ApiConnectionException;
import com.twilio.exception.ApiException;
import com.twilio.http.TwilioRestClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * BE-351 / ADR-21. Design notes:
 * <ul>
 *   <li><b>Account:</b> decided by ONE {@link TwilioAccountResolver} (shared with the Voice token endpoint and BE-352):
 *       a tenant with its own complete Twilio configuration gets the credential in THAT account and the SID is stored in
 *       {@code tenant_twilio_config}; any other tenant uses the global fallback account, where there is no row to store
 *       a per-tenant SID in (no migration), so the SID is found again through Twilio by the friendly name and cached
 *       briefly (also "not found", so a missing credential does not turn every read into a Twilio call).</li>
 *   <li><b>Concurrency:</b> a Redis lock per TARGET account ({@link PushCredentialLock}) wraps find + create/update; a
 *       second caller does not wait but gets 409 {@code PUSH_PROVISIONING_IN_PROGRESS} (an admin operation; waiting would
 *       hold a request thread for up to the Twilio timeouts) and retries. A Redis outage fails closed (nothing created).</li>
 *   <li><b>No external I/O inside a transaction:</b> the config is read, Twilio is called without a transaction, then
 *       a short transaction (row locked {@code FOR UPDATE}) stores the SID - after re-checking the Account SID.</li>
 *   <li><b>Idempotent, never deleting:</b> known SID -> update in place; unknown / vanished -> find by friendly name ->
 *       update; else create. Deleting would drop device registrations (ADR-21).</li>
 *   <li><b>Secrets:</b> the service-account JSON is read from {@link MobilePushProperties} and passed to the gateway
 *       only. Logs, audit entries, exception messages and the status hold codes, flags and dates - never the secret,
 *       never Twilio's error text, never a cause (any RuntimeException from the SDK path is reduced to a stable code).</li>
 * </ul>
 */
@Slf4j
@Service
class PushCredentialServiceImpl implements PushCredentialService {

    static final String AUDIT_ENTITY_TYPE = "TENANT";
    static final String AUDIT_PROVISIONED = "TENANT_PUSH_CREDENTIAL_PROVISIONED";
    static final String AUDIT_FAILED = "TENANT_PUSH_CREDENTIAL_PROVISIONING_FAILED";
    private static final String GLOBAL_CACHE_KEY = "global";

    private final TwilioAccountResolver accountResolver;
    private final TenantTwilioConfigRepository configRepository;
    private final TenantRepository tenantRepository;
    private final PushCredentialGateway gateway;
    private final MobilePushProperties pushProperties;
    private final FcmServiceAccountValidator validator;
    private final PushCredentialErrorStore errorStore;
    private final PushCredentialLock lock;
    private final AuditLogService auditLogService;
    private final TransactionTemplate transactionTemplate;
    /** Global-account credential lookups: a hit lives {@code globalSidCacheSeconds}, "not found" the shorter negative TTL. */
    private final Cache<String, Optional<RemoteCredential>> globalCredentialCache;

    private final Object globalClientMonitor = new Object();
    private TwilioRestClient globalClient;
    private ClientKey globalClientKey;

    PushCredentialServiceImpl(TwilioAccountResolver accountResolver,
                              TenantTwilioConfigRepository configRepository,
                              TenantRepository tenantRepository,
                              PushCredentialGateway gateway,
                              MobilePushProperties pushProperties,
                              FcmServiceAccountValidator validator,
                              PushCredentialErrorStore errorStore,
                              PushCredentialLock lock,
                              AuditLogService auditLogService,
                              PlatformTransactionManager transactionManager) {
        this.accountResolver = accountResolver;
        this.configRepository = configRepository;
        this.tenantRepository = tenantRepository;
        this.gateway = gateway;
        this.pushProperties = pushProperties;
        this.validator = validator;
        this.errorStore = errorStore;
        this.lock = lock;
        this.auditLogService = auditLogService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        long hitNanos = Duration.ofSeconds(Math.max(1, pushProperties.getGlobalSidCacheSeconds())).toNanos();
        long missNanos = Duration.ofSeconds(Math.max(1, pushProperties.getGlobalSidNegativeCacheSeconds())).toNanos();
        this.globalCredentialCache = Caffeine.newBuilder()
                .maximumSize(1)
                .expireAfter(new Expiry<String, Optional<RemoteCredential>>() {
                    @Override
                    public long expireAfterCreate(String key, Optional<RemoteCredential> value, long currentTime) {
                        return value.isPresent() ? hitNanos : missNanos;
                    }

                    @Override
                    public long expireAfterUpdate(String key, Optional<RemoteCredential> value, long currentTime,
                                                  long currentDuration) {
                        return value.isPresent() ? hitNanos : missNanos;
                    }

                    @Override
                    public long expireAfterRead(String key, Optional<RemoteCredential> value, long currentTime,
                                                long currentDuration) {
                        return currentDuration;
                    }
                })
                .build();
    }

    // =========================================================================
    // Provisioning
    // =========================================================================

    @Override
    public PushCredentialStatus provisionFcm(UUID tenantId) {
        assertSuperAdmin();
        assertTenantExists(tenantId);

        String secret = pushProperties.getServiceAccountKey();
        validator.validate(secret);

        ResolvedTwilioAccount account = accountResolver.resolve(tenantId)
                .orElseThrow(() -> new PushCredentialException(Code.PUSH_NOT_CONFIGURED,
                        "Brak konta Twilio dla tenanta (ani własnej konfiguracji, ani globalnego konta)"));
        String friendlyName = pushProperties.getCredentialFriendlyName();
        String accountLabel = account.source().name();

        String lockToken = acquireLock(account.accountSid());
        UpsertResult result;
        try {
            result = upsert(clientFor(account), account.pushCredentialSidFcm(), friendlyName, secret);
        } catch (RuntimeException e) {
            // Any failure of the SDK path (ApiException, ApiConnectionException, AuthenticationException, parsing, ...)
            // is reduced to a stable code: Twilio's message and the exception itself are deliberately not propagated
            // (not under our control; may quote the request).
            String code = failureCode(e);
            errorStore.record(tenantId, code);
            publishAudit(tenantId, AUDIT_FAILED, "{\"platform\":\"FCM\",\"error\":\"" + code + "\"}");
            log.warn("[PushCredential] Provisioning FCM nieudany: tenant={}, account={}, error={}, exception={}",
                    tenantId, accountLabel, code, e.getClass().getSimpleName());
            throw new PushCredentialException(Code.PUSH_PROVISIONING_FAILED,
                    "Twilio nie założyło poświadczenia push (" + code + ")");
        } finally {
            lock.release(account.accountSid(), lockToken);
        }

        if (account.source() == Source.TENANT) {
            storeSid(tenantId, account, result.credential().sid());
        } else {
            globalCredentialCache.put(GLOBAL_CACHE_KEY, Optional.of(result.credential()));
        }
        errorStore.clear(tenantId);
        publishAudit(tenantId, AUDIT_PROVISIONED, "{\"platform\":\"FCM\",\"account\":\""
                + accountLabel + "\",\"outcome\":\"" + result.outcome() + "\"}");
        log.info("[PushCredential] Provisioning FCM: tenant={}, account={}, outcome={}",
                tenantId, accountLabel, result.outcome());

        return statusOf(tenantId, accountResolver.resolve(tenantId)).withOutcome(result.outcome());
    }

    /** Takes the per-account lock; busy -> 409 PUSH_PROVISIONING_IN_PROGRESS, store failure -> fail closed (502). */
    private String acquireLock(String accountSid) {
        Optional<String> token;
        try {
            token = lock.tryAcquire(accountSid);
        } catch (RuntimeException e) {
            log.warn("[PushCredential] Blokada provisioningu niedostepna (Redis): error={}", e.getClass().getSimpleName());
            throw new PushCredentialException(Code.PUSH_PROVISIONING_FAILED,
                    "Nie można teraz założyć poświadczeń push (blokada niedostępna). Spróbuj ponownie za chwilę");
        }
        return token.orElseThrow(() -> new PushCredentialException(Code.PUSH_PROVISIONING_IN_PROGRESS,
                "Zakładanie poświadczeń push dla tego konta Twilio już trwa. Spróbuj ponownie za chwilę"));
    }

    private UpsertResult upsert(TwilioRestClient client, String knownSid, String friendlyName, String secret) {
        if (knownSid != null) {
            try {
                return new UpsertResult(gateway.updateFcm(client, knownSid, friendlyName, secret), "UPDATED");
            } catch (ApiException e) {
                if (!Integer.valueOf(404).equals(e.getStatusCode())) {
                    throw e;
                }
                log.info("[PushCredential] Zapisany SID nie istnieje juz w koncie Twilio - szukam po nazwie");
            }
        }
        Optional<RemoteCredential> existing = gateway.findFcm(client, friendlyName);
        if (existing.isPresent()) {
            return new UpsertResult(gateway.updateFcm(client, existing.get().sid(), friendlyName, secret), "UPDATED");
        }
        return new UpsertResult(gateway.createFcm(client, friendlyName, secret), "CREATED");
    }

    private record UpsertResult(RemoteCredential credential, String outcome) {
    }

    /**
     * Stores SID + date in a short transaction (config row locked {@code FOR UPDATE}, so a concurrent
     * {@code saveConfig} cannot overwrite the pair with a stale full-row UPDATE), only when the Account SID is still the
     * one the credential was created in. Rotating a secret of the same account does not matter: the credential stays
     * valid for it.
     */
    private void storeSid(UUID tenantId, ResolvedTwilioAccount used, String sid) {
        TenantContext.Snapshot previous = TenantContext.snapshot();
        try {
            // The caller is a SUPER_ADMIN of another tenant; the repository asserts the context tenant on save.
            TenantContext.setTenantId(tenantId);
            transactionTemplate.executeWithoutResult(status -> {
                TenantTwilioConfig config = configRepository.findByTenantIdForUpdate(tenantId)
                        .orElseThrow(PushCredentialServiceImpl::accountChanged);
                if (!Objects.equals(used.accountSid(), config.getAccountSid())) {
                    throw accountChanged();
                }
                config.setPushCredentialSidFcm(sid);
                config.setPushCredentialsProvisionedAt(Instant.now());
                configRepository.save(config);
            });
        } finally {
            TenantContext.clear();
            TenantContext.restore(previous);
        }
    }

    private static PushCredentialException accountChanged() {
        return new PushCredentialException(Code.PUSH_TENANT_ACCOUNT_CHANGED,
                "Konto Twilio tenanta zmieniło się w trakcie operacji - powtórz zakładanie poświadczeń");
    }

    // =========================================================================
    // Status / app path
    // =========================================================================

    @Override
    public PushCredentialStatus getFcmStatus(UUID tenantId) {
        assertSuperAdmin();
        assertTenantExists(tenantId);
        return statusOf(tenantId, accountResolver.resolve(tenantId));
    }

    private PushCredentialStatus statusOf(UUID tenantId, Optional<ResolvedTwilioAccount> account) {
        boolean keyConfigured = StringUtils.hasText(pushProperties.getServiceAccountKey());
        boolean signingKey = account.map(ResolvedTwilioAccount::hasApiKey).orElse(false);
        PushCredentialStatus.Account kind = account.map(a -> a.source() == Source.TENANT)
                .orElse(false) ? PushCredentialStatus.Account.TENANT : PushCredentialStatus.Account.GLOBAL;
        // A remembered error is dropped by TenantTwilioConfigService when the account credentials change, so whatever
        // is stored here still describes the current account.
        Optional<PushCredentialErrorStore.LastError> lastError = errorStore.find(tenantId);
        String lastErrorCode = lastError.map(PushCredentialErrorStore.LastError::code).orElse(null);
        Instant lastErrorAt = lastError.map(PushCredentialErrorStore.LastError::at).orElse(null);

        PushCredentialStatus.State state;
        Instant provisionedAt;
        if (account.isPresent() && account.get().source() == Source.TENANT) {
            ResolvedTwilioAccount own = account.get();
            boolean stored = own.pushCredentialSidFcm() != null;
            provisionedAt = stored ? own.pushCredentialsProvisionedAt() : null;
            state = stored ? PushCredentialStatus.State.CONFIGURED : PushCredentialStatus.State.MISSING;
        } else if (account.isPresent()) {
            try {
                Optional<RemoteCredential> global = lookupGlobal(account.get());
                provisionedAt = global.map(RemoteCredential::updatedAt).orElse(null);
                state = global.isPresent() ? PushCredentialStatus.State.CONFIGURED : PushCredentialStatus.State.MISSING;
            } catch (RuntimeException e) {
                // Reading the status failed: that is not a failed provisioning, so no lastErrorAt = now. A genuine
                // earlier provisioning error (if any) is still reported as it was.
                String code = failureCode(e);
                log.warn("[PushCredential] Odczyt statusu z globalnego konta Twilio nieudany: tenant={}, error={}, "
                        + "exception={}", tenantId, code, e.getClass().getSimpleName());
                return new PushCredentialStatus(PushCredentialStatus.State.UNKNOWN, null, kind, keyConfigured,
                        signingKey, lastErrorCode, lastErrorAt, code, null);
            }
        } else {
            provisionedAt = null;
            state = PushCredentialStatus.State.MISSING;
        }
        if (lastError.isPresent()) {
            state = PushCredentialStatus.State.ERROR;
        }
        return new PushCredentialStatus(state, provisionedAt, kind, keyConfigured, signingKey, lastErrorCode,
                lastErrorAt, null, null);
    }

    @Override
    public FcmCredentialRef requireFcmCredential(UUID tenantId) {
        ResolvedTwilioAccount account = accountResolver.resolve(tenantId)
                .orElseThrow(PushCredentialServiceImpl::notConfigured);
        if (!account.hasApiKey()) {
            // The credential would sit in this account but no key exists to sign the token with; falling back to another
            // account's key would produce a token Twilio rejects (and a push that never arrives, unseen by the app).
            log.info("[PushCredential] Konto Twilio bez klucza API - aplikacja mobilna niedostepna: tenant={}, account={}",
                    tenantId, account.source());
            throw new PushCredentialException(Code.TWILIO_APIKEY_MISSING,
                    "Aplikacja mobilna jest niedostępna: konto Twilio tenanta nie ma klucza API");
        }
        String sid;
        if (account.source() == Source.TENANT) {
            sid = account.pushCredentialSidFcm();
        } else {
            try {
                sid = lookupGlobal(account).map(RemoteCredential::sid).orElse(null);
            } catch (RuntimeException e) {
                log.warn("[PushCredential] Odczyt poswiadczenia z globalnego konta Twilio nieudany: tenant={}, error={}, "
                        + "exception={}", tenantId, failureCode(e), e.getClass().getSimpleName());
                throw new TwilioApiException("Nie udało się sprawdzić poświadczeń push w Twilio");
            }
        }
        if (!StringUtils.hasText(sid)) {
            throw notConfigured();
        }
        return new FcmCredentialRef(sid, account);
    }

    private static PushCredentialException notConfigured() {
        return new PushCredentialException(Code.PUSH_NOT_CONFIGURED,
                "Aplikacja mobilna nie jest skonfigurowana dla tego tenanta (brak poświadczeń push)");
    }

    /**
     * Credential of the global fallback account (found by friendly name). Hit AND "not found" are cached (different
     * TTLs); the loader runs once per miss even under concurrent callers, and a failure is not cached.
     */
    private Optional<RemoteCredential> lookupGlobal(ResolvedTwilioAccount global) {
        return globalCredentialCache.get(GLOBAL_CACHE_KEY,
                key -> gateway.findFcm(clientFor(global), pushProperties.getCredentialFriendlyName()));
    }

    // =========================================================================
    // Twilio clients
    // =========================================================================

    private TwilioRestClient clientFor(ResolvedTwilioAccount account) {
        if (account.source() == Source.GLOBAL) {
            return globalClient(account);
        }
        // Per provisioning of a tenant account (rare admin operation): not cached, the account may change any time.
        return build(account);
    }

    /** One client for the global account for the life of the process (rebuilt only if its credentials changed). */
    private TwilioRestClient globalClient(ResolvedTwilioAccount account) {
        ClientKey key = new ClientKey(account.accountSid(), account.authToken(), account.apiKeySid(),
                account.apiKeySecret());
        synchronized (globalClientMonitor) {
            if (globalClient == null || !key.equals(globalClientKey)) {
                globalClient = build(account);
                globalClientKey = key;
            }
            return globalClient;
        }
    }

    private static TwilioRestClient build(ResolvedTwilioAccount a) {
        if (a.hasApiKey()) {
            return new TwilioRestClient.Builder(a.apiKeySid(), a.apiKeySecret()).accountSid(a.accountSid()).build();
        }
        return new TwilioRestClient.Builder(a.accountSid(), a.authToken()).build();
    }

    /** Holds secrets for an equality check only: never logged. */
    private record ClientKey(String accountSid, String authToken, String apiKeySid, String apiKeySecret) {
        @Override
        public String toString() {
            return "ClientKey[redacted]";
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    /** Stable, secret-free description of a failure: the API error code, NO_RESPONSE (network) or UNEXPECTED. */
    private static String failureCode(RuntimeException e) {
        if (e instanceof ApiException api) {
            return "TWILIO_" + (api.getCode() != null ? api.getCode() : api.getStatusCode());
        }
        if (e instanceof ApiConnectionException) {
            return "TWILIO_NO_RESPONSE";
        }
        return "TWILIO_UNEXPECTED";
    }

    private static void assertSuperAdmin() {
        String role = TenantContext.getUserRole();
        if (!"SUPER_ADMIN".equals(role)) {
            log.warn("[PushCredential] Odmowa: rola={}, user={}", role, TenantContext.getUserIdOrNull());
            throw new AccessDeniedException("Poświadczenia push zakłada wyłącznie SUPER_ADMIN");
        }
    }

    private void assertTenantExists(UUID tenantId) {
        if (!tenantRepository.existsById(tenantId)) {
            throw new ResourceNotFoundException("Tenant nie istnieje: " + tenantId);
        }
    }

    private void publishAudit(UUID tenantId, String action, String newValue) {
        try {
            auditLogService.publishAuditEvent(new AuditLogEvent(
                    TenantContext.getTenantIdOrNull(), TenantContext.getUserIdOrNull(), action, AUDIT_ENTITY_TYPE,
                    tenantId, null, newValue, null, null, Instant.now()));
        } catch (RuntimeException e) {
            log.error("[PushCredential] Nie udalo sie opublikowac audytu {}: tenant={}, error={}",
                    action, tenantId, e.getClass().getSimpleName());
        }
    }
}
