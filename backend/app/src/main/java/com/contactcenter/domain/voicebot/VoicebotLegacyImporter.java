package com.contactcenter.domain.voicebot;

import com.contactcenter.domain.audit.AuditLogService;
import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsPocProperties;
import com.contactcenter.security.TenantContext;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One-off, explicit import of the PoC environment configuration ({@code elevenlabs.poc.*}) into
 * {@code tenant_voicebot_config} of the PoC tenant (BE-331, OD-17), run at startup ONLY with
 * {@code voicebot.legacy-import.enabled=true}.
 *
 * <p><strong>What it writes</strong>, in one transaction: the configuration (region US, agent id, API key and webhook
 * secret encrypted by the entity converter, the tool secret as SHA-256 only - so the header already set in the agent
 * keeps working on the per-tenant route), {@code max_concurrent_calls = 1} (OD-4), {@code enabled=true} and
 * {@code tenant.ai_agents_enabled=true}. The webhook secret is optional (as in the PoC).
 *
 * <p><strong>Idempotent.</strong> An existing configuration of the tenant (even incomplete) is never touched, and then
 * nothing else is changed either (a revoked "AI agents" permission stays revoked). Several instances starting at once
 * produce one row: the unique constraint on {@code tenant_id} rolls the losers back as a whole.
 *
 * <p><strong>Never stops startup.</strong> Missing or invalid values and database failures are logged (variable NAMES
 * and exception class only, never a value) and skipped.
 *
 * <p>Independently of the flag, one WARN per start lists the deprecated variables that are present.
 * Removed in BE-333.
 */
@Slf4j
@Component
@SuppressWarnings("deprecation")
class VoicebotLegacyImporter implements ApplicationRunner {

    /** OD-4: the limit is explicit at the first enable; 1 is what the panel proposes. */
    static final int INITIAL_MAX_CONCURRENT_CALLS = 1;
    static final int MIN_TOOL_SECRET_LENGTH = 32;
    static final String AUDIT_SOURCE = "legacy-env-import";

    private static final Pattern UUID_FORMAT = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern HEADER_SAFE = Pattern.compile("[\\x21-\\x7E]+");
    private static final Pattern AGENT_ID = Pattern.compile("[^\\s\\p{Cntrl}]+");
    private static final Pattern CONTROL_CHARS = Pattern.compile("\\p{Cntrl}");

    /** Result of one import attempt (for the log and the tests). */
    enum Outcome {
        DISABLED, INVALID_ENVIRONMENT, TENANT_NOT_FOUND, TENANT_INACTIVE, ALREADY_CONFIGURED, IMPORTED, FAILED
    }

    private final boolean importEnabled;
    /** Non-blank flag value that is neither true nor false (e.g. 1, yes, a typo). */
    private final boolean flagUnrecognised;
    private final ElevenLabsPocProperties legacy;
    private final TenantVoicebotConfigRepository repository;
    private final TenantService tenantService;
    private final TransactionTemplate transaction;
    private final VoicebotAuditPublisher auditPublisher;
    private final Clock clock;

    @Autowired
    VoicebotLegacyImporter(@Value("${voicebot.legacy-import.enabled:false}") String importEnabled,
                           ElevenLabsPocProperties legacy,
                           TenantVoicebotConfigRepository repository,
                           TenantService tenantService,
                           AuditLogService auditLogService,
                           ObjectMapper objectMapper,
                           PlatformTransactionManager transactionManager) {
        // a String: a typo in the flag must mean "off", not a startup failure
        String flag = importEnabled == null ? "" : importEnabled.trim();
        this.importEnabled = "true".equalsIgnoreCase(flag);
        this.flagUnrecognised = !flag.isEmpty() && !this.importEnabled && !"false".equalsIgnoreCase(flag);
        this.legacy = legacy;
        this.repository = repository;
        this.tenantService = tenantService;
        this.transaction = new TransactionTemplate(transactionManager);
        this.auditPublisher = new VoicebotAuditPublisher(auditLogService, objectMapper);
        this.clock = Clock.systemUTC();
    }

    @Override
    public void run(ApplicationArguments args) {
        warnAboutDeprecatedEnvironment();
        warnAboutFlag();
        importConfiguration();
    }

    private void warnAboutFlag() {
        if (flagUnrecognised) {
            log.warn("[VoicebotLegacyImport] voicebot.legacy-import.enabled has an unrecognised value: nothing is "
                    + "imported. Use true or false.");
        }
        if (importEnabled) {
            log.warn("[VoicebotLegacyImport] voicebot.legacy-import.enabled=true: set it back to false after this "
                    + "start. While it stays true, a deleted configuration is re-imported from the environment on the "
                    + "next start, the bot is enabled again and ai_agents_enabled is granted again.");
        }
    }

