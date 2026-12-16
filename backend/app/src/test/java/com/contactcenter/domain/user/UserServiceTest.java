package com.contactcenter.domain.user;

import com.contactcenter.domain.exception.BusinessValidationException;
import com.contactcenter.api.user.dto.*;
import com.contactcenter.domain.exception.ConflictException;
import com.contactcenter.domain.user.AppUser.UserRole;
import com.contactcenter.domain.user.AppUser.UserStatus;
import com.contactcenter.domain.tenant.TenantResourceLimitService;
import com.contactcenter.infrastructure.config.RabbitMQConfig;
import com.contactcenter.security.TenantContext;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import java.time.Instant;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Testy jednostkowe dla {@link UserService}.
 *
 * <p>Weryfikuje logikę biznesową: tworzenie, odczyt, aktualizacja,
 * soft delete, skills i zmiana statusu agenta.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("UserService – CRUD użytkowników i agentów")
class UserServiceTest {

    private static final UUID TENANT_ID   = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID USER_ID     = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID OTHER_USER_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");

    @Mock private AppUserRepository appUserRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private TenantResourceLimitService tenantResourceLimitService;
    @Mock private RabbitTemplate rabbitTemplate;
    @Mock private RedisTemplate<String, Object> redisTemplate;
    @Mock private ValueOperations<String, Object> valueOperations;
    @Mock private org.springframework.context.ApplicationEventPublisher eventPublisher;
    @Mock private com.contactcenter.domain.websocket.WebSocketSessionTerminator webSocketSessionTerminator;

    @InjectMocks
    private UserServiceImpl userService;

    @BeforeEach
    void setUp() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        // Ustaw TenantContext dla testów wymagających getUserRole/getUserId
        TenantContext.setTenantId(TENANT_ID);
        TenantContext.setUserId(OTHER_USER_ID); // różny od USER_ID domyślnie
        TenantContext.setUserRole("SUPERVISOR");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("findAvailableAgents (BE-221) pyta repozytorium wylacznie o role AGENT")
    void findAvailableAgents_queriesOnlyAgentRole() {
        AppUser agent = AppUser.builder().id(UUID.randomUUID()).role(UserRole.AGENT)
                .status(UserStatus.AVAILABLE).build();
        when(appUserRepository.findAllByStatusAndRoleAndDeletedFalse(UserStatus.AVAILABLE, UserRole.AGENT))
                .thenReturn(List.of(agent));

        assertThat(userService.findAvailableAgents()).containsExactly(agent);

        verify(appUserRepository).findAllByStatusAndRoleAndDeletedFalse(UserStatus.AVAILABLE, UserRole.AGENT);
        verify(appUserRepository, never()).findAllByStatusAndRoleAndDeletedFalse(any(), eq(UserRole.ADMIN));
        verify(appUserRepository, never()).findAllByStatusAndRoleAndDeletedFalse(any(), eq(UserRole.SUPERVISOR));
    }

    // =========================================================================
    // Tworzenie użytkownika
    // =========================================================================

    @Nested
    @DisplayName("createUser")
    class CreateUserTests {

        @Test
        @DisplayName("powinien utworzyć agenta gdy dane są poprawne")
        void shouldCreateAgentSuccessfully() {
            CreateUserRequest request = new CreateUserRequest(
                    "agent@example.com", "SecretPass1!", "Jan", "Kowalski",
                    UserRole.AGENT, List.of("SALES", "TECH_SUPPORT")
            );

            when(appUserRepository.existsByTenantIdAndEmail(TENANT_ID, "agent@example.com"))
                    .thenReturn(false);
            when(passwordEncoder.encode("SecretPass1!")).thenReturn("$2b$12$hash");

            AppUser savedUser = buildUser(USER_ID, TENANT_ID, "agent@example.com",
                    UserRole.AGENT, UserStatus.ACTIVE, List.of("SALES", "TECH_SUPPORT"));
            when(appUserRepository.save(any(AppUser.class))).thenReturn(savedUser);

            UserResponse result = userService.createUser(request, TENANT_ID);

            assertThat(result.email()).isEqualTo("agent@example.com");
            assertThat(result.role()).isEqualTo(UserRole.AGENT);
            assertThat(result.skills()).containsExactlyInAnyOrder("SALES", "TECH_SUPPORT");

            // Limit agentów powinien być sprawdzony
            verify(tenantResourceLimitService).checkAgentLimit(TENANT_ID);
            verify(appUserRepository).save(any(AppUser.class));
        }

