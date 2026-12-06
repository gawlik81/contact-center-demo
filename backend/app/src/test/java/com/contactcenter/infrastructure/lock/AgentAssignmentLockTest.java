package com.contactcenter.infrastructure.lock;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** BE-240: JDBC-level contract of {@link AgentAssignmentLock} (savepoint lifecycle, autocommit guard). */
@DisplayName("AgentAssignmentLock: cykl zycia savepointu i asercja autocommit (BE-240)")
class AgentAssignmentLockTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID AGENT = UUID.randomUUID();

    private final Connection con = mock(Connection.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final Savepoint savepoint = mock(Savepoint.class);
    private final PreparedStatement readStmt = mock(PreparedStatement.class);
    private final PreparedStatement setStmt = mock(PreparedStatement.class);
    private final PreparedStatement lockStmt = mock(PreparedStatement.class);
    private final ResultSet readRs = mock(ResultSet.class);

    @SuppressWarnings("unchecked")
    private void wire(boolean autoCommit) throws SQLException {
        when(jdbc.execute(org.mockito.ArgumentMatchers.<ConnectionCallback<Boolean>>any())).thenAnswer(inv -> {
            try {
                return ((ConnectionCallback<Boolean>) inv.getArgument(0)).doInConnection(con);
            } catch (SQLException e) {
                throw new IllegalArgumentException(e); // JdbcTemplate translates it in production
            }
        });
        when(con.getAutoCommit()).thenReturn(autoCommit);
        when(con.setSavepoint()).thenReturn(savepoint);
        when(con.prepareStatement(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.startsWith("SELECT current_setting")) {
                return readStmt;
            }
            return sql.equals(AdvisoryLockKeys.AGENT_ASSIGNMENT_LOCK_SQL) ? lockStmt : setStmt;
        });
        when(readStmt.executeQuery()).thenReturn(readRs);
        when(readRs.getString(1)).thenReturn("0");
    }

    @Test
    @DisplayName("timeout 55P03: rollback(savepoint) a zaraz po nim releaseSavepoint, wynik false")
    void releasesTheSavepointAfterRollbackOnTimeout() throws Exception {
        wire(false);
        when(lockStmt.execute()).thenThrow(new SQLException("lock timeout", AgentAssignmentLock.LOCK_NOT_AVAILABLE));

        assertThat(AgentAssignmentLock.tryAcquire(jdbc, TENANT, AGENT, 100)).isFalse();

        InOrder order = inOrder(con);
        order.verify(con).rollback(savepoint);
        order.verify(con).releaseSavepoint(savepoint);
    }

    @Test
    @DisplayName("sukces: savepoint zwolniony dokladnie raz, bez rollbacku")
    void releasesTheSavepointOnceOnSuccess() throws Exception {
        wire(false);

        assertThat(AgentAssignmentLock.tryAcquire(jdbc, TENANT, AGENT, 100)).isTrue();

        verify(con).releaseSavepoint(savepoint);
        verify(con, never()).rollback(savepoint);
    }

    @Test
    @DisplayName("inny blad SQL niz 55P03 jest propagowany")
    void otherSqlErrorsPropagate() throws Exception {
        wire(false);
        when(lockStmt.execute()).thenThrow(new SQLException("boom", "XX000"));

        assertThatThrownBy(() -> AgentAssignmentLock.tryAcquire(jdbc, TENANT, AGENT, 100))
                .hasRootCauseInstanceOf(SQLException.class);
        verify(con, never()).releaseSavepoint(savepoint);
    }

    @Test
    @DisplayName("autoCommit=true (brak transakcji): IllegalStateException, zadnego SQL-a ani savepointu")
    void failsFastOutsideATransaction() throws Exception {
        wire(true);

        assertThatThrownBy(() -> AgentAssignmentLock.tryAcquire(jdbc, TENANT, AGENT, 100))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("autoCommit=false");
        verify(con, never()).setSavepoint();
        verify(con, never()).prepareStatement(anyString());
    }
}
