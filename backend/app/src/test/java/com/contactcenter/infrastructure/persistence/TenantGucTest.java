package com.contactcenter.infrastructure.persistence;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("TenantGuc (BE-387)")
class TenantGucTest {

    private EntityManager em;
    private Query query;
    private TenantGuc guc;

    @BeforeEach
    void setUp() {
        em = mock(EntityManager.class);
        query = mock(Query.class);
        when(em.createNativeQuery(anyString())).thenReturn(query);
        when(query.setParameter(anyString(), org.mockito.ArgumentMatchers.any())).thenReturn(query);
        guc = new TenantGuc();
        ReflectionTestUtils.setField(guc, "em", em);
    }

    @AfterEach
    void endTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test
    @DisplayName("without an active transaction it fails fast and touches nothing")
    void requiresTransaction() {
        assertThatThrownBy(() -> guc.apply(UUID.randomUUID())).isInstanceOf(IllegalStateException.class);
        verify(em, never()).createNativeQuery(anyString());
    }

    @Test
    @DisplayName("passes the tenant id to set_tenant_context")
    void passesTenant() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        UUID tenant = UUID.randomUUID();
        guc.apply(tenant);
        verify(em).createNativeQuery(org.mockito.ArgumentMatchers.contains("set_tenant_context"));
        verify(query).setParameter("tenantId", tenant.toString());
        verify(query).getSingleResult();
    }

    @Test
    @DisplayName("null (SUPER_ADMIN) is sent as the NIL UUID")
    void nullBecomesNil() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        guc.apply(null);
        verify(query).setParameter("tenantId", TenantGuc.NO_TENANT.toString());
        assertThat(TenantGuc.NO_TENANT).isEqualTo(new UUID(0L, 0L));
    }
}
