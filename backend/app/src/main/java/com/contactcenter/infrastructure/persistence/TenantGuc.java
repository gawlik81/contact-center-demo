package com.contactcenter.infrastructure.persistence;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

/**
 * BE-387: sets the RLS tenant variable ({@code app.current_tenant_id}) for the CURRENT TRANSACTION, for code that reads
 * or writes {@code app_user} before (or without) {@code TenantContext}/{@code TenantAwareRepository}, i.e. the
 * authentication paths.
 *
 * <p>It calls the same {@code set_tenant_context(uuid)} function as {@code TenantAwareRepository} (V023), which uses
 * {@code set_config(..., is_local => true)}: the value lives until the end of the surrounding transaction and is never
 * visible to the next user of a pooled connection. Because of that the call is meaningless outside a transaction (with
 * autocommit the value would be gone before the next statement), so it fails fast instead of silently leaving the
 * following query to return no rows.
 *
 * <p>This is NOT a bypass: a tenant id selects exactly that tenant's rows (plus the {@code tenant_id IS NULL} rows of
 * the policies, i.e. SUPER_ADMIN accounts); {@link #NO_TENANT} selects only the latter.
 */
@Slf4j
@Component
public class TenantGuc {

    /**
     * Value for SUPER_ADMIN (and for "tenant unknown"): matches no tenant, so only rows with {@code tenant_id IS NULL}
     * are visible. Same convention as the MFA backfill.
     */
    public static final UUID NO_TENANT = new UUID(0L, 0L);

    private static final String SQL = "SELECT set_tenant_context(CAST(:tenantId AS uuid))";

    @PersistenceContext
    private EntityManager em;

    /**
     * Sets the tenant variable for the current transaction.
     *
     * @param tenantId the (already verified) tenant; {@code null} means SUPER_ADMIN / no tenant ({@link #NO_TENANT})
     * @throws IllegalStateException when there is no transaction in progress
     */
    public void apply(UUID tenantId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "TenantGuc.apply() requires an active transaction: the RLS variable is transaction-local");
        }
        UUID value = tenantId == null ? NO_TENANT : tenantId;
        em.createNativeQuery(SQL).setParameter("tenantId", value.toString()).getSingleResult();
        log.trace("[TenantGuc] RLS tenant variable set for the transaction: {}", value);
    }
}
