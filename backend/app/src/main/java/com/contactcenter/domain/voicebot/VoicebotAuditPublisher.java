package com.contactcenter.domain.voicebot;

import com.contactcenter.domain.audit.AuditLogEvent;
import com.contactcenter.domain.audit.AuditLogService;
import com.contactcenter.security.TenantContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Publishes the audit entries of the voicebot configuration (BE-321, BE-322) AFTER the transaction commits, so a rolled
 * back change leaves no entry. The callers pass maps that hold flags, names and timestamps only - never a secret, a
 * digest or an API key; the publisher itself logs nothing but the action and the exception type.
 */
@Slf4j
final class VoicebotAuditPublisher {

    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;

    VoicebotAuditPublisher(AuditLogService auditLogService, ObjectMapper objectMapper) {
        this.auditLogService = auditLogService;
        this.objectMapper = objectMapper;
    }

    void publishAfterCommit(String action, UUID entityId, Map<String, Object> before, Map<String, Object> after) {
        UUID tenantId = TenantContext.getTenantIdOrNull();
        UUID userId = TenantContext.getUserIdOrNull();
        Instant now = Instant.now();
        AuditLogEvent event;
        try {
            event = new AuditLogEvent(tenantId, userId, action, VoicebotConfigServiceImpl.AUDIT_ENTITY_TYPE, entityId,
                    before == null ? null : objectMapper.writeValueAsString(before),
                    after == null ? null : objectMapper.writeValueAsString(after),
                    null, null, now);
        } catch (RuntimeException e) {
            log.error("[VoicebotConfig] Audit entry not built: action={}, tenant={}, error={}",
                    action, tenantId, e.getClass().getSimpleName());
            return;
        }
        Runnable publish = () -> {
            try {
                auditLogService.publishAuditEvent(event);
            } catch (RuntimeException e) {
                log.error("[VoicebotConfig] Audit entry not published: action={}, tenant={}, error={}",
                        action, tenantId, e.getClass().getSimpleName());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publish.run();
                }
            });
        } else {
            publish.run();
        }
    }
}
