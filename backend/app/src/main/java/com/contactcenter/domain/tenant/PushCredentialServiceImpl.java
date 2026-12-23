package com.contactcenter.domain.tenant;

import com.contactcenter.domain.audit.AuditLogEvent;
import com.contactcenter.domain.audit.AuditLogService;
import com.contactcenter.domain.exception.PushCredentialException;
import com.contactcenter.domain.exception.PushCredentialException.Code;
import com.contactcenter.domain.exception.ResourceNotFoundException;
import com.contactcenter.domain.exception.TwilioApiException;
import com.contactcenter.domain.tenant.PushCredentialGateway.RemoteCredential;
import com.contactcenter.infrastructure.config.MobilePushProperties;
import com.contactcenter.infrastructure.config.TwilioProperties;
import com.contactcenter.security.TenantContext;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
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
 *   <li><b>Account:</b> a tenant with its own complete Twilio configuration (API key trio or Account SID + auth token,
 *       the same rule {@code TwilioTelephonyAdapter} uses) gets the credential in THAT account and the SID is stored in
 *       {@code tenant_twilio_config}. Any other tenant uses the global fallback account; there is no row to store a
 *       per-tenant SID in (no migration in this ticket), so the SID of the global account is found again through
 *       Twilio by the friendly name and cached briefly.</li>
 *   <li><b>No external I/O inside a transaction:</b> the config is read, Twilio is called without a transaction, then
 *       a short transaction stores the SID - after re-checking that the account credentials are still the ones used.</li>
 *   <li><b>Idempotent, never deleting:</b> known SID -> update in place; unknown / vanished -> find by friendly name ->
 *       update; else create. Deleting would drop device registrations (ADR-21).</li>
 *   <li><b>Secrets:</b> the service-account JSON is read from {@link MobilePushProperties} and passed to the gateway
 *       only. Logs, audit entries, exception messages and the status hold codes, flags and dates - never the secret and
 *       never Twilio's error text.</li>
 * </ul>
 */
@Slf4j
@Service
class PushCredentialServiceImpl implements PushCredentialService {

    static final String AUDIT_ENTITY_TYPE = "TENANT";
    static final String AUDIT_PROVISIONED = "TENANT_PUSH_CREDENTIAL_PROVISIONED";
    static final String AUDIT_FAILED = "TENANT_PUSH_CREDENTIAL_PROVISIONING_FAILED";
    private static final String GLOBAL_CACHE_KEY = "global";

    private final TenantTwilioConfigRepository configRepository;
    private final TenantRepository tenantRepository;
    private final PushCredentialGateway gateway;
    private final MobilePushProperties pushProperties;
    private final TwilioProperties twilioProperties;
    private final FcmServiceAccountValidator validator;
    private final PushCredentialErrorStore errorStore;
    private final AuditLogService auditLogService;
    private final TransactionTemplate transactionTemplate;
    private final Cache<String, RemoteCredential> globalCredentialCache;

