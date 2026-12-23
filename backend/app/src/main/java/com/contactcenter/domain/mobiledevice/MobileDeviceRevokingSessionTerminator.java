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
 * <p>The device hook is registered BEFORE the delegate is called: callers such as {@code UserServiceImpl} and
 * {@code TenantServiceImpl} do not wrap the call, and a failing WebSocket close must not skip the revocation. A reason
 * the delegate refuses (a local-only one) never gets a hook.
 *
 * <p>The device work runs AFTER the surrounding transaction commits (like the session close: a rolled back change must
 * not drop the device), on the calling thread in its own transaction, and never throws: a failure is logged, because
 * device validity is derived at read time (refresh family alive AND owner an active AGENT) and does not depend on
 * this hook. Note that the hook takes a second pool connection while the caller's one is still bound to the thread
 * (see {@link MobileDeviceRevoker}).
 */
@Slf4j
@Primary
@Component
public class MobileDeviceRevokingSessionTerminator implements WebSocketSessionTerminator {

    private final WebSocketSessionTerminator delegate;
    private final MobileDeviceRevoker revoker;

    public MobileDeviceRevokingSessionTerminator(
            @Qualifier("webSocketSessionTerminatorImpl") WebSocketSessionTerminator delegate,
            MobileDeviceRevoker revoker) {
        this.delegate = delegate;
        this.revoker = revoker;
    }

    @Override
    public void closeUserSessions(UUID tenantId, UUID userId, SessionCloseReason reason) {
        hookFirst(reason, () -> revoker.revokeDevicesOfUser(tenantId, userId, reason));
        delegate.closeUserSessions(tenantId, userId, reason);
    }

    @Override
    public void closeLoginSession(UUID tenantId, UUID userId, UUID loginSessionId, SessionCloseReason reason) {
        hookFirst(reason, () -> revoker.revokeDevicesOfSession(tenantId, userId, loginSessionId, reason));
        delegate.closeLoginSession(tenantId, userId, loginSessionId, reason);
    }

    @Override
    public void closeOtherLoginSessions(UUID tenantId, UUID userId, UUID keepLoginSessionId,
                                        Collection<UUID> otherLoginSessionIds, SessionCloseReason reason) {
        hookFirst(reason, () -> revoker.revokeDevicesExceptSession(tenantId, userId, keepLoginSessionId, reason));
        delegate.closeOtherLoginSessions(tenantId, userId, keepLoginSessionId, otherLoginSessionIds, reason);
    }

    @Override
    public void closeTenantSessions(UUID tenantId, SessionCloseReason reason) {
        hookFirst(reason, () -> revoker.revokeDevicesOfTenant(tenantId, reason));
        delegate.closeTenantSessions(tenantId, reason);
    }

    /** Registers the hook before the delegate runs, but only for a reason the delegate accepts (a remote one). */
    private void hookFirst(SessionCloseReason reason, Runnable work) {
        if (reason != null && reason.isRemote()) {
            afterCommit(work);
        }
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
