package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.websocket.SessionCloseReason;
import com.contactcenter.domain.websocket.WebSocketSessionTerminator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@DisplayName("MobileDeviceRevokingSessionTerminator (BE-350): dekorator unieważnia urządzenia razem z sesją")
class MobileDeviceRevokingSessionTerminatorTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID SID = UUID.randomUUID();

    private WebSocketSessionTerminator delegate;
    private MobileDeviceRevoker revoker;
    private MobileDeviceRevokingSessionTerminator terminator;

    @BeforeEach
    void setUp() {
        delegate = mock(WebSocketSessionTerminator.class);
        revoker = mock(MobileDeviceRevoker.class);
        terminator = new MobileDeviceRevokingSessionTerminator(delegate, revoker);
    }

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("closeUserSessions: deleguje i unieważnia wszystkie urządzenia agenta")
    void closeUserSessions() {
        terminator.closeUserSessions(TENANT, USER, SessionCloseReason.DEACTIVATED);

        verify(delegate).closeUserSessions(TENANT, USER, SessionCloseReason.DEACTIVATED);
        verify(revoker).revokeDevicesOfUser(TENANT, USER, SessionCloseReason.DEACTIVATED);
    }

    @Test
    @DisplayName("closeLoginSession: urządzenie tylko tej rodziny sid")
    void closeLoginSession() {
        terminator.closeLoginSession(TENANT, USER, SID, SessionCloseReason.LOGOUT);

        verify(delegate).closeLoginSession(TENANT, USER, SID, SessionCloseReason.LOGOUT);
        verify(revoker).revokeDevicesOfSession(TENANT, USER, SID, SessionCloseReason.LOGOUT);
    }

    @Test
    @DisplayName("closeOtherLoginSessions (PASSWORD_CHANGED): zostaje urządzenie bieżącej rodziny")
    void closeOtherLoginSessions() {
        terminator.closeOtherLoginSessions(TENANT, USER, SID, List.of(), SessionCloseReason.PASSWORD_CHANGED);

        verify(delegate).closeOtherLoginSessions(TENANT, USER, SID, List.of(), SessionCloseReason.PASSWORD_CHANGED);
        verify(revoker).revokeDevicesExceptSession(TENANT, USER, SID, SessionCloseReason.PASSWORD_CHANGED);
    }

    @Test
    @DisplayName("closeTenantSessions: wszystkie urządzenia tenanta")
    void closeTenantSessions() {
        terminator.closeTenantSessions(TENANT, SessionCloseReason.TENANT_DEACTIVATED);

        verify(delegate).closeTenantSessions(TENANT, SessionCloseReason.TENANT_DEACTIVATED);
        verify(revoker).revokeDevicesOfTenant(TENANT, SessionCloseReason.TENANT_DEACTIVATED);
    }

    @Test
    @DisplayName("w transakcji: urządzenia są unieważniane dopiero PO commicie, a wycofanie transakcji ich nie rusza")
    void revokesAfterCommitOnly() {
        TransactionSynchronizationManager.initSynchronization();

        terminator.closeUserSessions(TENANT, USER, SessionCloseReason.ROLE_CHANGED);
        verify(delegate).closeUserSessions(TENANT, USER, SessionCloseReason.ROLE_CHANGED);
        verifyNoInteractions(revoker);

        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(revoker).revokeDevicesOfUser(TENANT, USER, SessionCloseReason.ROLE_CHANGED);
    }

    @Test
    @DisplayName("rollback: afterCommit nie zachodzi, urządzenie zostaje")
    void rollbackKeepsDevices() {
        TransactionSynchronizationManager.initSynchronization();

        terminator.closeUserSessions(TENANT, USER, SessionCloseReason.PASSWORD_RESET);
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        verifyNoInteractions(revoker);
    }

    @Test
    @DisplayName("błąd bazy w haku nie psuje zamknięcia sesji (ważność wynika z rodziny refresh)")
    void failingHookDoesNotThrow() {
        doThrow(new IllegalStateException("db down")).when(revoker).revokeDevicesOfUser(any(), any(), any());

        terminator.closeUserSessions(TENANT, USER, SessionCloseReason.MFA_RESET);

        verify(delegate).closeUserSessions(TENANT, USER, SessionCloseReason.MFA_RESET);
    }

    @Test
    @DisplayName("odrzucony powód (delegat rzuca): brak unieważnienia")
    void delegateRejectionSkipsRevocation() {
        doThrow(new IllegalArgumentException("a remote close reason is required")).when(delegate)
                .closeUserSessions(any(), any(), any());

        try {
            terminator.closeUserSessions(TENANT, USER, SessionCloseReason.TOKEN_EXPIRED);
        } catch (IllegalArgumentException expected) {
            // propagated
        }
        verify(revoker, never()).revokeDevicesOfUser(any(), any(), any());
    }

    @Test
    @DisplayName("delegat rzuca przy zdalnym powodzie: hak urządzenia i tak jest zarejestrowany i działa po commicie")
    void failingDelegateDoesNotSkipRevocation() {
        TransactionSynchronizationManager.initSynchronization();
        doThrow(new IllegalStateException("ws close failed")).when(delegate).closeUserSessions(any(), any(), any());

        try {
            terminator.closeUserSessions(TENANT, USER, SessionCloseReason.DEACTIVATED);
        } catch (IllegalStateException expected) {
            // propagated to the caller, as before
        }
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);

        verify(revoker).revokeDevicesOfUser(TENANT, USER, SessionCloseReason.DEACTIVATED);
    }
}