    PushCredentialServiceImpl(TenantTwilioConfigRepository configRepository,
                              TenantRepository tenantRepository,
                              PushCredentialGateway gateway,
                              MobilePushProperties pushProperties,
                              TwilioProperties twilioProperties,
                              FcmServiceAccountValidator validator,
                              PushCredentialErrorStore errorStore,
                              AuditLogService auditLogService,
                              PlatformTransactionManager transactionManager) {
        this.configRepository = configRepository;
        this.tenantRepository = tenantRepository;
        this.gateway = gateway;
        this.pushProperties = pushProperties;
        this.twilioProperties = twilioProperties;
        this.validator = validator;
        this.errorStore = errorStore;
        this.auditLogService = auditLogService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.globalCredentialCache = Caffeine.newBuilder()
                .maximumSize(1)
                .expireAfterWrite(Duration.ofSeconds(Math.max(1, pushProperties.getGlobalSidCacheSeconds())))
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

        Optional<AccountSnapshot> own = ownAccount(tenantId);
        TwilioRestClient client = own.map(PushCredentialServiceImpl::buildClient)
                .orElseGet(this::globalClient);
        String friendlyName = pushProperties.getCredentialFriendlyName();

        UpsertResult result;
        try {
            result = upsert(client, own.map(AccountSnapshot::storedSid).orElse(null), friendlyName, secret);
        } catch (ApiException | ApiConnectionException e) {
            String code = failureCode(e);
            errorStore.record(tenantId, code);
            publishAudit(tenantId, AUDIT_FAILED, "{\"platform\":\"FCM\",\"error\":\"" + code + "\"}");
            log.warn("[PushCredential] Provisioning FCM nieudany: tenant={}, account={}, error={}",
                    tenantId, own.isPresent() ? "TENANT" : "GLOBAL", code);
            // Twilio's message and the exception are deliberately not propagated (not under our control).
            throw new PushCredentialException(Code.PUSH_PROVISIONING_FAILED,
                    "Twilio nie zalozylo poswiadczenia push (" + code + ")");
        }

        if (own.isPresent()) {
            storeSid(tenantId, own.get(), result.credential().sid());
        } else {
            globalCredentialCache.put(GLOBAL_CACHE_KEY, result.credential());
        }
        errorStore.clear(tenantId);
        publishAudit(tenantId, AUDIT_PROVISIONED, "{\"platform\":\"FCM\",\"account\":\""
                + (own.isPresent() ? "TENANT" : "GLOBAL") + "\",\"outcome\":\"" + result.outcome() + "\"}");
        log.info("[PushCredential] Provisioning FCM: tenant={}, account={}, outcome={}",
                tenantId, own.isPresent() ? "TENANT" : "GLOBAL", result.outcome());

        return statusOf(tenantId, ownAccount(tenantId)).withOutcome(result.outcome());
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
     * Stores SID + date in a short transaction, only when the account credentials are still the ones the credential was
     * created with (they may have been changed meanwhile; then the new account has no credential yet and the SID would
     * be stale from the first moment).
     */
    private void storeSid(UUID tenantId, AccountSnapshot used, String sid) {
        TenantContext.Snapshot previous = TenantContext.snapshot();
        try {
            // The caller is a SUPER_ADMIN of another tenant; the repository asserts the context tenant on save.
            TenantContext.setTenantId(tenantId);
            transactionTemplate.executeWithoutResult(status -> {
                TenantTwilioConfig config = configRepository.findByTenantId(tenantId)
                        .orElseThrow(PushCredentialServiceImpl::accountChanged);
                if (!used.sameAccountAs(config)) {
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
                "Poswiadczenia konta Twilio tenanta zmienily sie w trakcie operacji - powtorz zakladanie");
    }

    // =========================================================================
    // Status / app path
    // =========================================================================

    @Override
    public PushCredentialStatus getFcmStatus(UUID tenantId) {
        assertSuperAdmin();
        assertTenantExists(tenantId);
        return statusOf(tenantId, ownAccount(tenantId));
    }

    private PushCredentialStatus statusOf(UUID tenantId, Optional<AccountSnapshot> own) {
        boolean keyConfigured = StringUtils.hasText(pushProperties.getServiceAccountKey());
        Optional<PushCredentialErrorStore.LastError> lastError = errorStore.find(tenantId)
                // An error older than the last change of the account credentials describes another account.
                .filter(err -> own.map(a -> a.configUpdatedAt() == null || !err.at().isBefore(a.configUpdatedAt()))
                        .orElse(true));

        PushCredentialStatus.State state;
        Instant provisionedAt;
        if (own.isPresent()) {
            provisionedAt = own.get().storedSid() != null ? own.get().provisionedAt() : null;
            state = own.get().storedSid() != null ? PushCredentialStatus.State.CONFIGURED
                    : PushCredentialStatus.State.MISSING;
        } else {
            try {
                Optional<RemoteCredential> global = lookupGlobal();
                provisionedAt = global.map(RemoteCredential::updatedAt).orElse(null);
                state = global.isPresent() ? PushCredentialStatus.State.CONFIGURED : PushCredentialStatus.State.MISSING;
            } catch (ApiException | ApiConnectionException e) {
                String code = failureCode(e);
                return new PushCredentialStatus(PushCredentialStatus.State.ERROR, null,
                        PushCredentialStatus.Account.GLOBAL, keyConfigured, code, Instant.now(), null);
            }
        }
        if (lastError.isPresent()) {
            state = PushCredentialStatus.State.ERROR;
        }
        return new PushCredentialStatus(state, provisionedAt,
                own.isPresent() ? PushCredentialStatus.Account.TENANT : PushCredentialStatus.Account.GLOBAL,
                keyConfigured,
                lastError.map(PushCredentialErrorStore.LastError::code).orElse(null),
                lastError.map(PushCredentialErrorStore.LastError::at).orElse(null),
                null);
    }

    @Override
    public String requireFcmCredentialSid(UUID tenantId) {
        Optional<AccountSnapshot> own = ownAccount(tenantId);
        String sid;
        if (own.isPresent()) {
            sid = own.get().storedSid();
        } else {
            try {
                sid = lookupGlobal().map(RemoteCredential::sid).orElse(null);
            } catch (ApiException | ApiConnectionException e) {
                log.warn("[PushCredential] Odczyt poswiadczenia z globalnego konta Twilio nieudany: tenant={}, error={}",
                        tenantId, failureCode(e));
                throw new TwilioApiException("Nie udalo sie sprawdzic poswiadczen push w Twilio");
            }
        }
        if (!StringUtils.hasText(sid)) {
            throw new PushCredentialException(Code.PUSH_NOT_CONFIGURED,
                    "Aplikacja mobilna nie jest skonfigurowana dla tego tenanta (brak poswiadczen push)");
        }
        return sid;
    }

    /** SID of the credential in the global fallback account (found by friendly name, cached briefly). */
    private Optional<RemoteCredential> lookupGlobal() {
        RemoteCredential cached = globalCredentialCache.getIfPresent(GLOBAL_CACHE_KEY);
        if (cached != null) {
            return Optional.of(cached);
        }
        if (!StringUtils.hasText(twilioProperties.getAccountSid())) {
            return Optional.empty();
        }
        Optional<RemoteCredential> found = gateway.findFcm(buildGlobalClient(), pushProperties.getCredentialFriendlyName());
        found.ifPresent(c -> globalCredentialCache.put(GLOBAL_CACHE_KEY, c));
        return found;
    }

    // =========================================================================
    // Twilio accounts
    // =========================================================================

    /** The tenant's own complete Twilio configuration, or empty = the tenant runs on the global fallback account. */
    private Optional<AccountSnapshot> ownAccount(UUID tenantId) {
        return configRepository.findByTenantId(tenantId)
                .filter(c -> hasApiKey(c.getAccountSid(), c.getApiKeySid(), c.getApiKeySecret())
                        || (StringUtils.hasText(c.getAccountSid()) && StringUtils.hasText(c.getAuthToken())))
                .map(c -> new AccountSnapshot(c.getAccountSid(), c.getAuthToken(), c.getApiKeySid(),
                        c.getApiKeySecret(), c.getPushCredentialSidFcm(), c.getPushCredentialsProvisionedAt(),
                        c.getUpdatedAt()));
    }

    private static boolean hasApiKey(String accountSid, String apiKeySid, String apiKeySecret) {
        return StringUtils.hasText(accountSid) && StringUtils.hasText(apiKeySid) && StringUtils.hasText(apiKeySecret);
    }

    private static TwilioRestClient buildClient(AccountSnapshot a) {
        if (hasApiKey(a.accountSid(), a.apiKeySid(), a.apiKeySecret())) {
            return new TwilioRestClient.Builder(a.apiKeySid(), a.apiKeySecret()).accountSid(a.accountSid()).build();
        }
        return new TwilioRestClient.Builder(a.accountSid(), a.authToken()).build();
    }

    private TwilioRestClient globalClient() {
        if (!StringUtils.hasText(twilioProperties.getAccountSid())) {
            throw new PushCredentialException(Code.PUSH_NOT_CONFIGURED,
                    "Brak konta Twilio dla tenanta (ani wlasnej konfiguracji, ani globalnego konta)");
        }
        return buildGlobalClient();
    }

    private TwilioRestClient buildGlobalClient() {
        if (StringUtils.hasText(twilioProperties.getApiKeySid())
                && StringUtils.hasText(twilioProperties.getApiKeySecret())) {
            return new TwilioRestClient.Builder(twilioProperties.getApiKeySid(), twilioProperties.getApiKeySecret())
                    .accountSid(twilioProperties.getAccountSid()).build();
        }
        return new TwilioRestClient.Builder(twilioProperties.getAccountSid(), twilioProperties.getAuthToken()).build();
    }

    /** What the provisioning used; compared again before the SID is stored. Holds secrets: never logged, no toString use. */
    private record AccountSnapshot(String accountSid, String authToken, String apiKeySid, String apiKeySecret,
                                   String storedSid, Instant provisionedAt, Instant configUpdatedAt) {

        boolean sameAccountAs(TenantTwilioConfig c) {
            return Objects.equals(accountSid, c.getAccountSid())
                    && Objects.equals(authToken, c.getAuthToken())
                    && Objects.equals(apiKeySid, c.getApiKeySid())
                    && Objects.equals(apiKeySecret, c.getApiKeySecret());
        }

        @Override
        public String toString() {
            return "AccountSnapshot[redacted]";
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    /** Stable, secret-free description of a Twilio failure: HTTP-ish code of the API error or "NO_RESPONSE". */
    private static String failureCode(RuntimeException e) {
        if (e instanceof ApiException api) {
            return "TWILIO_" + (api.getCode() != null ? api.getCode() : api.getStatusCode());
        }
        return "TWILIO_NO_RESPONSE";
    }

    private static void assertSuperAdmin() {
        String role = TenantContext.getUserRole();
        if (!"SUPER_ADMIN".equals(role)) {
            log.warn("[PushCredential] Odmowa: rola={}, user={}", role, TenantContext.getUserIdOrNull());
            throw new AccessDeniedException("Poswiadczenia push zaklada wylacznie SUPER_ADMIN");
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