        @Test
        @DisplayName("powinien sprawdzić limit agentów dla roli AGENT")
        void shouldCheckAgentLimitForAgentRole() {
            CreateUserRequest request = new CreateUserRequest(
                    "agent@example.com", "SecretPass1!", null, null,
                    UserRole.AGENT, null
            );
            when(appUserRepository.existsByTenantIdAndEmail(any(), any())).thenReturn(false);
            when(appUserRepository.save(any())).thenReturn(
                    buildUser(USER_ID, TENANT_ID, "agent@example.com",
                            UserRole.AGENT, UserStatus.ACTIVE, List.of())
            );

            userService.createUser(request, TENANT_ID);

            verify(tenantResourceLimitService, times(1)).checkAgentLimit(TENANT_ID);
        }

        @Test
        @DisplayName("nie powinien sprawdzać limitu agentów dla roli SUPERVISOR")
        void shouldNotCheckAgentLimitForSupervisorRole() {
            CreateUserRequest request = new CreateUserRequest(
                    "sup@example.com", "SecretPass1!", null, null,
                    UserRole.SUPERVISOR, null
            );
            when(appUserRepository.existsByTenantIdAndEmail(any(), any())).thenReturn(false);
            when(appUserRepository.save(any())).thenReturn(
                    buildUser(USER_ID, TENANT_ID, "sup@example.com",
                            UserRole.SUPERVISOR, UserStatus.ACTIVE, List.of())
            );

            userService.createUser(request, TENANT_ID);

            verify(tenantResourceLimitService, never()).checkAgentLimit(any());
        }

        @Test
        @DisplayName("powinien rzucić wyjątek gdy email jest zajęty")
        void shouldThrowWhenEmailAlreadyTaken() {
            CreateUserRequest request = new CreateUserRequest(
                    "taken@example.com", "SecretPass1!", null, null,
                    UserRole.AGENT, null
            );
            when(appUserRepository.existsByTenantIdAndEmail(TENANT_ID, "taken@example.com"))
                    .thenReturn(true);

            assertThatThrownBy(() -> userService.createUser(request, TENANT_ID))
                    .isInstanceOf(BusinessValidationException.class)
                    .hasMessageContaining("zajęty");

            verify(appUserRepository, never()).save(any());
        }

        @Test
        @DisplayName("odrzuca próbę utworzenia SUPER_ADMIN przez zwykły endpoint (HTTP 400)")
        void shouldRejectSuperAdminRoleCreationAttempt() {
            CreateUserRequest request = new CreateUserRequest(
                    "wannabe-super-admin@example.com", "SecretPass1!", null, null,
                    UserRole.SUPER_ADMIN, null
            );

            assertThatThrownBy(() -> userService.createUser(request, TENANT_ID))
                    .isInstanceOf(ResponseStatusException.class)
                    .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                            .isEqualTo(HttpStatus.BAD_REQUEST));

