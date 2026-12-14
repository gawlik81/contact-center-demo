package com.contactcenter.domain.voicebot;

import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConfigRequest;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConfigResponse;
import com.contactcenter.domain.audit.AuditLogService;
import com.contactcenter.domain.exception.CrossTenantAccessException;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsVoicebot;
import com.contactcenter.security.TenantContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Implementation of {@link VoicebotConfigService}.
 *
 * <p><strong>Secrets.</strong> The API key is validated (non-blank, header-safe) BEFORE it reaches the entity, so it is
 * never encrypted blank. Nothing here logs, audits or returns a secret: the audit entry lists the NAMES of the secrets
 * that changed, the response carries flags and a mask only.
 *
 * <p><strong>Concurrency.</strong> The write goes through {@code save(config, expectedVersion)} with the version of the
 * request (a freshly loaded entity always has the current version, so only an explicit comparison catches a stale
 * client); a parallel writer that gets there first fails on {@code @Version} - both end as 409 {@code VERSION_CONFLICT}.
 *
 * <p><strong>Tenant context.</strong> Runs on the REST path: {@code TenantContext} is set by the filter and is never
 * cleared here. The repository sets the DB GUC from the explicit tenant id.
 */
@Slf4j
@Service
class VoicebotConfigServiceImpl implements VoicebotConfigService {

    static final int MAX_CONCURRENT_CALLS_LIMIT = 1000;
    static final int MAX_API_KEY_LENGTH = 512;
    /** Visible characters of a mask; shorter keys are masked completely. */
    private static final int MIN_LENGTH_FOR_PARTIAL_MASK = 32;

    static final String AGENT_ID_ERROR = "Identyfikator agenta: do " + VoicebotAgentIds.MAX_LENGTH
            + " znaków - tylko litery, cyfry, '_' i '-' (wklej sam identyfikator, nie adres)";
    static final String UNIQUE_TENANT_CONSTRAINT = "uq_tenant_voicebot_config";
    static final String AUDIT_ENTITY_TYPE = "VOICEBOT_CONFIG";
    static final String AUDIT_CREATED = "VOICEBOT_CONFIG_CREATED";
    static final String AUDIT_UPDATED = "VOICEBOT_CONFIG_UPDATED";
    static final String AUDIT_DELETED = "VOICEBOT_CONFIG_DELETED";

    /** Header-safe: printable ASCII without space (as {@code HEADER_SAFE} of the PoC properties). */
    static final Pattern HEADER_SAFE = Pattern.compile("[\\x21-\\x7E]+");

    /**
     * The placeholder {@code app.base-url} falls back to in {@code application.yml} when {@code APP_BASE_URL} is not
     * set (a developer's tunnel). Kept equal to the file by a test.
     */
    static final String BUILT_IN_DEFAULT_BASE_URL = "https://rafaela-uncalumnious-refreshedly.ngrok-free.dev";

    private final TenantVoicebotConfigRepository repository;
    private final TenantService tenantService;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    /** false = blank, an unfilled template value, or the built-in default left in prod: the URLs are withheld. */
    private final boolean baseUrlUsable;
    private final Integer platformCeiling;
    private final Clock clock;
    private final VoicebotAuditPublisher auditPublisher;

    @Autowired
    VoicebotConfigServiceImpl(TenantVoicebotConfigRepository repository,
                              TenantService tenantService,
                              AuditLogService auditLogService,
                              ObjectMapper objectMapper,
                              @Value("${app.base-url:http://localhost:8080}") String appBaseUrl,
                              VoicebotPlatformProperties platformProperties,
                              Environment environment) {
        // single source of truth shared with the slot counter (BE-327)
        this(repository, tenantService, auditLogService, objectMapper, appBaseUrl,
                platformProperties.getGlobalMaxConcurrentCalls(), environment,
                Clock.systemUTC());
    }

