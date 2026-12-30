package com.contactcenter.api.auditlog.dto;

import com.contactcenter.domain.audit.AuditLog;
import com.contactcenter.domain.tenant.TenantConfigSanitizer;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.util.UUID;

/**
 * DTO odpowiedzi dla pojedynczego wpisu dziennika audytu.
 *
 * <p>Mapuje encję {@link AuditLog} na format odpowiedzi REST.
 * Pola {@code oldValue} i {@code newValue} są zwracane jako surowy JSON string
 * (zgodny z JSONB w PostgreSQL).
 *
 * @param logId      UUID wpisu audytowego
 * @param tenantId   UUID tenanta (null dla operacji globalnych)
 * @param userId     UUID użytkownika (null dla operacji systemowych)
 * @param action     kod akcji, np. TENANT_CREATED
 * @param entityType typ encji, np. TENANT, USER
 * @param entityId   UUID modyfikowanej encji
 * @param oldValue   stan encji przed zmianą (JSON)
 * @param newValue   stan encji po zmianie (JSON)
 * @param ipAddress  adres IP wywołującego
 * @param createdAt  czas zdarzenia (UTC)
 */
public record AuditLogResponse(
        UUID logId,
        UUID tenantId,
        UUID userId,
        String action,
        String entityType,
        UUID entityId,
        String oldValue,
        String newValue,
        String ipAddress,
        Instant createdAt
) {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /**
     * Tworzy DTO z encji {@link AuditLog}.
     *
     * @param entity encja do zmapowania
     * @return DTO z danymi encji
     */
    public static AuditLogResponse from(AuditLog entity) {
        return new AuditLogResponse(
                entity.getLogId(),
                entity.getTenantId(),
                entity.getUserId(),
                entity.getAction(),
                entity.getEntityType(),
                entity.getEntityId(),
                visibleValue(entity, entity.getOldValue()),
                visibleValue(entity, entity.getNewValue()),
                entity.getIpAddress(),
                entity.getCreatedAt()
        );
    }

    /**
     * BE-465: TENANT rows written before the fix still hold the full tenant {@code config}, secrets included, so it is
     * filtered again on the way out. An unreadable value is withheld rather than returned unfiltered.
     */
    private static String visibleValue(AuditLog entity, String value) {
        if (value == null || !"TENANT".equals(entity.getEntityType())) {
            return value;
        }
        try {
            if (!(JSON.readTree(value) instanceof ObjectNode node)
                    || !(node.get("config") instanceof ObjectNode config)) {
                return value;
            }
            var hidden = config.propertyNames().stream()
                    .filter(key -> !TenantConfigSanitizer.isPublicKey(key))
                    .toList();
            if (hidden.isEmpty()) {
                return value;
            }
            hidden.forEach(config::remove);
            return JSON.writeValueAsString(node);
        } catch (JacksonException e) {
            return null;
        }
    }
}