            verify(appUserRepository, never()).save(any());
            verify(tenantResourceLimitService, never()).checkAgentLimit(any());
        }
    }

    // =========================================================================
    // Lista użytkowników
    // =========================================================================

    @Nested
    @DisplayName("listUsers")
    class ListUsersTests {

        @Test
        @DisplayName("powinien zwrócić stronę użytkowników")
        void shouldReturnPageOfUsers() {
            AppUser user = buildUser(USER_ID, TENANT_ID, "agent@example.com",
                    UserRole.AGENT, UserStatus.AVAILABLE, List.of("SALES"));
            PageRequest pageable = PageRequest.of(0, 20);
            Page<AppUser> page = new PageImpl<>(List.of(user), pageable, 1);

            when(appUserRepository.findAllByTenantIdWithFilters(TENANT_ID, null, null, null, null, pageable))
                    .thenReturn(page);

            Page<UserResponse> result = userService.listUsers(TENANT_ID, null, null, null, null, pageable);

            assertThat(result.getTotalElements()).isEqualTo(1);
            assertThat(result.getContent()).hasSize(1);
            assertThat(result.getContent().get(0).email()).isEqualTo("agent@example.com");
        }
    }

    // =========================================================================
    // Odczyt użytkownika
    // =========================================================================

    @Nested
    @DisplayName("getUser")
    class GetUserTests {

        @Test
        @DisplayName("powinien zwrócić użytkownika gdy istnieje")
        void shouldReturnUserWhenExists() {
            AppUser user = buildUser(USER_ID, TENANT_ID, "agent@example.com",
                    UserRole.AGENT, UserStatus.ACTIVE, List.of());

            when(appUserRepository.findByIdAndTenantIdAndDeletedFalse(USER_ID, TENANT_ID))
                    .thenReturn(Optional.of(user));

            UserResponse result = userService.getUser(USER_ID, TENANT_ID);

            assertThat(result.id()).isEqualTo(USER_ID);
            assertThat(result.email()).isEqualTo("agent@example.com");
        }

        @Test
        @DisplayName("powinien rzucić EntityNotFoundException gdy użytkownik nie istnieje")
        void shouldThrowWhenUserNotFound() {
            when(appUserRepository.findByIdAndTenantIdAndDeletedFalse(USER_ID, TENANT_ID))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() -> userService.getUser(USER_ID, TENANT_ID))
                    .isInstanceOf(EntityNotFoundException.class);
        }
    }

    // =========================================================================
    // Aktualizacja
    // =========================================================================

    @Nested
    @DisplayName("updateUser")
    class UpdateUserTests {

        @Test
        @DisplayName("ADMIN powinien zaktualizować imię, nazwisko i skills")
        void shouldUpdateNameAndSkills() {
            TenantContext.setUserRole("ADMIN");
            AppUser user = buildUser(USER_ID, TENANT_ID, "agent@example.com",
                    UserRole.AGENT, UserStatus.ACTIVE, new ArrayList<>(List.of("OLD_SKILL")));

            when(appUserRepository.findByIdAndTenantIdAndDeletedFalse(USER_ID, TENANT_ID))
                    .thenReturn(Optional.of(user));
            when(appUserRepository.save(any(AppUser.class))).thenReturn(user);

            UpdateUserRequest request = new UpdateUserRequest("Jan", "Kowalski",
                    List.of("SALES", "BILLING"), null);

            UserResponse result = userService.updateUser(USER_ID, request, TENANT_ID);

            assertThat(user.getFirstName()).isEqualTo("Jan");
            assertThat(user.getLastName()).isEqualTo("Kowalski");
            assertThat(user.getSkills()).containsExactlyInAnyOrder("SALES", "BILLING");
        }

        @Test
        @DisplayName("powinien ignorować null w polach PATCH")
        void shouldIgnoreNullFields() {
            TenantContext.setUserRole("ADMIN");
            AppUser user = buildUser(USER_ID, TENANT_ID, "agent@example.com",
                    UserRole.AGENT, UserStatus.ACTIVE, new ArrayList<>(List.of("EXISTING")));
            user.setFirstName("OriginalFirst");

            when(appUserRepository.findByIdAndTenantIdAndDeletedFalse(USER_ID, TENANT_ID))
                    .thenReturn(Optional.of(user));
            when(appUserRepository.save(any(AppUser.class))).thenReturn(user);

            // Wszystkie pola null – nic nie powinno się zmienić
            UpdateUserRequest request = new UpdateUserRequest(null, null, null, null);

            userService.updateUser(USER_ID, request, TENANT_ID);

            assertThat(user.getFirstName()).isEqualTo("OriginalFirst");
            assertThat(user.getSkills()).containsExactly("EXISTING");
        }

        @Test
        @DisplayName("BE-373: mfaEnabled (false i true) -> MfaFieldNotSupportedException PRZED załadowaniem użytkownika")
        void shouldRejectMfaEnabledFieldBeforeLoadingUser() {
            TenantContext.setUserRole("ADMIN");

            for (boolean value : new boolean[] {false, true}) {
                assertThatThrownBy(() -> userService.updateUser(USER_ID,
                        new UpdateUserRequest("Jan", null, null, value), TENANT_ID))
                        .isInstanceOf(MfaFieldNotSupportedException.class);
            }

            org.mockito.Mockito.verifyNoInteractions(appUserRepository);
        }

        @Test
        @DisplayName("BE-373: SUPERVISOR z mfaEnabled nadal dostaje 403 (przed 400)")
        void supervisorWithMfaEnabledGets403() {
            // TenantContext rola SUPERVISOR ustawiona w setUp()
            assertThatThrownBy(() -> userService.updateUser(USER_ID,
                    new UpdateUserRequest(null, null, null, false), TENANT_ID))
                    .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
            org.mockito.Mockito.verifyNoInteractions(appUserRepository);
        }

        @Test
        @DisplayName("SUPERVISOR może zaktualizować wyłącznie skills agenta")
        void supervisorShouldUpdateOnlySkillsOfAgent() {
            // TenantContext.setUserRole("SUPERVISOR") ustawione domyślnie w setUp()
            AppUser user = buildUser(USER_ID, TENANT_ID, "agent@example.com",
                    UserRole.AGENT, UserStatus.ACTIVE, new ArrayList<>(List.of("OLD_SKILL")));

            when(appUserRepository.findByIdAndTenantIdAndDeletedFalse(USER_ID, TENANT_ID))
                    .thenReturn(Optional.of(user));
            when(appUserRepository.save(any(AppUser.class))).thenReturn(user);

            UpdateUserRequest request = new UpdateUserRequest(null, null, List.of("SALES"), null);

            userService.updateUser(USER_ID, request, TENANT_ID);

            assertThat(user.getSkills()).containsExactly("SALES");
        }

        @Test
        @DisplayName("SUPERVISOR nie może zmienić imienia/nazwiska agenta (refaktor ról)")
        void supervisorCannotUpdateNameOfAgent() {
            AppUser user = buildUser(USER_ID, TENANT_ID, "agent@example.com",
                    UserRole.AGENT, UserStatus.ACTIVE, new ArrayList<>());

            when(appUserRepository.findByIdAndTenantIdAndDeletedFalse(USER_ID, TENANT_ID))
                    .thenReturn(Optional.of(user));

            UpdateUserRequest request = new UpdateUserRequest("Jan", null, null, null);

            assertThatThrownBy(() -> userService.updateUser(USER_ID, request, TENANT_ID))
                    .isInstanceOf(AccessDeniedException.class);

            verify(appUserRepository, never()).save(any());
        }

        @Test
        @DisplayName("SUPERVISOR nie może edytować użytkownika z rolą SUPERVISOR/ADMIN (refaktor ról)")
        void supervisorCannotUpdateNonAgentUser() {
            AppUser user = buildUser(USER_ID, TENANT_ID, "other-supervisor@example.com",
                    UserRole.SUPERVISOR, UserStatus.ACTIVE, new ArrayList<>());

            when(appUserRepository.findByIdAndTenantIdAndDeletedFalse(USER_ID, TENANT_ID))
                    .thenReturn(Optional.of(user));

            UpdateUserRequest request = new UpdateUserRequest(null, null, List.of("SALES"), null);

            assertThatThrownBy(() -> userService.updateUser(USER_ID, request, TENANT_ID))
                    .isInstanceOf(AccessDeniedException.class);

            verify(appUserRepository, never()).save(any());
        }
    }

    // =========================================================================
    // Soft delete
    // =========================================================================

    @Nested
    @DisplayName("deleteUser")
    class DeleteUserTests {

        @Test
        @DisplayName("powinien wykonać soft delete agenta bez aktywnych kontaktów")
        void shouldSoftDeleteAgentWithoutActiveContacts() {
            AppUser user = buildUser(USER_ID, TENANT_ID, "agent@example.com",
                    UserRole.AGENT, UserStatus.ACTIVE, List.of());

            when(appUserRepository.findByIdAndTenantIdAndDeletedFalse(USER_ID, TENANT_ID))
                    .thenReturn(Optional.of(user));
            when(appUserRepository.existsActiveContactsByUserId(USER_ID, TENANT_ID))
                    .thenReturn(false);
            when(appUserRepository.softDeleteUser(USER_ID, TENANT_ID)).thenReturn(1);

            assertThatCode(() -> userService.deleteUser(USER_ID, TENANT_ID, OTHER_USER_ID))
                    .doesNotThrowAnyException();

            verify(appUserRepository).softDeleteUser(USER_ID, TENANT_ID);
            // BE-233: usuniete konto traci otwarte sesje WebSocket
            verify(webSocketSessionTerminator).closeUserSessions(TENANT_ID, USER_ID,
                    com.contactcenter.domain.websocket.SessionCloseReason.DEACTIVATED);
        }

        @Test
        @DisplayName("powinien rzucić ConflictException gdy agent ma aktywne kontakty")
        void shouldThrowConflictWhenAgentHasActiveContacts() {
            AppUser user = buildUser(USER_ID, TENANT_ID, "agent@example.com",
                    UserRole.AGENT, UserStatus.BUSY, List.of());

            when(appUserRepository.findByIdAndTenantIdAndDeletedFalse(USER_ID, TENANT_ID))
                    .thenReturn(Optional.of(user));
            when(appUserRepository.existsActiveContactsByUserId(USER_ID, TENANT_ID))
                    .thenReturn(true);

            assertThatThrownBy(() -> userService.deleteUser(USER_ID, TENANT_ID, OTHER_USER_ID))
                    .isInstanceOf(ConflictException.class)
                    .hasMessageContaining("aktywnymi kontaktami");

            verify(appUserRepository, never()).softDeleteUser(any(), any());
        }

        @Test
        @DisplayName("powinien rzucić wyjątek gdy próbuje usunąć siebie")
        void shouldThrowWhenDeletingSelf() {
            assertThatThrownBy(() -> userService.deleteUser(USER_ID, TENANT_ID, USER_ID))
                    .isInstanceOf(BusinessValidationException.class)
                    .hasMessageContaining("własnego konta");

            verify(appUserRepository, never()).findByIdAndTenantIdAndDeletedFalse(any(), any());
        }

        @Test
        @DisplayName("nie powinien sprawdzać aktywnych kontaktów dla SUPERVISORA")
        void shouldNotCheckContactsForSupervisor() {
            AppUser supervisor = buildUser(USER_ID, TENANT_ID, "sup@example.com",
                    UserRole.SUPERVISOR, UserStatus.ACTIVE, List.of());

            when(appUserRepository.findByIdAndTenantIdAndDeletedFalse(USER_ID, TENANT_ID))
                    .thenReturn(Optional.of(supervisor));
            when(appUserRepository.softDeleteUser(USER_ID, TENANT_ID)).thenReturn(1);

            userService.deleteUser(USER_ID, TENANT_ID, OTHER_USER_ID);

            verify(appUserRepository, never()).existsActiveContactsByUserId(any(), any());
        }
    }

    // =========================================================================
    // Skills
    // =========================================================================

    @Nested
    @DisplayName("listSkills")
    class ListSkillsTests {

        @Test
        @DisplayName("powinien zwrócić unikalne skills tenanta")
        void shouldReturnDistinctSkills() {
            when(appUserRepository.findAllDistinctSkillsByTenantId(TENANT_ID))
                    .thenReturn(List.of("BILLING", "SALES", "TECH_SUPPORT"));

            List<String> result = userService.listSkills(TENANT_ID);

            assertThat(result).containsExactly("BILLING", "SALES", "TECH_SUPPORT");
        }

        @Test
        @DisplayName("powinien zwrócić pustą listę gdy brak użytkowników ze skills")
        void shouldReturnEmptyListWhenNoSkills() {
            when(appUserRepository.findAllDistinctSkillsByTenantId(TENANT_ID))
                    .thenReturn(List.of());

            List<String> result = userService.listSkills(TENANT_ID);

            assertThat(result).isEmpty();
        }
    }

    // =========================================================================
    // Zmiana statusu
    // =========================================================================

    @Nested
    @DisplayName("updateStatus")
    class UpdateStatusTests {

        @Test
        @DisplayName("powinien zmienić status i opublikować event RabbitMQ")
        void shouldChangeStatusAndPublishEvent() {
            AppUser user = buildUser(USER_ID, TENANT_ID, "agent@example.com",
                    UserRole.AGENT, UserStatus.AVAILABLE, List.of());

            when(appUserRepository.findByIdAndTenantIdAndDeletedFalse(USER_ID, TENANT_ID))
                    .thenReturn(Optional.of(user));
            when(appUserRepository.save(any(AppUser.class))).thenReturn(user);

            UpdateStatusRequest request = new UpdateStatusRequest(UserStatus.BUSY);

            userService.updateStatus(USER_ID, request, TENANT_ID);

            verify(rabbitTemplate).convertAndSend(
                    eq(RabbitMQConfig.EXCHANGE_EVENTS),
                    eq("agent.status.changed"),
                    any(AgentStatusChangedEvent.class)
            );
            // Po issue #15: Redis przechowuje Map z pełnymi danymi sesji (nie tylko status)
            verify(valueOperations).set(
                    eq("session:agent:" + USER_ID),
                    argThat(val -> {
                        if (!(val instanceof java.util.Map<?, ?> map)) return false;
                        return "BUSY".equals(map.get("status"))
                                && USER_ID.toString().equals(map.get("userId"))
                                && TENANT_ID.toString().equals(map.get("tenantId"));
                    }),
                    any()
            );
        }

        @Test
        @DisplayName("BE-166: ten sam status – bez zapisu encji i bez eventu, TTL w Redis odświeżony")
        void shouldNotPublishWhenStatusUnchanged() {
            AppUser user = buildUser(USER_ID, TENANT_ID, "agent@example.com",
                    UserRole.AGENT, UserStatus.AVAILABLE, List.of());
            when(appUserRepository.findByIdAndTenantIdAndDeletedFalse(USER_ID, TENANT_ID))
                    .thenReturn(Optional.of(user));
            Instant before = user.getStatusChangedAt();

            userService.updateStatus(USER_ID, new UpdateStatusRequest(UserStatus.AVAILABLE), TENANT_ID);

            verify(rabbitTemplate, org.mockito.Mockito.never()).convertAndSend(
                    anyString(), anyString(), any(AgentStatusChangedEvent.class));
            verify(appUserRepository, org.mockito.Mockito.never()).save(any(AppUser.class));
            assertThat(user.getStatusChangedAt()).isEqualTo(before);
            verify(valueOperations).set(eq("session:agent:" + USER_ID), any(), any());
            // unchanged AVAILABLE still triggers the routing retry - via an internal event, not agent.status.changed
            verify(eventPublisher).publishEvent(
                    new AgentAvailabilityRefreshedEvent(USER_ID, TENANT_ID));
        }

        @Test
        @DisplayName("BE-166: ten sam status inny niz AVAILABLE – ani event WS, ani retry routingu")
        void shouldNotRequestRoutingRetryForUnchangedNonAvailable() {
            AppUser user = buildUser(USER_ID, TENANT_ID, "agent@example.com",
                    UserRole.AGENT, UserStatus.BREAK, List.of());
            when(appUserRepository.findByIdAndTenantIdAndDeletedFalse(USER_ID, TENANT_ID))
                    .thenReturn(Optional.of(user));

            userService.updateStatus(USER_ID, new UpdateStatusRequest(UserStatus.BREAK), TENANT_ID);

            verify(eventPublisher, org.mockito.Mockito.never()).publishEvent(any(Object.class));
        }

        @Test
        @DisplayName("BE-166: realna zmiana na AVAILABLE – event RabbitMQ (retry przez konsumenta), bez eventu wewnetrznego")
        void shouldNotPublishInternalEventOnRealTransition() {
            AppUser user = buildUser(USER_ID, TENANT_ID, "agent@example.com",
                    UserRole.AGENT, UserStatus.BREAK, List.of());
            when(appUserRepository.findByIdAndTenantIdAndDeletedFalse(USER_ID, TENANT_ID))
                    .thenReturn(Optional.of(user));
            when(appUserRepository.save(any(AppUser.class))).thenReturn(user);

            userService.updateStatus(USER_ID, new UpdateStatusRequest(UserStatus.AVAILABLE), TENANT_ID);

            verify(rabbitTemplate).convertAndSend(eq(RabbitMQConfig.EXCHANGE_EVENTS),
                    eq("agent.status.changed"), any(AgentStatusChangedEvent.class));
            verify(eventPublisher, org.mockito.Mockito.never()).publishEvent(any(Object.class));
        }

        @Test
        @DisplayName("powinien rzucić wyjątek dla niedozwolonego statusu ACTIVE")
        void shouldThrowForInvalidStatusACTIVE() {
            UpdateStatusRequest request = new UpdateStatusRequest(UserStatus.ACTIVE);

            assertThatThrownBy(() -> userService.updateStatus(USER_ID, request, TENANT_ID))
                    .isInstanceOf(BusinessValidationException.class)
                    .hasMessageContaining("Niedozwolony status");
        }

        @Test
        @DisplayName("agent powinien rzucić AccessDeniedException przy próbie zmiany cudzego statusu")
        void shouldThrowWhenAgentChangesOtherAgentStatus() {
            TenantContext.setUserRole("AGENT");
            TenantContext.setUserId(OTHER_USER_ID);

            UpdateStatusRequest request = new UpdateStatusRequest(UserStatus.BUSY);

            // USER_ID != OTHER_USER_ID → AccessDeniedException
            assertThatThrownBy(() -> userService.updateStatus(USER_ID, request, TENANT_ID))
                    .isInstanceOf(AccessDeniedException.class);
        }

        @Test
        @DisplayName("supervisor powinien móc zmienić status innego agenta")
        void supervisorShouldChangeOtherAgentStatus() {
            TenantContext.setUserRole("SUPERVISOR");
            TenantContext.setUserId(OTHER_USER_ID);

            AppUser user = buildUser(USER_ID, TENANT_ID, "agent@example.com",
                    UserRole.AGENT, UserStatus.AVAILABLE, List.of());

            when(appUserRepository.findByIdAndTenantIdAndDeletedFalse(USER_ID, TENANT_ID))
                    .thenReturn(Optional.of(user));
            when(appUserRepository.save(any(AppUser.class))).thenReturn(user);

            UpdateStatusRequest request = new UpdateStatusRequest(UserStatus.BREAK);

            assertThatCode(() -> userService.updateStatus(USER_ID, request, TENANT_ID))
                    .doesNotThrowAnyException();
        }
    }

    // =========================================================================
    // Metody pomocnicze
    // =========================================================================

    private AppUser buildUser(UUID id, UUID tenantId, String email,
                               UserRole role, UserStatus status, List<String> skills) {
        return AppUser.builder()
                .id(id)
                .tenantId(tenantId)
                .email(email)
                .passwordHash("$2b$12$hash")
                .role(role)
                .status(status)
                .active(true)
                .mfaEnabled(false)
                .passwordResetRequired(false)
                .deleted(false)
                .skills(new ArrayList<>(skills))
                .build();
    }
}
