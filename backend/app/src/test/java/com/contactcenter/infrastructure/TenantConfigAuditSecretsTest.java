package com.contactcenter.infrastructure;

import com.contactcenter.api.auditlog.dto.AuditLogResponse;
import com.contactcenter.domain.audit.AuditLog;
import com.contactcenter.domain.audit.AuditLogEvent;
import com.contactcenter.domain.audit.AuditLogService;
import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.infrastructure.aspect.AuditAspect;
import com.contactcenter.infrastructure.aspect.Audited;
import com.contactcenter.infrastructure.json.JsonMappers;
import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** BE-465: the audit log (written by the aspect, read by {@code GET /api/audit-logs}) hides tenant config secrets. */
@DisplayName("BE-465: sekrety z tenant.config w audycie")
class TenantConfigAuditSecretsTest {

    @Test
    @DisplayName("zapis: encja Tenant trafia do audytu bez sekretów w config")
    void aspectFiltersTenantSnapshot() throws Throwable {
        AuditLogService auditLogService = mock(AuditLogService.class);
        Tenant tenant = Tenant.builder().name("Acme")
                .config(new HashMap<>(Map.of("max_agents", 7, "email_password", "fake-secret")))
                .build();
        ProceedingJoinPoint pjp = mock(ProceedingJoinPoint.class);
        when(pjp.proceed()).thenReturn(tenant);
        when(pjp.getArgs()).thenReturn(new Object[0]);
        Audited audited = mock(Audited.class);
        when(audited.action()).thenReturn("TENANT_UPDATED");
        when(audited.entityType()).thenReturn("TENANT");
        when(audited.detailParams()).thenReturn(new String[0]);
        when(audited.entityIdResultAccessor()).thenReturn("");
        when(audited.entityIdParamIndex()).thenReturn(-1);

        new AuditAspect(auditLogService, JsonMappers.legacy()).auditMethod(pjp, audited);

        ArgumentCaptor<AuditLogEvent> event = ArgumentCaptor.forClass(AuditLogEvent.class);
        verify(auditLogService).publishAuditEvent(event.capture());
        assertThat(event.getValue().newValue()).contains("max_agents").doesNotContain("email_password", "fake-secret");
        assertThat(tenant.getConfig()).containsKey("email_password"); // only the snapshot is filtered
    }

    @Test
    @DisplayName("odczyt: stare wpisy TENANT są filtrowane, inne typy bez zmian")
    void readFiltersOldRows() {
        String stored = "{\"name\":\"Acme\",\"config\":{\"max_agents\":7,\"email_password\":\"fake-secret\"}}";

        AuditLogResponse tenant = AuditLogResponse.from(
                AuditLog.builder().entityType("TENANT").oldValue(stored).newValue(stored).build());
        AuditLogResponse other = AuditLogResponse.from(
                AuditLog.builder().entityType("QUEUE").oldValue(stored).build());

        assertThat(tenant.oldValue()).contains("Acme", "max_agents").doesNotContain("email_password", "fake-secret");
        assertThat(tenant.newValue()).isEqualTo(tenant.oldValue());
        assertThat(other.oldValue()).isEqualTo(stored);
    }
}
