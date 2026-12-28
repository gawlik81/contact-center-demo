package com.contactcenter.domain.user;

import com.contactcenter.api.user.dto.AgentStatusChangedEvent;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.user.AppUser.UserStatus;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BE-359 on a REAL PostgreSQL: the two compare-and-sets of {@link UserService} behind the mobile ACW. The transition
 * applies only from the expected state (and, for the return, only for the exact AFTER_CONTACT period), clears
 * {@code status_reason}, publishes exactly one {@code agent.status.changed}, and nothing else is ever overridden.
 */
@DisplayName("UserService.endMobileCall / returnFromAfterContact - prawdziwa baza (BE-359)")
class UserMobileAfterContactIntegrationTest {

    private static HikariDataSource pool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static UserService userService;
    private static final List<AgentStatusChangedEvent> published = new ArrayList<>();
    @SuppressWarnings("unchecked")
    private static final ValueOperations<String, Object> redisValueOps = mock(ValueOperations.class);

    @org.springframework.context.annotation.Configuration
    static class NoOpConfig {
    }

    private UUID tenantId;
    private UUID userId;

    @BeforeAll
    @SuppressWarnings("unchecked")
    static void startContext() {
        pool = PostgresTestDatabase.superuserPool(4);
        jdbc = new JdbcTemplate(pool);
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        doAnswer(inv -> {
            if (inv.getArgument(2) instanceof AgentStatusChangedEvent e) {
                published.add(e);
            }
            return null;
        }).when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class));
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        when(redis.opsForValue()).thenReturn(redisValueOps);
        ctx = JpaTestContext.create(pool, new Class<?>[]{AppUser.class}, new Class<?>[]{NoOpConfig.class},
                c -> UserServiceTestSupport.registerUserService(c, rabbit, redis, mock(ContactService.class),
                        e -> { }));
        userService = ctx.getBean(UserService.class);
    }

    @AfterAll
    static void stopContext() {
        JpaTestContext.close(ctx);
        pool.close();
    }

    @BeforeEach
    void setUp() {
        published.clear();
        org.mockito.Mockito.clearInvocations(redisValueOps);
        tenantId = PostgresTestDatabase.insertTenant(jdbc, "Tenant BE-359 user " + UUID.randomUUID());
        userId = UUID.randomUUID();
        jdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash, status) "
                        + "VALUES (?, ?, 'AGENT', ?, ?, 'BUSY')",
                userId, tenantId, "be359-" + userId + "@test.local", "h".repeat(60));
        TenantContext.setTenantId(tenantId);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private String dbStatus() {
        return jdbc.queryForObject("SELECT status FROM app_user WHERE user_id = ?", String.class, userId);
    }

    private Instant dbSince() {
        return jdbc.queryForObject("SELECT status_changed_at FROM app_user WHERE user_id = ?", Timestamp.class,
                userId).toInstant();
    }

    private static Instant stamp() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    @Test
    @DisplayName("BUSY -> AFTER_CONTACT: jeden zapis ze znacznikiem `at`, jeden event, powód systemowy wyczyszczony")
    void busyToAfterContact() {
        jdbc.update("UPDATE app_user SET status_reason = NULL WHERE user_id = ?", userId);
        Instant at = stamp();

        assertThat(userService.endMobileCall(userId, tenantId, UserStatus.AFTER_CONTACT, at)).isTrue();

        assertThat(dbStatus()).isEqualTo("AFTER_CONTACT");
        assertThat(dbSince()).isEqualTo(at);
        assertThat(published).singleElement().satisfies(e -> {
            assertThat(e.oldStatus()).isEqualTo(UserStatus.BUSY);
            assertThat(e.newStatus()).isEqualTo(UserStatus.AFTER_CONTACT);
            assertThat(e.statusSince()).isEqualTo(at);
            assertThat(e.reason()).as("no new reason value on the wire").isNull();
        });
    }

    @Test
    @DisplayName("BUSY -> AVAILABLE (ACW 0): jedno przejście, jeden event")
    void busyToAvailable() {
        assertThat(userService.endMobileCall(userId, tenantId, UserStatus.AVAILABLE, stamp())).isTrue();

        assertThat(dbStatus()).isEqualTo("AVAILABLE");
        assertThat(published).singleElement().satisfies(e -> {
            assertThat(e.oldStatus()).isEqualTo(UserStatus.BUSY);
            assertThat(e.newStatus()).isEqualTo(UserStatus.AVAILABLE);
        });
    }

    @Test
    @DisplayName("agent nie jest BUSY (każdy inny status): nic nie jest nadpisane, bez eventu")
    void onlyBusyIsMoved() {
        for (String status : new String[] {"AVAILABLE", "BREAK", "OFFLINE", "AFTER_CONTACT"}) {
            jdbc.update("UPDATE app_user SET status = ? WHERE user_id = ?", status, userId);
            published.clear();

            assertThat(userService.endMobileCall(userId, tenantId, UserStatus.AFTER_CONTACT, stamp()))
                    .as(status).isFalse();

            assertThat(dbStatus()).isEqualTo(status);
            assertThat(published).isEmpty();
        }
    }

    @Test
    @DisplayName("status docelowy inny niż AFTER_CONTACT / AVAILABLE jest odrzucany (nie da się przez to ustawić BREAK/OFFLINE)")
    void foreignTargetIsRejected() {
        for (UserStatus target : new UserStatus[] {UserStatus.BREAK, UserStatus.OFFLINE, UserStatus.BUSY}) {
            Assertions.assertThrows(com.contactcenter.domain.exception.BusinessValidationException.class,
                    () -> userService.endMobileCall(userId, tenantId, target, stamp()));
        }
        assertThat(dbStatus()).isEqualTo("BUSY");
    }

    @Test
    @DisplayName("powrót: tylko z AFTER_CONTACT i tylko dla dokładnie tego okresu (`since`); jeden event")
    void returnIsPinnedToTheAfterContactPeriod() {
        Instant at = stamp();
        userService.endMobileCall(userId, tenantId, UserStatus.AFTER_CONTACT, at);
        published.clear();

        assertThat(userService.returnFromAfterContact(userId, tenantId, at.plusNanos(1_000), stamp()))
                .as("another period").isFalse();
        assertThat(userService.returnFromAfterContact(userId, tenantId, at.minusSeconds(1), stamp()))
                .as("another period").isFalse();
        assertThat(dbStatus()).isEqualTo("AFTER_CONTACT");
        assertThat(published).isEmpty();

        assertThat(userService.returnFromAfterContact(userId, tenantId, at, stamp())).isTrue();
        assertThat(userService.returnFromAfterContact(userId, tenantId, at, stamp())).as("second time").isFalse();

        assertThat(dbStatus()).isEqualTo("AVAILABLE");
        assertThat(published).singleElement().satisfies(e -> {
            assertThat(e.oldStatus()).isEqualTo(UserStatus.AFTER_CONTACT);
            assertThat(e.newStatus()).isEqualTo(UserStatus.AVAILABLE);
        });
    }

    @Test
    @DisplayName("powrót nie rusza BREAK / OFFLINE / AVAILABLE / BUSY nawet z pasującym `since`")
    void returnNeverTouchesOtherStatuses() {
        for (String status : new String[] {"BREAK", "OFFLINE", "AVAILABLE", "BUSY"}) {
            jdbc.update("UPDATE app_user SET status = ?, status_changed_at = now() WHERE user_id = ?", status, userId);
            Instant since = dbSince();
            published.clear();

            assertThat(userService.returnFromAfterContact(userId, tenantId, since, stamp())).as(status).isFalse();

            assertThat(dbStatus()).isEqualTo(status);
            assertThat(published).isEmpty();
        }
    }

    @Test
    @DisplayName("obrona w głąb: tenant spoza kontekstu odrzucony, agent nietknięty (oba CAS)")
    void foreignTenantContextIsRejected() {
        TenantContext.setTenantId(UUID.randomUUID());

        Assertions.assertThrows(Exception.class,
                () -> userService.endMobileCall(userId, tenantId, UserStatus.AFTER_CONTACT, stamp()));
        Assertions.assertThrows(Exception.class,
                () -> userService.returnFromAfterContact(userId, tenantId, stamp(), stamp()));

        assertThat(dbStatus()).isEqualTo("BUSY");
        assertThat(published).isEmpty();
    }

    @Test
    @DisplayName("S4: BREAK wpisany między commitem a zapisem sesji Redis: sesja NIE wraca do starego statusu (oba CAS)")
    void sessionWriteDoesNotOverrideAConcurrentManualChange() {
        org.springframework.transaction.support.TransactionTemplate tx =
                new org.springframework.transaction.support.TransactionTemplate(
                        ctx.getBean(org.springframework.transaction.PlatformTransactionManager.class));
        Instant at = stamp();

        tx.executeWithoutResult(s -> {
            // registered BEFORE the service's own after-commit callback, so it runs first: the agent's manual BREAK
            // commits (and writes its own session) between the transition's commit and its session write
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            jdbc.update("UPDATE app_user SET status = 'BREAK', status_changed_at = now() "
                                    + "WHERE user_id = ?", userId);
                        }
                    });
            userService.endMobileCall(userId, tenantId, UserStatus.AFTER_CONTACT, at);
        });

        assertThat(dbStatus()).isEqualTo("BREAK");
        org.mockito.ArgumentCaptor<Object> written = org.mockito.ArgumentCaptor.forClass(Object.class);
        org.mockito.Mockito.verify(redisValueOps, org.mockito.Mockito.never()).set(anyString(), written.capture(),
                any(java.time.Duration.class));
    }

    @Test
    @DisplayName("S4: gdy status w bazie nadal zgadza się z przejściem, sesja Redis jest zapisana")
    void sessionIsWrittenWhileTheDatabaseStillAgrees() {
        userService.endMobileCall(userId, tenantId, UserStatus.AFTER_CONTACT, stamp());

        org.mockito.Mockito.verify(redisValueOps).set(anyString(), any(), any(java.time.Duration.class));
    }

    @Test
    @DisplayName("fallback \"powrót od razu\" z afterCommit transakcji (ścieżka dialera): UPDATE naprawdę się zatwierdza (REQUIRES_NEW)")
    void immediateReturnFromAfterCommitIsReallyCommitted() {
        com.contactcenter.domain.aftercontact.InMemoryAfterContactReturnQueue queue =
                new com.contactcenter.domain.aftercontact.InMemoryAfterContactReturnQueue();
        com.contactcenter.domain.mobiledevice.MobileDeviceService devices =
                mock(com.contactcenter.domain.mobiledevice.MobileDeviceService.class);
        when(devices.mobileAfterContactSeconds(tenantId)).thenReturn(30);
        com.contactcenter.domain.aftercontact.MobileAfterContactService afterContact =
                new com.contactcenter.domain.aftercontact.MobileAfterContactService(queue, userService, devices,
                        new com.contactcenter.domain.aftercontact.MobileAfterContactMetrics(
                                new io.micrometer.core.instrument.simple.SimpleMeterRegistry()));
        // the dialer handler has just written AFTER_CONTACT (status_changed_at = since) in its transaction
        jdbc.update("UPDATE app_user SET status = 'AFTER_CONTACT', status_changed_at = ? WHERE user_id = ?",
                Timestamp.from(stamp()), userId);
        Instant since = dbSince();
        afterContact.recordCallLeg(tenantId, userId, "CA-tx", true);
        queue.failNextSchedule(new IllegalStateException("redis down"));
        org.springframework.transaction.support.TransactionTemplate tx =
                new org.springframework.transaction.support.TransactionTemplate(
                        ctx.getBean(org.springframework.transaction.PlatformTransactionManager.class));

        tx.executeWithoutResult(s -> afterContact.onAfterContactStarted(tenantId, userId, "CA-tx", since));

        assertThat(dbStatus()).as("committed in its own transaction, not lost in the finished one")
                .isEqualTo("AVAILABLE");
        assertThat(queue.all()).isEmpty();
        assertThat(published).singleElement().satisfies(e -> assertThat(e.newStatus()).isEqualTo(UserStatus.AVAILABLE));
    }
}
