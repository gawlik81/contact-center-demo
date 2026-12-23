package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.websocket.SessionCloseReason;
import com.contactcenter.domain.websocket.WebSocketSessionTerminator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Collection;
import java.util.UUID;

/**
 * Decorator of the {@link WebSocketSessionTerminator}: every place that closes sessions for a
 * {@link SessionCloseReason} (logout, deactivation, role change, password/MFA reset, password change, tenant
 * deactivation) also revokes the agent's mobile devices and puts the agent back on the web channel (BE-350). One
 * decoration point instead of an edit in each of the eleven call sites, so a new caller cannot forget the device.
 *
 * <p>The device work runs AFTER the surrounding transaction commits (like the session close: a rolled back change must
 * not drop the device), on the calling thread in its own transaction, and never throws: a failure is logged, because
 * device validity is derived from the refresh family at read time and does not depend on this hook.
 */
@Slf4j
@Primary
@Component
class MobileDeviceRevokingSessionTerminator implements WebSocketSessionTerminator {

    private final WebSocketSessionTerminator delegate;
    private final MobileDeviceRevoker revoker;

    MobileDeviceRevokingSessionTerminator(
            @Qualifier("webSocketSessionTerminatorImpl") WebSocketSessionTerminator delegate,
            MobileDeviceRevoker revoker) {
        this.delegate = delegate;
        this.revoker = revoker;
    }

    @Override
    public void closeUserSessions(UUID tenantId, UUID userId, SessionCloseReason reason) {
        delegate.closeUserSessions(tenantId, userId, reason);
        afterCommit(() -> revoker.revokeDevicesOfUser(tenantId, userId, reason));
    }

    @Override
    public void closeLoginSession(UUID tenantId, UUID userId, UUID loginSessionId, SessionCloseReason reason) {
        delegate.closeLoginSession(tenantId, userId, loginSessionId, reason);
        afterCommit(() -> revoker.revokeDevicesOfSession(tenantId, userId, loginSessionId, reason));
    }

    @Override
    public void closeOtherLoginSessions(UUID tenantId, UUID userId, UUID keepLoginSessionId,
                                        Collection<UUID> otherLoginSessionIds, SessionCloseReason reason) {
        delegate.closeOtherLoginSessions(tenantId, userId, keepLoginSessionId, otherLoginSessionIds, reason);
        afterCommit(() -> revoker.revokeDevicesExceptSession(tenantId, userId, keepLoginSessionId, reason));
    }

    @Override
    public void closeTenantSessions(UUID tenantId, SessionCloseReason reason) {
        delegate.closeTenantSessions(tenantId, reason);
        afterCommit(() -> revoker.revokeDevicesOfTenant(tenantId, reason));
    }

    private void afterCommit(Runnable work) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    runSafely(work);
                }
            });
        } else {
            runSafely(work);
        }
    }

    private void runSafely(Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            log.warn("[MobileDevice] Nie udało się unieważnić urządzeń mobilnych przy zamknięciu sesji "
                    + "(ważność wynika z rodziny refresh): {}", e.toString());
        }
    }
}
