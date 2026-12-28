package com.contactcenter.domain.user;

import tools.jackson.databind.cfg.DateTimeFeature;
import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.api.user.dto.AgentStatusChangedEvent;
import com.contactcenter.api.user.dto.UpdateStatusRequest;
import com.contactcenter.api.user.dto.UserResponse;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.user.AppUser.UserStatus;
import com.contactcenter.domain.websocket.WebSocketEvent;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import tools.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BE-357 on a REAL PostgreSQL (Testcontainers + Flyway V174): the system reason of a BREAK after an unanswered mobile
 * call is written together with the transition by a compare-and-set from AVAILABLE, never overrides a manual state,
 * is visible in the DTO, the RabbitMQ event and the WS payload, and is cleared by EVERY later status change.
 */
@DisplayName("status_reason - integracja na prawdziwej bazie (BE-357, V174)")
class UserStatusReasonIntegrationTest {

    private static HikariDataSource pool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static UserService userService;
    private static final List<AgentStatusChangedEvent> published = new ArrayList<>();
    private static final List<Object> internalEvents = new ArrayList<>();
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
        org.springframework.context.ApplicationEventPublisher eventPublisher =
                inv -> internalEvents.add(inv);
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        when(redis.opsForValue()).thenReturn(redisValueOps);

        ctx = JpaTestContext.create(
                pool,
                new Class<?>[]{AppUser.class},
                new Class<?>[]{NoOpConfig.class},
                c -> {
                    jakarta.persistence.EntityManagerFactory emf =
                            c.getBeanFactory().getBean(jakarta.persistence.EntityManagerFactory.class);
                    AppUserRepository users = new org.springframework.data.jpa.repository.support
                            .JpaRepositoryFactory(org.springframework.orm.jpa.SharedEntityManagerCreator
                            .createSharedEntityManager(emf)).getRepository(AppUserRepository.class);
                    // registerBean so the @Transactional proxy wraps the service
                    c.registerBean("userService", UserServiceImpl.class, () -> new UserServiceImpl(
                            users, mock(PasswordEncoder.class),
                            mock(com.contactcenter.domain.tenant.TenantResourceLimitService.class),
                            rabbit, redis, mock(ContactService.class), eventPublisher,
                            mock(com.contactcenter.domain.websocket.WebSocketSessionTerminator.class)));
                });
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
        internalEvents.clear();
        org.mockito.Mockito.clearInvocations(redisValueOps);
        tenantId = PostgresTestDatabase.insertTenant(jdbc, "Tenant BE-357 " + UUID.randomUUID());
        userId = UUID.randomUUID();
        jdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash, status) "
                        + "VALUES (?, ?, 'AGENT', ?, ?, 'OFFLINE')",
                userId, tenantId, "be357-" + userId + "@test.local", "h".repeat(60));
        TenantContext.setTenantId(tenantId);
        TenantContext.setUserId(userId);
        TenantContext.setUserRole("AGENT");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private String dbReason() {
        return jdbc.queryForObject("SELECT status_reason FROM app_user WHERE user_id = ?", String.class, userId);
    }

    private String dbStatus() {
        return jdbc.queryForObject("SELECT status FROM app_user WHERE user_id = ?", String.class, userId);
    }

    private void setDbStatus(String status) {
        jdbc.update("UPDATE app_user SET status = ? WHERE user_id = ?", status, userId);
    }

    @Test
    @DisplayName("AVAILABLE -> BREAK z powodem: jeden zapis, DTO, event RabbitMQ i payload WS niosa powod")
    void breakWithReasonIsPersistedAndPublished() throws Exception {
        setDbStatus("AVAILABLE");

        assertThat(userService.markBreakAfterUnansweredCall(userId, tenantId, AgentStatusReason.REJECTED)).isTrue();

        assertThat(dbStatus()).isEqualTo("BREAK");
        assertThat(dbReason()).isEqualTo("REJECTED");
        assertThat(userService.getUser(userId, tenantId).statusReason()).isEqualTo(AgentStatusReason.REJECTED);
        assertThat(published).singleElement().satisfies(e -> {
            assertThat(e.oldStatus()).isEqualTo(UserStatus.AVAILABLE);
            assertThat(e.newStatus()).isEqualTo(UserStatus.BREAK);
            assertThat(e.statusReason()).isEqualTo("REJECTED");
            assertThat(e.reason()).as("origin reason is a different field").isNull();
        });
        // wire format -> relay Map<String,String> -> WS payload
        Jackson2JsonMessageConverter converter = new Jackson2JsonMessageConverter();
        Message wire = converter.toMessage(published.get(0), new MessageProperties());
        Map<String, String> map = JsonMappers.legacy().readValue(wire.getBody(),
                new tools.jackson.core.type.TypeReference<>() { });
        assertThat(map).containsEntry("statusReason", "REJECTED");
        WebSocketEvent ws = WebSocketEvent.agentStatusChanged(tenantId, userId, map.get("newStatus"),
                Instant.parse(map.get("statusSince")), null, map.get("statusReason"));
        assertThat(((WebSocketEvent.AgentStatusPayload) ws.payload()).statusReason()).isEqualTo("REJECTED");
        // nothing but the enum name: no personal data in the frame
        ObjectMapper om = JsonMappers.legacyBuilder().disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS).build();
        assertThat(om.writeValueAsString(ws.payload())).contains("\"statusReason\":\"REJECTED\"");
    }

    @Test
    @DisplayName("agent nie jest AVAILABLE (reczny BREAK / OFFLINE / BUSY): nic nie jest nadpisane, bez eventu")
    void manualStatesAreNotOverridden() {
        for (String status : new String[] {"BREAK", "OFFLINE", "BUSY", "AFTER_CONTACT"}) {
            setDbStatus(status);
            published.clear();

            assertThat(userService.markBreakAfterUnansweredCall(userId, tenantId, AgentStatusReason.NO_ANSWER))
                    .as(status).isFalse();

            assertThat(dbStatus()).isEqualTo(status);
            assertThat(dbReason()).isNull();
            assertThat(published).isEmpty();
        }
    }

    @Test
    @DisplayName("kazda pozniejsza zmiana statusu zeruje powod: reczna, sweeper obecnosci, konsultacja")
    void anyLaterChangeClearsTheReason() {
        for (Runnable change : new Runnable[] {
                () -> userService.updateStatus(userId, new UpdateStatusRequest(UserStatus.AVAILABLE), tenantId),
                () -> userService.updateStatus(userId, new UpdateStatusRequest(UserStatus.OFFLINE), tenantId),
                () -> userService.markOfflineOnPresenceTimeout(userId, tenantId, UserStatus.BREAK),
                () -> userService.setAgentAvailableAfterConsultCancelled(userId, tenantId)}) {
            setDbStatus("AVAILABLE");
            userService.markBreakAfterUnansweredCall(userId, tenantId, AgentStatusReason.UNREACHABLE);
            assertThat(dbReason()).isEqualTo("UNREACHABLE");

            change.run();

            assertThat(dbReason()).isNull();
            assertThat(userService.getUser(userId, tenantId).statusReason()).isNull();
        }
    }

    @Test
    @DisplayName("ten sam status (BREAK -> BREAK) nie jest zmiana: powod zostaje; zwykla zmiana na BREAK nie ma powodu")
    void sameStatusKeepsReasonAndManualBreakHasNone() {
        setDbStatus("AVAILABLE");
        userService.markBreakAfterUnansweredCall(userId, tenantId, AgentStatusReason.NO_ANSWER);

        userService.updateStatus(userId, new UpdateStatusRequest(UserStatus.BREAK), tenantId);
        assertThat(dbReason()).isEqualTo("NO_ANSWER");

        userService.updateStatus(userId, new UpdateStatusRequest(UserStatus.AVAILABLE), tenantId);
        userService.updateStatus(userId, new UpdateStatusRequest(UserStatus.BREAK), tenantId);
        assertThat(dbReason()).as("a manual break has no system reason").isNull();
    }

    @Test
    @DisplayName("tenant spoza kontekstu: odrzucone (obrona gleboka), agent nietkniety")
    void foreignTenantContextIsRejected() {
        setDbStatus("AVAILABLE");
        UUID other = UUID.randomUUID();
        TenantContext.setTenantId(other);

        org.junit.jupiter.api.Assertions.assertThrows(Exception.class, () ->
                userService.markBreakAfterUnansweredCall(userId, tenantId, AgentStatusReason.NO_ANSWER));

        assertThat(dbStatus()).isEqualTo("AVAILABLE");
        assertThat(dbReason()).isNull();
    }

    @Test
    @DisplayName("CHECK w bazie odrzuca powod spoza listy i pusty napis (kolumna nigdy nie dostaje '')")
    void databaseCheckRejectsForeignValues() {
        org.junit.jupiter.api.Assertions.assertThrows(Exception.class, () ->
                jdbc.update("UPDATE app_user SET status_reason = 'OTHER' WHERE user_id = ?", userId));
        org.junit.jupiter.api.Assertions.assertThrows(Exception.class, () ->
                jdbc.update("UPDATE app_user SET status_reason = '' WHERE user_id = ?", userId));
    }

    @Test
    @DisplayName("natywne SELECT * (lista uzytkownikow) hydratuje statusReason z kolumny V174")
    void nativeListQueryHydratesStatusReason() {
        jdbc.update("UPDATE app_user SET status = 'BREAK', status_reason = 'REJECTED' WHERE user_id = ?", userId);

        var page = userService.listUsers(tenantId, null, null, null, null,
                org.springframework.data.domain.PageRequest.of(0, 10));

        org.assertj.core.api.Assertions.assertThat(page.getContent()).singleElement()
                .extracting(com.contactcenter.api.user.dto.UserResponse::statusReason)
                .isEqualTo(com.contactcenter.domain.user.AgentStatusReason.REJECTED);
    }
}