    /** Explicit ceiling (tests); production takes it from {@link VoicebotPlatformProperties}. */
    VoicebotConfigServiceImpl(TenantVoicebotConfigRepository repository,
                              TenantService tenantService,
                              AuditLogService auditLogService,
                              ObjectMapper objectMapper,
                              String appBaseUrl,
                              Integer platformCeiling,
                              Environment environment) {
        this(repository, tenantService, auditLogService, objectMapper, appBaseUrl, platformCeiling, environment,
                Clock.systemUTC());
    }

    /** The clock decides whether the transition window of the previous tool secret is still open (tests inject it). */
    VoicebotConfigServiceImpl(TenantVoicebotConfigRepository repository,
                              TenantService tenantService,
                              AuditLogService auditLogService,
                              ObjectMapper objectMapper,
                              String appBaseUrl,
                              Integer platformCeiling,
                              Environment environment,
                              Clock clock) {
        this.clock = clock;
        this.auditPublisher = new VoicebotAuditPublisher(auditLogService, objectMapper);
        this.repository = repository;
        this.tenantService = tenantService;
        this.auditLogService = auditLogService;
        this.objectMapper = objectMapper;
        this.baseUrl = StringUtils.trimTrailingCharacter(appBaseUrl == null ? "" : appBaseUrl.trim(), '/');
        this.baseUrlUsable = isUsableBaseUrl(this.baseUrl, environment);
        if (!baseUrlUsable) {
            log.warn("[VoicebotConfig] app.base-url is blank, a template placeholder or the built-in default in the prod profile: webhook URLs "
                    + "are withheld from the API (set APP_BASE_URL)");
        }
        // VoicebotPlatformProperties#globalMaxConcurrentCalls (BE-323); null = no platform ceiling.
        this.platformCeiling = platformCeiling != null && platformCeiling > 0 ? platformCeiling : null;
    }

    /**
     * Blank is never usable, and neither is an unfilled template value containing "PLACEHOLDER" (DEPLOYMENT.md). In prod the built-in placeholder is not either: pasted into ElevenLabs it would send
     * escalations and transcripts nowhere, silently. An explicitly configured address is always shown, whatever the
     * host (a tunnel such as ngrok included), also when {@code APP_BASE_URL} repeats the placeholder: that is the
     * operator's own tunnel.
     */
    private static boolean isUsableBaseUrl(String baseUrl, Environment environment) {
        if (baseUrl.isEmpty() || baseUrl.toUpperCase(Locale.ROOT).contains("PLACEHOLDER")) {
            return false;
        }
        return !environment.acceptsProfiles(Profiles.of("prod"))
                || !BUILT_IN_DEFAULT_BASE_URL.equalsIgnoreCase(baseUrl)
                || StringUtils.hasText(environment.getProperty("APP_BASE_URL"));
    }

    // ------------------------------------------------------------------------------------------------ read

    @Override
    @Transactional(readOnly = true)
    public VoicebotConfigResponse get(UUID tenantId) {
        assertCallerTenant(tenantId);
        boolean allowed = tenantService.isAiAgentsEnabled(tenantId);
        return repository.findByTenantId(tenantId)
                .map(config -> toResponse(config, allowed))
                .orElseGet(() -> emptyResponse(tenantId, allowed));
    }

    // ------------------------------------------------------------------------------------------------ write