    private void warnAboutDeprecatedEnvironment() {
        List<String> present = new ArrayList<>();
        if (legacy.isEnabled()) {
            present.add("ELEVENLABS_POC_ENABLED");
        }
        addIfPresent(present, legacy.getTenantId(), "ELEVENLABS_POC_TENANT_ID");
        addIfPresent(present, legacy.getAgentId(), "ELEVENLABS_AGENT_ID");
        addIfPresent(present, legacy.getApiKey(), "ELEVENLABS_API_KEY");
        addIfPresent(present, legacy.getToolSecret(), "ELEVENLABS_TOOL_SECRET");
        addIfPresent(present, legacy.getWebhookSecret(), "ELEVENLABS_WEBHOOK_SECRET");
        if (!present.isEmpty()) {
            log.warn("[VoicebotLegacyImport] DEPRECATED environment variables are set: {}. Calls use the tenant "
                    + "configuration from the database; these values are used only by the one-off import and, with "
                    + "ELEVENLABS_POC_ENABLED=true, by the legacy webhook routes. Switch the agent to the per-tenant "
                    + "URLs and remove them (DEPLOYMENT.md 31.1).", String.join(", ", present));
        }
    }

    private static void addIfPresent(List<String> names, String value, String name) {
        if (value != null && !value.isBlank()) {
            names.add(name);
        }
    }

    /** Never throws. */
    Outcome importConfiguration() {
        if (!importEnabled) {
            return Outcome.DISABLED;
        }
        List<String> problems = new ArrayList<>();
        Source source = read(problems);
        if (source == null) {
            log.warn("[VoicebotLegacyImport] Nothing imported, missing or invalid: {}", String.join(", ", problems));
            return Outcome.INVALID_ENVIRONMENT;
        }

        TenantContext.Snapshot previous = TenantContext.snapshot();
        try {
            TenantContext.clear();
            TenantContext.setTenantId(source.tenantId());
            Outcome outcome = transaction.execute(status -> importInTransaction(source));
            logOutcome(outcome, source);
            return outcome;
        } catch (DataIntegrityViolationException e) {
            if (VoicebotConfigServiceImpl.isTenantUniqueViolation(e)) {
                // another instance committed first; this transaction (tenant flag included) was rolled back
                logOutcome(Outcome.ALREADY_CONFIGURED, source);
                return Outcome.ALREADY_CONFIGURED;
            }
            return failed(source, e);
        } catch (RuntimeException e) {
            return failed(source, e);
        } finally {
            TenantContext.clear();
            TenantContext.restore(previous);
        }
    }

    private Outcome importInTransaction(Source source) {
        UUID tenantId = source.tenantId();
        Optional<Tenant> tenant = tenantService.findTenantEntity(tenantId);
        if (tenant.isEmpty()) {
            return Outcome.TENANT_NOT_FOUND;
        }
        if (tenant.get().getStatus() == Tenant.TenantStatus.INACTIVE) {
            return Outcome.TENANT_INACTIVE;
        }
        if (repository.findByTenantId(tenantId).isPresent()) {
            return Outcome.ALREADY_CONFIGURED;
        }
        // before building the entity: the bulk update clears the persistence context
        tenantService.enableAiAgentsForLegacyImport(tenantId);

        TenantVoicebotConfig config = TenantVoicebotConfig.newFor(tenantId);
        config.setRegion(VoicebotRegion.US);
        config.setAgentId(source.agentId());
        config.setApiKey(source.apiKey());
        config.setWebhookSecret(source.webhookSecret());
        Instant now = clock.instant();
        config.setToolSecret(VoicebotToolSecrets.sha256(source.toolSecret()), now);
        config.setMaxConcurrentCalls(INITIAL_MAX_CONCURRENT_CALLS);
        config.setEnabled(true);
        TenantVoicebotConfig saved = repository.save(config);

        auditPublisher.publishAfterCommit(VoicebotConfigServiceImpl.AUDIT_CREATED, saved.getId(), null,
                auditValues(saved));
        return Outcome.IMPORTED;
    }

