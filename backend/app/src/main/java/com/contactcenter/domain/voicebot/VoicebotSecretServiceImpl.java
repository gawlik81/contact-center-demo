package com.contactcenter.domain.voicebot;

import com.contactcenter.api.supervisor.voicebot.dto.ToolSecretRotationResponse;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConfigResponse;
import com.contactcenter.domain.audit.AuditLogService;
import com.contactcenter.security.TenantContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Implementation of {@link VoicebotSecretService}.
 *
 * <p><strong>No secret leaves except the rotation response.</strong> The generated secret is a local variable that is
 * hashed and returned; the digest, the webhook secret and the request never reach a log line, an audit entry or an
 * exception message. The audit maps hold flags, timestamps and the NAMES of the changed secrets.
 *
 * <p><strong>Concurrency.</strong> Same contract as BE-321: the version of the request is compared explicitly and the
 * write goes through {@code save(config, expectedVersion)}; two rotations with the same version end as one success and
 * one 409 {@code VERSION_CONFLICT} ({@code @Version} decides the race).
 *
 * <p><strong>Expired previous digest.</strong> A previous digest whose window passed is never accepted
 * ({@link VoicebotRuntimeConfig#acceptedToolSecretDigests}); it stays stored (harmless, a hash of a 256-bit secret)
 * until the next rotation, an explicit revoke or the deletion of the configuration - there is deliberately no
 * cross-tenant sweeping job (the table is under RLS).
 *
 * <p>Runs on the REST path: {@code TenantContext} is set by the filter and never cleared here.
 */
@Slf4j
@Service
class VoicebotSecretServiceImpl implements VoicebotSecretService {

    static final int MAX_WEBHOOK_SECRET_LENGTH = 512;
    static final Duration MAX_TRANSITION_WINDOW = Duration.ofDays(7);

    private static final Pattern CONTROL_CHARS = Pattern.compile("\\p{Cntrl}");

    private final TenantVoicebotConfigRepository repository;
    private final VoicebotConfigService configService;
    private final VoicebotToolSecretRotationLimiter rotationLimiter;
    private final VoicebotAuditPublisher auditPublisher;
    private final Duration transitionWindow;
    private final Clock clock;

    @Autowired
    VoicebotSecretServiceImpl(TenantVoicebotConfigRepository repository,
                              VoicebotConfigService configService,
                              VoicebotToolSecretRotationLimiter rotationLimiter,
                              AuditLogService auditLogService,
                              ObjectMapper objectMapper,
                              @Value("${voicebot.tool-secret.transition-window:PT24H}") Duration transitionWindow) {
        this(repository, configService, rotationLimiter, auditLogService, objectMapper, transitionWindow,
                Clock.systemUTC());
    }

    VoicebotSecretServiceImpl(TenantVoicebotConfigRepository repository,
                              VoicebotConfigService configService,
                              VoicebotToolSecretRotationLimiter rotationLimiter,
                              AuditLogService auditLogService,
                              ObjectMapper objectMapper,
                              Duration transitionWindow,
                              Clock clock) {
        if (transitionWindow == null || transitionWindow.isNegative() || transitionWindow.isZero() || transitionWindow.compareTo(MAX_TRANSITION_WINDOW) > 0) {
            throw new IllegalStateException(
                    "voicebot.tool-secret.transition-window must be > 0 and at most " + MAX_TRANSITION_WINDOW);
        }
        this.repository = repository;
        this.configService = configService;
        this.rotationLimiter = rotationLimiter;
        this.auditPublisher = new VoicebotAuditPublisher(auditLogService, objectMapper);
        this.transitionWindow = transitionWindow;
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------------ tool secret

    @Override
    @Transactional
    public ToolSecretRotationResponse rotateToolSecret(UUID tenantId, Long version) {
        VoicebotConfigServiceImpl.assertCallerTenant(tenantId);
        // before any database work: an exhausted tenant costs one Redis call
        rotationLimiter.checkAndIncrement(tenantId);

        Optional<TenantVoicebotConfig> existing = repository.findByTenantId(tenantId);
        boolean isNew = existing.isEmpty();
        requireVersion(isNew, version);
        TenantVoicebotConfig config = existing.orElseGet(() -> TenantVoicebotConfig.newFor(tenantId));
        checkVersion(tenantId, isNew, config, version);

        Map<String, Object> before = isNew ? null : toolSecretAudit(config);
        Instant now = clock.instant();
        Instant previousValidUntil = now.plus(transitionWindow);
        String secret = VoicebotToolSecrets.generate();
        config.rotateToolSecret(VoicebotToolSecrets.sha256(secret), now, previousValidUntil);
        config.setUpdatedBy(TenantContext.getUserIdOrNull());

        TenantVoicebotConfig saved = persist(config, isNew, version);
        Instant previousUntil = saved.getToolSecretPreviousSha256() == null
                ? null : saved.getToolSecretPreviousExpiresAt();

        log.info("[VoicebotSecrets] Tool secret rotated: tenant={}, version={}, previousKept={}",
                tenantId, saved.getVersion(), previousUntil != null);
        Map<String, Object> after = toolSecretAudit(saved);
        after.put("changedSecrets", List.of("toolSecret"));
        auditPublisher.publishAfterCommit(AUDIT_TOOL_SECRET_ROTATED, saved.getId(), before, after);

        return new ToolSecretRotationResponse(secret, VoicebotConfigService.TOOL_SECRET_HEADER,
                saved.getToolSecretRotatedAt(), previousUntil, saved.getVersion());
    }

    @Override
    @Transactional
    public VoicebotConfigResponse revokePreviousToolSecret(UUID tenantId, Long version) {
        VoicebotConfigServiceImpl.assertCallerTenant(tenantId);
        Optional<TenantVoicebotConfig> existing = repository.findByTenantId(tenantId);
        if (existing.isEmpty()) {
            return configService.get(tenantId);
        }
        TenantVoicebotConfig config = existing.get();
        requireVersion(false, version);
        checkVersion(tenantId, false, config, version);
        if (config.getToolSecretPreviousSha256() == null) {
            log.debug("[VoicebotSecrets] No previous tool secret to revoke: tenant={}", tenantId);
            return configService.get(tenantId);
        }

        Map<String, Object> before = toolSecretAudit(config);
        config.clearPreviousToolSecret();
        config.setUpdatedBy(TenantContext.getUserIdOrNull());
        TenantVoicebotConfig saved = persist(config, false, version);

        log.info("[VoicebotSecrets] Previous tool secret revoked: tenant={}, version={}", tenantId, saved.getVersion());
        auditPublisher.publishAfterCommit(AUDIT_TOOL_SECRET_PREVIOUS_REVOKED, saved.getId(), before,
                toolSecretAudit(saved));
        return configService.get(tenantId);
    }

    // ---------------------------------------------------------------------------------------- webhook secret

    @Override
    @Transactional
    public VoicebotConfigResponse setWebhookSecret(UUID tenantId, String secret, Long version) {
        VoicebotConfigServiceImpl.assertCallerTenant(tenantId);
        String normalized = validateWebhookSecret(secret);

        Optional<TenantVoicebotConfig> existing = repository.findByTenantId(tenantId);
        boolean isNew = existing.isEmpty();
        requireVersion(isNew, version);
        TenantVoicebotConfig config = existing.orElseGet(() -> TenantVoicebotConfig.newFor(tenantId));
        checkVersion(tenantId, isNew, config, version);

        if (!isNew && normalized.equals(config.getWebhookSecret())) {
            log.debug("[VoicebotSecrets] Webhook secret unchanged (no-op): tenant={}", tenantId);
            return configService.get(tenantId);
        }

        Map<String, Object> before = isNew ? null : webhookSecretAudit(config);
        boolean replaced = !isNew && config.getWebhookSecret() != null;
        config.setWebhookSecret(normalized);
        config.setUpdatedBy(TenantContext.getUserIdOrNull());
        TenantVoicebotConfig saved = persist(config, isNew, version);

        log.info("[VoicebotSecrets] Webhook secret set: tenant={}, version={}, replaced={}",
                tenantId, saved.getVersion(), replaced);
        Map<String, Object> after = webhookSecretAudit(saved);
        after.put("changedSecrets", List.of("webhookSecret"));
        auditPublisher.publishAfterCommit(AUDIT_WEBHOOK_SECRET_SET, saved.getId(), before, after);
        return configService.get(tenantId);
    }

    @Override
    @Transactional
    public VoicebotConfigResponse clearWebhookSecret(UUID tenantId, Long version) {
        VoicebotConfigServiceImpl.assertCallerTenant(tenantId);
        Optional<TenantVoicebotConfig> existing = repository.findByTenantId(tenantId);
        if (existing.isEmpty()) {
            return configService.get(tenantId);
        }
        TenantVoicebotConfig config = existing.get();
        requireVersion(false, version);
        checkVersion(tenantId, false, config, version);
        if (config.getWebhookSecret() == null) {
            return configService.get(tenantId);
        }

        Map<String, Object> before = webhookSecretAudit(config);
        config.setWebhookSecret(null);
        config.setUpdatedBy(TenantContext.getUserIdOrNull());
        TenantVoicebotConfig saved = persist(config, false, version);

        log.info("[VoicebotSecrets] Webhook secret cleared: tenant={}, version={}", tenantId, saved.getVersion());
        Map<String, Object> after = webhookSecretAudit(saved);
        after.put("changedSecrets", List.of("webhookSecret"));
        auditPublisher.publishAfterCommit(AUDIT_WEBHOOK_SECRET_CLEARED, saved.getId(), before, after);
        return configService.get(tenantId);
    }

    // ---------------------------------------------------------------------------------------------- helpers

    /** Trimmed secret; 400 for null/blank/too long/control characters. The message never echoes the value. */
    private static String validateWebhookSecret(String secret) {
        String trimmed = secret == null ? "" : secret.trim();
        if (trimmed.isEmpty()) {
            throw new VoicebotConfigValidationException(Map.of("secret", "Sekret webhooka jest wymagany"));
        }
        if (trimmed.length() > MAX_WEBHOOK_SECRET_LENGTH || CONTROL_CHARS.matcher(trimmed).find()) {
            throw new VoicebotConfigValidationException(Map.of("secret",
                    "Sekret webhooka: do " + MAX_WEBHOOK_SECRET_LENGTH + " znaków, bez znaków sterujących"));
        }
        return trimmed;
    }

    /** An existing configuration is changed only with the version the client saw. */
    private static void requireVersion(boolean isNew, Long version) {
        if (!isNew && version == null) {
            throw new VoicebotConfigValidationException(Map.of("version", "Wersja konfiguracji jest wymagana"));
        }
    }

    private static void checkVersion(UUID tenantId, boolean isNew, TenantVoicebotConfig config, Long version) {
        if (!Objects.equals(version, isNew ? null : config.getVersion())) {
            throw VoicebotConfigServiceImpl.versionConflict(tenantId);
        }
    }

    private TenantVoicebotConfig persist(TenantVoicebotConfig config, boolean isNew, Long version) {
        try {
            return repository.save(config, version);
        } catch (OptimisticLockingFailureException e) {
            throw VoicebotConfigServiceImpl.versionConflict(config.getTenantId());
        } catch (DataIntegrityViolationException e) {
            if (isNew && VoicebotConfigServiceImpl.isTenantUniqueViolation(e)) {
                // a parallel first write won the unique(tenant_id) race
                throw VoicebotConfigServiceImpl.versionConflict(config.getTenantId());
            }
            throw e;
        }
    }

    /** Flags and timestamps only: no digest, no secret. */
    private static Map<String, Object> toolSecretAudit(TenantVoicebotConfig c) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("toolSecretConfigured", c.getToolSecretSha256() != null);
        map.put("toolSecretRotatedAt", c.getToolSecretRotatedAt() == null ? null : c.getToolSecretRotatedAt().toString());
        map.put("previousToolSecretPresent", c.getToolSecretPreviousSha256() != null);
        map.put("previousToolSecretValidUntil", c.getToolSecretPreviousExpiresAt() == null
                ? null : c.getToolSecretPreviousExpiresAt().toString());
        return map;
    }

    private static Map<String, Object> webhookSecretAudit(TenantVoicebotConfig c) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("webhookSecretConfigured", c.getWebhookSecret() != null);
        return map;
    }
}