    @Override
    @Transactional
    public VoicebotConfigResponse save(UUID tenantId, VoicebotConfigRequest request) {
        assertCallerTenant(tenantId);
        // Read BEFORE the entity is changed: a query between a change and repository.save() makes Hibernate's
        // auto-flush check bump @Version in memory, and the client's correct version is then rejected (BE-332).
        boolean allowed = tenantService.isAiAgentsEnabled(tenantId);
        Optional<TenantVoicebotConfig> existing = repository.findByTenantId(tenantId);
        boolean isNew = existing.isEmpty();
        // Before any field rule: a stale client must get 409, not an error about values it has not seen yet.
        if (request != null
                && !Objects.equals(request.version(), existing.map(TenantVoicebotConfig::getVersion).orElse(null))) {
            throw versionConflict(tenantId);
        }
        Validated input = validate(request, existing.orElse(null));
        TenantVoicebotConfig config = existing.orElseGet(() -> TenantVoicebotConfig.newFor(tenantId));

        AuditSnapshot before = isNew ? null : AuditSnapshot.of(config);

        config.setEnabled(input.enabled());
        if (input.region() != null) {
            config.setRegion(input.region());
        }
        config.setAgentId(input.agentId());
        boolean apiKeyChanged = input.apiKey() != null && !input.apiKey().equals(config.getApiKey());
        if (input.apiKey() != null) {
            config.setApiKey(input.apiKey());
        }
        config.setMaxConcurrentCalls(input.maxConcurrentCalls());

        if (config.isEnabled()) {
            requireCanBeEnabled(config, allowed);
        }

        if (!isNew && !apiKeyChanged && AuditSnapshot.of(config).equals(before)) {
            // nothing changed: no write (updatedBy/version stay), no audit entry, no cache invalidation
            log.debug("[VoicebotConfig] No-op save: tenant={}", tenantId);
            return toResponse(config, allowed);
        }
        config.setUpdatedBy(TenantContext.getUserIdOrNull());

        TenantVoicebotConfig saved;
        try {
            saved = repository.save(config, input.version());
        } catch (OptimisticLockingFailureException e) {
            throw versionConflict(tenantId);
        } catch (DataIntegrityViolationException e) {
            if (isNew && isTenantUniqueViolation(e)) {
                // a parallel first save won the unique(tenant_id) race; any other violation is not a version conflict
                throw versionConflict(tenantId);
            }
            throw e;
        }

        log.info("[VoicebotConfig] Saved: tenant={}, enabled={}, region={}, version={}, apiKeyChanged={}",
                tenantId, saved.isEnabled(), saved.getRegion(), saved.getVersion(), apiKeyChanged);
        publishAuditAfterCommit(isNew ? AUDIT_CREATED : AUDIT_UPDATED, saved.getId(), before,
                AuditSnapshot.of(saved), apiKeyChanged ? List.of("apiKey") : List.of());
        return toResponse(saved, allowed);
    }

    @Override
    @Transactional
    public boolean delete(UUID tenantId, Long version) {
        assertCallerTenant(tenantId);
        if (version == null) {
            throw new VoicebotConfigValidationException(Map.of("version", "Wersja konfiguracji jest wymagana"));
        }
        Optional<TenantVoicebotConfig> existing = repository.findByTenantId(tenantId);
        if (existing.isEmpty()) {
            return false;
        }
        TenantVoicebotConfig config = existing.get();
        if (!version.equals(config.getVersion())) {
            throw versionConflict(tenantId);
        }
        AuditSnapshot before = AuditSnapshot.of(config);
        UUID id = config.getId();
        // guarded by the version in the statement itself: a save that slips in between makes it a 409, not a lost update
        if (!repository.deleteByTenantId(tenantId, version)) {
            throw versionConflict(tenantId);
        }
        log.info("[VoicebotConfig] Deleted: tenant={}", tenantId);
        publishAuditAfterCommit(AUDIT_DELETED, id, before, null, List.of());
        return true;
    }

    // ------------------------------------------------------------------------------------------------ rules

    /**
     * Defence in depth: the repository reads by its explicit tenant argument (it sets the GUC itself), so a caller
     * passing another tenant's id would read that tenant's row. The REST path takes the id from the context; this makes
     * a mismatch fail loudly instead of leaking.
     */
    static void assertCallerTenant(UUID tenantId) {
        UUID contextTenant = TenantContext.getTenantId();
        if (!contextTenant.equals(tenantId)) {
            throw new CrossTenantAccessException(null, contextTenant, tenantId);
        }
    }