    /** Flags and names only, the same shape as the admin API (BE-321) plus the source; no secret, no digest. */
    private static Map<String, Object> auditValues(TenantVoicebotConfig config) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("enabled", config.isEnabled());
        values.put("region", config.getRegion().name());
        values.put("agentId", config.getAgentId());
        values.put("maxConcurrentCalls", config.getMaxConcurrentCalls());
        values.put("apiKeyConfigured", config.getApiKey() != null);
        values.put("toolSecretConfigured", config.getToolSecretSha256() != null);
        values.put("webhookSecretConfigured", config.getWebhookSecret() != null);
        values.put("source", AUDIT_SOURCE);
        return values;
    }

    private void logOutcome(Outcome outcome, Source source) {
        UUID tenantId = source.tenantId();
        switch (outcome) {
            case IMPORTED -> log.info("[VoicebotLegacyImport] Imported: tenant={}, region=US, maxConcurrentCalls={}, "
                    + "webhookSecretConfigured={}. Set voicebot.legacy-import.enabled back to false.",
                    tenantId, INITIAL_MAX_CONCURRENT_CALLS, source.webhookSecret() != null);
            case ALREADY_CONFIGURED -> log.info("[VoicebotLegacyImport] Skipped: tenant={} already has a "
                    + "configuration; nothing changed.", tenantId);
            case TENANT_NOT_FOUND -> log.warn("[VoicebotLegacyImport] Nothing imported: no tenant {} "
                    + "(ELEVENLABS_POC_TENANT_ID).", tenantId);
            case TENANT_INACTIVE -> log.warn("[VoicebotLegacyImport] Nothing imported: tenant {} is INACTIVE.",
                    tenantId);
            default -> log.warn("[VoicebotLegacyImport] Unexpected outcome {}: tenant={}", outcome, tenantId);
        }
    }

    private static Outcome failed(Source source, RuntimeException e) {
        // class names, SQLState and constraint name only: a database message may quote the row (ciphertext, digest)
        Throwable root = e;
        String sqlState = null;
        String constraint = null;
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            root = t;
            if (sqlState == null && t instanceof SQLException sql) {
                sqlState = sql.getSQLState();
            }
            if (constraint == null && t instanceof ConstraintViolationException violation) {
                constraint = violation.getConstraintName();
            }
        }
        log.error("[VoicebotLegacyImport] Import failed, nothing changed: tenant={}, error={}, cause={}, "
                        + "sqlState={}, constraint={}", source.tenantId(), e.getClass().getSimpleName(),
                root.getClass().getSimpleName(), sqlState, constraint);
        return Outcome.FAILED;
    }

    /** Validated environment values, or null with the NAMES of the offending variables in {@code problems}. */
    private Source read(List<String> problems) {
        String tenantId = strip(legacy.getTenantId());
        if (tenantId == null || !UUID_FORMAT.matcher(tenantId).matches()) {
            problems.add("ELEVENLABS_POC_TENANT_ID");
        }
        String agentId = strip(legacy.getAgentId());
        if (agentId == null || agentId.length() > VoicebotConfigServiceImpl.MAX_AGENT_ID_LENGTH
                || !AGENT_ID.matcher(agentId).matches()) {
            problems.add("ELEVENLABS_AGENT_ID");
        }
        String apiKey = strip(legacy.getApiKey());
        if (apiKey == null || apiKey.length() > VoicebotConfigServiceImpl.MAX_API_KEY_LENGTH
                || !HEADER_SAFE.matcher(apiKey).matches()) {
            problems.add("ELEVENLABS_API_KEY");
        }
        // stripped like the legacy route does, so the digest matches the header the agent already sends
        String toolSecret = strip(legacy.getToolSecret());
        if (toolSecret == null || toolSecret.length() < MIN_TOOL_SECRET_LENGTH
                || toolSecret.length() > VoicebotToolSecrets.MAX_PRESENTED_LENGTH
                || !HEADER_SAFE.matcher(toolSecret).matches()) {
            problems.add("ELEVENLABS_TOOL_SECRET");
        }
        String webhookSecret = strip(legacy.getWebhookSecret());
        if (webhookSecret != null && (webhookSecret.length() > VoicebotSecretServiceImpl.MAX_WEBHOOK_SECRET_LENGTH
                || CONTROL_CHARS.matcher(webhookSecret).find())) {
            problems.add("ELEVENLABS_WEBHOOK_SECRET");
        }
        return problems.isEmpty()
                ? new Source(UUID.fromString(tenantId), agentId, apiKey, toolSecret, webhookSecret) : null;
    }

    private static String strip(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    /** Holds secrets: no generated toString. */
    private record Source(UUID tenantId, String agentId, String apiKey, String toolSecret, String webhookSecret) {
        @Override
        public String toString() {
            return "Source[tenantId=" + tenantId + "]";
        }
    }
}