    private static void requireCanBeEnabled(TenantVoicebotConfig config, boolean allowed) {
        if (!allowed) {
            throw new VoicebotConfigConflictException(VoicebotConfigConflictException.Code.AI_AGENTS_NOT_ALLOWED,
                    "Agenci AI nie są włączeni dla tej firmy - skontaktuj się z administratorem platformy");
        }
        List<String> missing = missingParts(config);
        if (!missing.isEmpty()) {
            throw new VoicebotConfigConflictException(VoicebotConfigConflictException.Code.CONFIGURATION_INCOMPLETE,
                    "Nie można włączyć voicebota - brakuje: " + String.join(", ", missing));
        }
    }

    private static List<String> missingParts(TenantVoicebotConfig config) {
        List<String> missing = new ArrayList<>(3);
        if (config.getAgentId() == null) {
            missing.add("agentId");
        }
        if (config.getApiKey() == null) {
            missing.add("apiKey");
        }
        if (config.getToolSecretSha256() == null) {
            missing.add("toolSecret");
        }
        return missing;
    }

    /** True only for the unique constraint on tenant_id (by name, through the cause chain). */
    static boolean isTenantUniqueViolation(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof org.hibernate.exception.ConstraintViolationException cve
                    && UNIQUE_TENANT_CONSTRAINT.equals(cve.getConstraintName())) {
                return true;
            }
            if (t.getMessage() != null && t.getMessage().contains(UNIQUE_TENANT_CONSTRAINT)) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }

    static VoicebotConfigConflictException versionConflict(UUID tenantId) {
        log.info("[VoicebotConfig] Stale version rejected: tenant={}", tenantId);
        return new VoicebotConfigConflictException(VoicebotConfigConflictException.Code.VERSION_CONFLICT,
                "Konfiguracja została zmieniona przez inną osobę. Odśwież dane i spróbuj ponownie.");
    }

    /** Validated and normalised request: {@code apiKey} null = keep, {@code region} null = keep. */
    private record Validated(boolean enabled, VoicebotRegion region, String agentId, String apiKey,
                             Integer maxConcurrentCalls, Long version) {
    }

    private static Validated validate(VoicebotConfigRequest request, TenantVoicebotConfig stored) {
        if (request == null) {
            throw new VoicebotConfigValidationException(Map.of("body", "Brak treści żądania"));
        }
        Map<String, String> errors = new LinkedHashMap<>();

        if (request.enabled() == null) {
            errors.put("enabled", "Pole jest wymagane");
        }

        VoicebotRegion region = null;
        if (request.region() != null) {
            try {
                region = VoicebotRegion.valueOf(request.region().trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                errors.put("region", "Dozwolone wartości: US, EU, IN, SG");
            }
        }

        // PUT is a full replace and the form sends the stored id back: only a NEW value is held to the rule, so that
        // an id saved before the rule does not block other changes (above all switching the bot off).
        String agentId = request.agentId() != null && !request.agentId().isBlank() ? request.agentId().trim() : null;
        if (agentId != null && (stored == null || !agentId.equals(stored.getAgentId())) && !VoicebotAgentIds.isValid(agentId)) {
            errors.put("agentId", AGENT_ID_ERROR);
        }

        String apiKey = null;
        if (request.apiKey() != null && !request.apiKey().isEmpty()) {
            // blank (whitespace only) is an input mistake, not "keep": rejected before it could be encrypted
            String trimmed = request.apiKey().trim();
            if (trimmed.isEmpty()) {
                errors.put("apiKey", "Klucz API nie może być pusty");
            } else if (trimmed.length() > MAX_API_KEY_LENGTH || !HEADER_SAFE.matcher(trimmed).matches()) {
                errors.put("apiKey", "Klucz API zawiera niedozwolone znaki lub jest zbyt długi");
            } else {
                apiKey = trimmed;
            }
        }

        // The key belongs to the region of its account: the stored one must never be sent to another region.
        boolean noNewKey = request.apiKey() == null || request.apiKey().isEmpty();
        if (region != null && noNewKey && stored != null && stored.getApiKey() != null
                && region != stored.getRegion()) {
            errors.put("apiKey", "Po zmianie regionu podaj klucz API z konta w nowym regionie");
        }

        // The limit is an explicit choice (OD-4): a number 0..1000 XOR unlimited=true. Absent is never "no limit".
        Integer limit = request.maxConcurrentCalls();
        boolean unlimited = Boolean.TRUE.equals(request.unlimited());
        if (unlimited && limit != null) {
            errors.put("maxConcurrentCalls", "Podaj limit (0-" + MAX_CONCURRENT_CALLS_LIMIT
                    + ") albo unlimited=true, nie oba naraz");
        } else if (!unlimited && limit == null) {
            errors.put("maxConcurrentCalls", "Wybierz limit rozmów (0-" + MAX_CONCURRENT_CALLS_LIMIT
                    + ", 0 = bot wstrzymany) albo unlimited=true (bez limitu firmy)");
        } else if (limit != null && (limit < 0 || limit > MAX_CONCURRENT_CALLS_LIMIT)) {
            errors.put("maxConcurrentCalls", "Dozwolony zakres: 0-" + MAX_CONCURRENT_CALLS_LIMIT
                    + " (0 = bot wstrzymany)");
        }
        if (unlimited) {
            limit = null;
        }

        if (!errors.isEmpty()) {
            throw new VoicebotConfigValidationException(errors);
        }
        return new Validated(request.enabled(), region, agentId, apiKey, limit, request.version());
    }

    // ------------------------------------------------------------------------------------------------ response

    private VoicebotConfigResponse toResponse(TenantVoicebotConfig c, boolean allowed) {
        boolean apiKeyConfigured = c.getApiKey() != null;
        boolean toolSecretConfigured = c.getToolSecretSha256() != null;
        boolean webhookSecretConfigured = c.getWebhookSecret() != null;
        List<String> missing = missingParts(c);

        List<String> warnings = new ArrayList<>();
        if (!allowed) {
            warnings.add("AI_AGENTS_NOT_ALLOWED");
        }
        if (c.getAgentId() == null) {
            warnings.add("AGENT_ID_MISSING");
        }
        if (!apiKeyConfigured) {
            warnings.add("API_KEY_MISSING");
        }
        if (!toolSecretConfigured) {
            warnings.add("TOOL_SECRET_MISSING");
        }
        if (!webhookSecretConfigured) {
            // the bot works, only the post-call webhook (transcripts) is rejected
            warnings.add("WEBHOOK_SECRET_MISSING");
        }
        if (c.getMaxConcurrentCalls() != null && c.getMaxConcurrentCalls() == 0) {
            warnings.add("BOT_PAUSED");
        }
        if (!baseUrlUsable) {
            warnings.add("BASE_URL_NOT_CONFIGURED");
        }

        String status;
        if (!missing.isEmpty()) {
            status = "INCOMPLETE";
        } else if (!c.isEnabled()) {
            status = "DISABLED";
        } else if (!allowed) {
            status = "NOT_ALLOWED";
        } else {
            status = "ACTIVE";
        }

        return new VoicebotConfigResponse(
                true, allowed, c.isEnabled(), c.getRegion().name(), c.getAgentId(),
                mask(c.getApiKey()), apiKeyConfigured, toolSecretConfigured, c.getToolSecretRotatedAt(),
                webhookSecretConfigured, c.getMaxConcurrentCalls(), c.getMaxConcurrentCalls() == null,
                effectiveLimit(c.getMaxConcurrentCalls()),
                c.getVersion(), c.getUpdatedAt(), c.getUpdatedBy(), status, List.copyOf(warnings),
                escalateUrl(c.getTenantId()), saveDataUrl(c.getTenantId()), postCallUrl(c.getTenantId()),
                TOOL_SECRET_HEADER, ElevenLabsVoicebot.SESSION_TOKEN_VARIABLE, previousValidUntil(c));
    }

    private VoicebotConfigResponse emptyResponse(UUID tenantId, boolean allowed) {
        List<String> warnings = new ArrayList<>();
        if (!allowed) {
            warnings.add("AI_AGENTS_NOT_ALLOWED");
        }
        if (!baseUrlUsable) {
            warnings.add("BASE_URL_NOT_CONFIGURED");
        }
        return new VoicebotConfigResponse(
                false, allowed, false, VoicebotRegion.US.name(), null, null, false, false, null, false,
                null, false, effectiveLimit(null), null, null, null, "NOT_CONFIGURED", List.copyOf(warnings),
                escalateUrl(tenantId), saveDataUrl(tenantId), postCallUrl(tenantId),
                TOOL_SECRET_HEADER, ElevenLabsVoicebot.SESSION_TOKEN_VARIABLE, null);
    }

    /** End of the transition window of the previous tool secret, only while the window is still open. */
    private Instant previousValidUntil(TenantVoicebotConfig c) {
        Instant until = c.getToolSecretPreviousExpiresAt();
        return c.getToolSecretPreviousSha256() != null && until != null && clock.instant().isBefore(until)
                ? until : null;
    }

    /** min(tenant limit, platform ceiling); null only when neither exists. */
    private Integer effectiveLimit(Integer tenantLimit) {
        if (tenantLimit == null) {
            return platformCeiling;
        }
        return platformCeiling == null ? tenantLimit : Math.min(tenantLimit, platformCeiling);
    }

    private String escalateUrl(UUID tenantId) {
        return !baseUrlUsable ? null : baseUrl + String.format(TOOL_ESCALATE_PATH, tenantId);
    }

    private String saveDataUrl(UUID tenantId) {
        return !baseUrlUsable ? null : baseUrl + String.format(TOOL_SAVE_DATA_PATH, tenantId);
    }

    private String postCallUrl(UUID tenantId) {
        return !baseUrlUsable ? null : baseUrl + String.format(POST_CALL_PATH, tenantId);
    }

    /** Last 4 characters of a long key only; a short key is masked completely. */
    static String mask(String apiKey) {
        if (apiKey == null) {
            return null;
        }
        if (apiKey.length() < MIN_LENGTH_FOR_PARTIAL_MASK) {
            return "●●●●●●●●";
        }
        return "●●●●●●●●..." + apiKey.substring(apiKey.length() - 4);
    }

    // ------------------------------------------------------------------------------------------------ audit

    /** What the audit log may know about a configuration: no key, no digest, no secret - flags only. */
    private record AuditSnapshot(boolean enabled, String region, String agentId, Integer maxConcurrentCalls,
                                 boolean apiKeyConfigured, boolean toolSecretConfigured,
                                 boolean webhookSecretConfigured) {
        static AuditSnapshot of(TenantVoicebotConfig c) {
            return new AuditSnapshot(c.isEnabled(), c.getRegion().name(), c.getAgentId(), c.getMaxConcurrentCalls(),
                    c.getApiKey() != null, c.getToolSecretSha256() != null, c.getWebhookSecret() != null);
        }

        Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("enabled", enabled);
            map.put("region", region);
            map.put("agentId", agentId);
            map.put("maxConcurrentCalls", maxConcurrentCalls);
            map.put("apiKeyConfigured", apiKeyConfigured);
            map.put("toolSecretConfigured", toolSecretConfigured);
            map.put("webhookSecretConfigured", webhookSecretConfigured);
            return map;
        }
    }

    /**
     * Published only after COMMIT (a rolled-back save must not leave an audit entry). {@code changedSecrets} carries the
     * names of the secrets that were replaced, never their values.
     */
    private void publishAuditAfterCommit(String action, UUID entityId, AuditSnapshot before, AuditSnapshot after,
                                         List<String> changedSecrets) {
        Map<String, Object> afterMap = after == null ? null : after.toMap();
        if (afterMap != null && !changedSecrets.isEmpty()) {
            afterMap.put("changedSecrets", changedSecrets);
        }
        auditPublisher.publishAfterCommit(action, entityId, before == null ? null : before.toMap(), afterMap);
    }
}
