package com.contactcenter.domain.tenant;

import com.contactcenter.domain.exception.BusinessValidationException;
import com.contactcenter.api.tenant.dto.CreateTenantRequest;
import com.contactcenter.api.tenant.dto.TenantFilterParams;
import com.contactcenter.api.tenant.dto.TenantResourceLimitsDto;
import com.contactcenter.api.tenant.dto.TenantResponse;
import com.contactcenter.api.tenant.dto.TenantTwilioConfigRequest;
import com.contactcenter.api.tenant.dto.UpdateTenantRequest;
import com.contactcenter.domain.exception.CrossTenantAccessException;
import com.contactcenter.domain.retention.RetentionPolicyService;
import com.contactcenter.domain.tenant.Tenant.TenantStatus;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.security.TenantContext;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Testy jednostkowe dla {@link TenantService}.
 *
 * <p>Weryfikuje logikę biznesową bez dostępu do bazy danych (mock repository).
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("TenantService – zarządzanie tenantami")
class TenantServiceTest {

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID USER_ID   = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private TenantRowLock tenantRowLock;

    @Mock
    private UserService userService;

    @Mock
    private AdminMetricsService adminMetricsService;

    @Mock
    private RetentionPolicyService retentionPolicyService;

    @Mock
    private com.contactcenter.domain.websocket.WebSocketSessionTerminator webSocketSessionTerminator;

    @Mock
    private TenantStatusGate tenantStatusGate;

    @Mock
    private com.contactcenter.domain.audit.AuditLogService auditLogService;

    @Mock
    private org.springframework.context.ApplicationEventPublisher eventPublisher;

    @Mock
    private com.contactcenter.domain.mobiledevice.MobileDeviceRevoker mobileDeviceRevoker;

    @org.mockito.Spy
    private io.micrometer.core.instrument.simple.SimpleMeterRegistry meters =
            new io.micrometer.core.instrument.simple.SimpleMeterRegistry();

    @InjectMocks
    private TenantServiceImpl tenantService;

    private Tenant activeTenant;

    @BeforeEach
    void setUp() {
        Map<String, Object> config = new HashMap<>();
        config.put("max_agents", 100);
        config.put("max_queues", 50);
        config.put("max_campaigns", 20);
        config.put("timezone", "Europe/Warsaw");

        activeTenant = Tenant.builder()
                .id(TENANT_ID)
                .name("Acme Corporation")
                .status(TenantStatus.ACTIVE)
                .config(config)
                .createdAt(Instant.now())
                .build();

        // Mockito @InjectMocks używa konstruktora (Lombok @RequiredArgsConstructor) — pola finalne
        // (tenantRepository, retentionPolicyService) są wstrzykiwane automatycznie. Pola non-final
        // (adminMetricsService, userService) są pomijane przez konstruktor — ustawiamy je ręcznie
        // przez setter, zgodnie ze wzorcem @Autowired @Lazy używanym w TenantServiceImpl.
        tenantService.setAdminMetricsService(adminMetricsService);
        tenantService.setUserService(userService);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    // =========================================================================
    // Tworzenie tenanta
    // =========================================================================

    @Nested
    @DisplayName("createTenant()")
    class CreateTenant {

        @Test
        @DisplayName("powinien utworzyć tenanta z domyślnymi limitami gdy limits == null")
        void shouldCreateTenantWithDefaultLimitsWhenLimitsIsNull() {
            // given
            CreateTenantRequest request = new CreateTenantRequest("New Tenant", null);
            when(tenantRepository.existsByNameIgnoreCase("New Tenant")).thenReturn(false);
            when(tenantRepository.save(any(Tenant.class))).thenAnswer(inv -> {
                Tenant t = inv.getArgument(0);
                t = Tenant.builder()
                        .id(UUID.randomUUID())
                        .name(t.getName())
                        .status(t.getStatus())
                        .config(t.getConfig())
                        .createdAt(t.getCreatedAt())
                        .build();
                return t;
            });

            // when
            TenantResponse response = tenantService.createTenant(request);

            // then
            assertThat(response.name()).isEqualTo("New Tenant");
            assertThat(response.status()).isEqualTo(TenantStatus.ACTIVE);
            assertThat(response.limits().maxAgents()).isEqualTo(100);
            assertThat(response.limits().maxQueues()).isEqualTo(50);
            assertThat(response.limits().maxCampaigns()).isEqualTo(20);
            verify(tenantRepository).save(any(Tenant.class));
            // BE-111: seedowanie domyślnych polityk retencji wołane zaraz po zapisie tenanta
            verify(retentionPolicyService).seedDefaultPolicies(response.id());
        }

        @Test
        @DisplayName("powinien utworzyć tenanta z podanymi limitami")
        void shouldCreateTenantWithCustomLimits() {
            // given
            TenantResourceLimitsDto limits = new TenantResourceLimitsDto(50, 25, 10, "Europe/London");
            CreateTenantRequest request = new CreateTenantRequest("Custom Tenant", limits);
            when(tenantRepository.existsByNameIgnoreCase("Custom Tenant")).thenReturn(false);
            when(tenantRepository.save(any(Tenant.class))).thenAnswer(inv -> {
                Tenant t = inv.getArgument(0);
                t = Tenant.builder()
                        .id(UUID.randomUUID())
                        .name(t.getName())
                        .status(t.getStatus())
                        .config(t.getConfig())
                        .createdAt(t.getCreatedAt())
                        .build();
                return t;
            });

            // when
            TenantResponse response = tenantService.createTenant(request);

            // then
            assertThat(response.limits().maxAgents()).isEqualTo(50);
            assertThat(response.limits().maxQueues()).isEqualTo(25);
            assertThat(response.limits().maxCampaigns()).isEqualTo(10);
            assertThat(response.limits().timezone()).isEqualTo("Europe/London");
        }

        @Test
        @DisplayName("BE-116: nie zapisuje recording_retention_days do config (usunięte źródło prawdy)")
        void shouldNotWriteRecordingRetentionDaysToConfig() {
            // given
            CreateTenantRequest request = new CreateTenantRequest("No Recording Field Tenant", null);
            when(tenantRepository.existsByNameIgnoreCase("No Recording Field Tenant")).thenReturn(false);
            when(tenantRepository.save(any(Tenant.class))).thenAnswer(inv -> {
                Tenant t = inv.getArgument(0);
                t = Tenant.builder()
                        .id(UUID.randomUUID())
                        .name(t.getName())
                        .status(t.getStatus())
                        .config(t.getConfig())
                        .createdAt(t.getCreatedAt())
                        .build();
                return t;
            });

            // when
            TenantResponse response = tenantService.createTenant(request);

            // then – jedyne źródło prawdy dla retencji nagrań to tenant_retention_policy (RetentionPolicyService)
            assertThat(response.config()).doesNotContainKey("recording_retention_days");
            verify(retentionPolicyService).seedDefaultPolicies(response.id());
        }

        @Test
        @DisplayName("powinien rzucić BusinessValidationException gdy nazwa jest już zajęta")
        void shouldThrowExceptionWhenNameAlreadyExists() {
            // given
            CreateTenantRequest request = new CreateTenantRequest("Existing Tenant", null);
            when(tenantRepository.existsByNameIgnoreCase("Existing Tenant")).thenReturn(true);

            // when / then
            assertThatThrownBy(() -> tenantService.createTenant(request))
                    .isInstanceOf(BusinessValidationException.class)
                    .hasMessageContaining("Existing Tenant");

            verify(tenantRepository, never()).save(any());
        }
    }

    // =========================================================================
    // Pobieranie tenanta
    // =========================================================================

    @Nested
    @DisplayName("getTenant()")
    class GetTenant {

        @Test
        @DisplayName("powinien zwrócić DTO gdy tenant istnieje")
        void shouldReturnTenantResponseWhenTenantExists() {
            // given
            when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.of(activeTenant));

            // when
            TenantResponse response = tenantService.getTenant(TENANT_ID);

            // then
            assertThat(response.id()).isEqualTo(TENANT_ID);
            assertThat(response.name()).isEqualTo("Acme Corporation");
            assertThat(response.status()).isEqualTo(TenantStatus.ACTIVE);
        }

        @Test
        @DisplayName("powinien rzucić EntityNotFoundException gdy tenant nie istnieje")
        void shouldThrowEntityNotFoundExceptionWhenTenantNotFound() {
            // given
            when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.empty());

            // when / then
            assertThatThrownBy(() -> tenantService.getTenant(TENANT_ID))
                    .isInstanceOf(EntityNotFoundException.class)
                    .hasMessageContaining(TENANT_ID.toString());
        }
    }

    // =========================================================================
    // Lista tenantów
    // =========================================================================

    @Nested
    @DisplayName("listTenants()")
    class ListTenants {

        @Test
        @DisplayName("powinien zwrócić wszystkich tenantów gdy filtry są null")
        void shouldReturnAllTenantsWhenFiltersAreNull() {
            // given
            when(tenantRepository.findAllByOptionalFilters(null, null))
                    .thenReturn(List.of(activeTenant));

            // when
            List<TenantResponse> result = tenantService.listTenants(null);

            // then
            assertThat(result).hasSize(1);
            assertThat(result.get(0).name()).isEqualTo("Acme Corporation");
            verify(tenantRepository).findAllByOptionalFilters(null, null);
        }

        @Test
        @DisplayName("powinien filtrować po fragmencie nazwy (case-insensitive)")
        void shouldFilterByNameFragment() {
            // given
            TenantFilterParams filters = new TenantFilterParams("acme", null);
            when(tenantRepository.findAllByOptionalFilters("acme", null))
                    .thenReturn(List.of(activeTenant));

            // when
            List<TenantResponse> result = tenantService.listTenants(filters);

            // then
            assertThat(result).hasSize(1);
            assertThat(result.get(0).name()).isEqualTo("Acme Corporation");
            verify(tenantRepository).findAllByOptionalFilters("acme", null);
        }

        @Test
        @DisplayName("powinien filtrować po statusie")
        void shouldFilterByStatus() {
            // given
            TenantFilterParams filters = new TenantFilterParams(null, TenantStatus.ACTIVE);
            // Repozytorium przyjmuje String (nazwa enum) – serwis konwertuje przez .name()
            when(tenantRepository.findAllByOptionalFilters(null, "ACTIVE"))
                    .thenReturn(List.of(activeTenant));

            // when
            List<TenantResponse> result = tenantService.listTenants(filters);

            // then
            assertThat(result).hasSize(1);
            assertThat(result.get(0).status()).isEqualTo(TenantStatus.ACTIVE);
            verify(tenantRepository).findAllByOptionalFilters(null, "ACTIVE");
        }

        @Test
        @DisplayName("powinien filtrować jednocześnie po nazwie i statusie")
        void shouldFilterByNameAndStatus() {
            // given
            TenantFilterParams filters = new TenantFilterParams("acme", TenantStatus.ACTIVE);
            when(tenantRepository.findAllByOptionalFilters("acme", "ACTIVE"))
                    .thenReturn(List.of(activeTenant));

            // when
            List<TenantResponse> result = tenantService.listTenants(filters);

            // then
            assertThat(result).hasSize(1);
            verify(tenantRepository).findAllByOptionalFilters("acme", "ACTIVE");
        }

        @Test
        @DisplayName("powinien traktować pustą nazwę jako brak filtra")
        void shouldTreatBlankNameAsNoFilter() {
            // given – name jest pustym stringiem, powinien być traktowany jak null
            TenantFilterParams filters = new TenantFilterParams("   ", null);
            when(tenantRepository.findAllByOptionalFilters(null, null))
                    .thenReturn(List.of(activeTenant));

            // when
            List<TenantResponse> result = tenantService.listTenants(filters);

            // then
            verify(tenantRepository).findAllByOptionalFilters(null, null);
            assertThat(result).hasSize(1);
        }

        @Test
        @DisplayName("powinien zwrócić pustą listę gdy żaden tenant nie pasuje do filtrów")
        void shouldReturnEmptyListWhenNoTenantsMatchFilters() {
            // given
            TenantFilterParams filters = new TenantFilterParams("nonexistent", TenantStatus.SUSPENDED);
            when(tenantRepository.findAllByOptionalFilters("nonexistent", "SUSPENDED"))
                    .thenReturn(List.of());

            // when
            List<TenantResponse> result = tenantService.listTenants(filters);

            // then
            assertThat(result).isEmpty();
        }
    }

    // =========================================================================
    // Dezaktywacja tenanta
    // =========================================================================

    @Nested
    @DisplayName("deactivateTenant()")
    class DeactivateTenant {

        @Test
        @DisplayName("powinien dezaktywować tenanta i zablokować użytkowników jednym bulk UPDATE")
        void shouldDeactivateTenantAndDisableUsers() {
            // given
            when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.of(activeTenant));
            when(tenantRepository.save(any(Tenant.class))).thenReturn(activeTenant);
            // Bulk UPDATE: deactivateAllUsersByTenantId zwraca liczbę zablokowanych użytkowników
            when(userService.deactivateAllUsersByTenantId(TENANT_ID)).thenReturn(3);

            // when
            tenantService.deactivateTenant(TENANT_ID);

            // then – tenant zapisany jako INACTIVE, użytkownicy zablokowania jednym bulk UPDATE
            verify(tenantRepository).save(argThat(t -> t.getStatus() == TenantStatus.INACTIVE));
            verify(userService).deactivateAllUsersByTenantId(TENANT_ID);
            // BE-233: sesje WebSocket tenanta zamykane po dezaktywacji
            verify(webSocketSessionTerminator).closeTenantSessions(TENANT_ID,
                    com.contactcenter.domain.websocket.SessionCloseReason.TENANT_DEACTIVATED);
        }

        @Test
        @DisplayName("powinien pominąć dezaktywację gdy tenant jest już nieaktywny")
        void shouldSkipDeactivationWhenTenantAlreadyInactive() {
            // given
            activeTenant.setStatus(TenantStatus.INACTIVE);
            when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.of(activeTenant));

            // when
            tenantService.deactivateTenant(TENANT_ID);

            // then – nie zapisuje tenanta ani użytkowników
            verify(tenantRepository, never()).save(any());
            verify(userService, never()).deactivateAllUsersByTenantId(any());
            verify(webSocketSessionTerminator, never()).closeTenantSessions(any(), any());
        }

        @Test
        @DisplayName("powinien rzucić EntityNotFoundException gdy tenant nie istnieje")
        void shouldThrowEntityNotFoundExceptionWhenTenantNotFound() {
            // given
            when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.empty());

            // when / then
            assertThatThrownBy(() -> tenantService.deactivateTenant(TENANT_ID))
                    .isInstanceOf(EntityNotFoundException.class);
        }
    }

    // =========================================================================
    // Aktualizacja tenanta
    // =========================================================================

    @Nested
    @DisplayName("updateTenant()")
    class UpdateTenant {

        @Test
        @DisplayName("BE-233: ACTIVE->INACTIVE przez updateTenant zamyka sesje WS tenanta")
        void shouldCloseSessionsWhenTenantBecomesInactive() {
            when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.of(activeTenant));
            when(tenantRepository.save(any(Tenant.class))).thenAnswer(inv -> inv.getArgument(0));

            tenantService.updateTenant(TENANT_ID, new UpdateTenantRequest(null, TenantStatus.INACTIVE, null));

            verify(webSocketSessionTerminator).closeTenantSessions(TENANT_ID,
                    com.contactcenter.domain.websocket.SessionCloseReason.TENANT_DEACTIVATED);
        }

        @Test
        @DisplayName("BE-233: INACTIVE->INACTIVE, INACTIVE->ACTIVE i ACTIVE->ACTIVE nie zamykaja sesji")
        void shouldNotCloseSessionsWithoutActiveToInactiveTransition() {
            when(tenantRepository.save(any(Tenant.class))).thenAnswer(inv -> inv.getArgument(0));

            activeTenant.setStatus(TenantStatus.INACTIVE);
            when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.of(activeTenant));
            tenantService.updateTenant(TENANT_ID, new UpdateTenantRequest(null, TenantStatus.INACTIVE, null));
            tenantService.updateTenant(TENANT_ID, new UpdateTenantRequest(null, TenantStatus.ACTIVE, null));
            tenantService.updateTenant(TENANT_ID, new UpdateTenantRequest(null, TenantStatus.ACTIVE, null));

            verify(webSocketSessionTerminator, never()).closeTenantSessions(any(), any());
        }

        @ParameterizedTest(name = "{0} -> {1}")
        @CsvSource({"ACTIVE, SUSPENDED", "SUSPENDED, INACTIVE", "INACTIVE, SUSPENDED"})
        @DisplayName("BE-256: zmiana statusu na blokujacy uniewaznia cache bramki i zamyka sesje WS tenanta")
        void shouldCloseSessionsOnChangeToBlockingStatus(TenantStatus from, TenantStatus to) {
            activeTenant.setStatus(from);
            when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.of(activeTenant));
            when(tenantRepository.save(any(Tenant.class))).thenAnswer(inv -> inv.getArgument(0));

            tenantService.updateTenant(TENANT_ID, new UpdateTenantRequest(null, to, null));

            // the cache entry must be dropped BEFORE sessions are closed (both run after commit, in this order)
            org.mockito.InOrder order = org.mockito.Mockito.inOrder(tenantStatusGate, webSocketSessionTerminator);
            order.verify(tenantStatusGate).invalidateAroundCommit(TENANT_ID);
            order.verify(webSocketSessionTerminator).closeTenantSessions(TENANT_ID,
                    com.contactcenter.domain.websocket.SessionCloseReason.TENANT_DEACTIVATED);
        }

        @ParameterizedTest(name = "{0} -> {1}")
        @CsvSource({"SUSPENDED, SUSPENDED", "SUSPENDED, ACTIVE"})
        @DisplayName("BE-256: brak zmiany lub odwieszenie nie zamyka sesji, ale cache bramki jest uniewazniany")
        void shouldNotCloseSessionsWhenSuspensionUnchangedOrLifted(TenantStatus from, TenantStatus to) {
            activeTenant.setStatus(from);
            when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.of(activeTenant));
            when(tenantRepository.save(any(Tenant.class))).thenAnswer(inv -> inv.getArgument(0));

            tenantService.updateTenant(TENANT_ID, new UpdateTenantRequest(null, to, null));

            verify(tenantStatusGate).invalidateAroundCommit(TENANT_ID);
            verify(webSocketSessionTerminator, never()).closeTenantSessions(any(), any());
        }

        @Test
        @DisplayName("powinien zaktualizować nazwę tenanta gdy nowa nazwa jest unikalna")
        void shouldUpdateTenantNameWhenUnique() {
            // given
            UpdateTenantRequest request = new UpdateTenantRequest("New Name", null, null);
            when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.of(activeTenant));
            when(tenantRepository.existsByNameIgnoreCaseAndIdNot("New Name", TENANT_ID)).thenReturn(false);
            when(tenantRepository.save(any(Tenant.class))).thenAnswer(inv -> inv.getArgument(0));

            // when
            TenantResponse response = tenantService.updateTenant(TENANT_ID, request);

            // then
            assertThat(response.name()).isEqualTo("New Name");
        }

        @Test
        @DisplayName("powinien rzucić BusinessValidationException gdy nowa nazwa jest zajęta")
        void shouldThrowExceptionWhenNewNameAlreadyTaken() {
            // given
            UpdateTenantRequest request = new UpdateTenantRequest("Existing Name", null, null);
            when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.of(activeTenant));
            when(tenantRepository.existsByNameIgnoreCaseAndIdNot("Existing Name", TENANT_ID)).thenReturn(true);

            // when / then
            assertThatThrownBy(() -> tenantService.updateTenant(TENANT_ID, request))
                    .isInstanceOf(BusinessValidationException.class)
                    .hasMessageContaining("Existing Name");
        }

        @Test
        @DisplayName("powinien zaktualizować limity zasobów")
        void shouldUpdateResourceLimits() {
            // given
            TenantResourceLimitsDto newLimits = new TenantResourceLimitsDto(200, 100, 40, null);
            UpdateTenantRequest request = new UpdateTenantRequest(null, null, newLimits);
            when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.of(activeTenant));
            when(tenantRepository.save(any(Tenant.class))).thenAnswer(inv -> inv.getArgument(0));

            // when
            TenantResponse response = tenantService.updateTenant(TENANT_ID, request);

            // then
            assertThat(response.limits().maxAgents()).isEqualTo(200);
            assertThat(response.limits().maxQueues()).isEqualTo(100);
            assertThat(response.limits().maxCampaigns()).isEqualTo(40);
            // BE-116: recording_retention_days nie jest już częścią config JSONB tenanta
            assertThat(response.config()).doesNotContainKey("recording_retention_days");
        }
    }

    // =========================================================================
    // Konfiguracja Twilio per-tenant – izolacja cross-tenant
    // =========================================================================

    private static final UUID OTHER_TENANT_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Nested
    @DisplayName("getTenantConfig()")
    class GetTenantConfig {

        @Test
        @DisplayName("SUPER_ADMIN może odczytać konfigurację dowolnego tenanta")
        void superAdminCanReadAnyTenantConfig() {
            TenantContext.setUserRole("SUPER_ADMIN");
            TenantContext.setUserId(USER_ID);
            when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.of(activeTenant));

            TenantResponse response = tenantService.getTenantConfig(TENANT_ID);

            assertThat(response.id()).isEqualTo(TENANT_ID);
        }

        @Test
        @DisplayName("ADMIN może odczytać wyłącznie konfigurację własnego tenanta")
        void adminCanReadOwnTenantConfig() {
            TenantContext.setUserRole("ADMIN");
            TenantContext.setUserId(USER_ID);
            TenantContext.setTenantId(TENANT_ID);
            when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.of(activeTenant));

            TenantResponse response = tenantService.getTenantConfig(TENANT_ID);

            assertThat(response.id()).isEqualTo(TENANT_ID);
        }

        @Test
        @DisplayName("ADMIN nie może odczytać konfiguracji cudzego tenanta")
        void adminCannotReadOtherTenantConfig() {
            TenantContext.setUserRole("ADMIN");
            TenantContext.setUserId(USER_ID);
            TenantContext.setTenantId(TENANT_ID);

            assertThatThrownBy(() -> tenantService.getTenantConfig(OTHER_TENANT_ID))
                    .isInstanceOf(CrossTenantAccessException.class);
            verify(tenantRepository, never()).findById(any());
        }

        @Test
        @DisplayName("SUPERVISOR nie może odczytać konfiguracji cudzego tenanta")
        void supervisorCannotReadOtherTenantConfig() {
            TenantContext.setUserRole("SUPERVISOR");
            TenantContext.setUserId(USER_ID);
            TenantContext.setTenantId(TENANT_ID);

            assertThatThrownBy(() -> tenantService.getTenantConfig(OTHER_TENANT_ID))
                    .isInstanceOf(CrossTenantAccessException.class);
            verify(tenantRepository, never()).findById(any());
        }
    }

    @Nested
    @DisplayName("updateTwilioConfig()")
    class UpdateTwilioConfig {

        private final TenantTwilioConfigRequest request =
                new TenantTwilioConfigRequest("+48111000111", "https://example.com/webhook");

        @Test
        @DisplayName("SUPER_ADMIN może zaktualizować konfigurację dowolnego tenanta")
        void superAdminCanUpdateAnyTenantConfig() {
            TenantContext.setUserRole("SUPER_ADMIN");
            TenantContext.setUserId(USER_ID);
            when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.of(activeTenant));
            when(tenantRepository.save(any(Tenant.class))).thenAnswer(inv -> inv.getArgument(0));

            TenantResponse response = tenantService.updateTwilioConfig(TENANT_ID, request);

            assertThat(response.id()).isEqualTo(TENANT_ID);
            verify(tenantRepository).save(any(Tenant.class));
        }

        @Test
        @DisplayName("ADMIN nie może zaktualizować konfiguracji cudzego tenanta (regresja IDOR)")
        void adminCannotUpdateOtherTenantConfig() {
            TenantContext.setUserRole("ADMIN");
            TenantContext.setUserId(USER_ID);
            TenantContext.setTenantId(TENANT_ID);

            assertThatThrownBy(() -> tenantService.updateTwilioConfig(OTHER_TENANT_ID, request))
                    .isInstanceOf(CrossTenantAccessException.class);
            verify(tenantRepository, never()).save(any());
        }

        @Test
        @DisplayName("SUPERVISOR nie może zaktualizować konfiguracji cudzego tenanta (regresja IDOR)")
        void supervisorCannotUpdateOtherTenantConfig() {
            TenantContext.setUserRole("SUPERVISOR");
            TenantContext.setUserId(USER_ID);
            TenantContext.setTenantId(TENANT_ID);

            assertThatThrownBy(() -> tenantService.updateTwilioConfig(OTHER_TENANT_ID, request))
                    .isInstanceOf(CrossTenantAccessException.class);
            verify(tenantRepository, never()).save(any());
        }

        @Test
        @DisplayName("SUPERVISOR może zaktualizować konfigurację własnego tenanta")
        void supervisorCanUpdateOwnTenantConfig() {
            TenantContext.setUserRole("SUPERVISOR");
            TenantContext.setUserId(USER_ID);
            TenantContext.setTenantId(TENANT_ID);
            when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.of(activeTenant));
            when(tenantRepository.save(any(Tenant.class))).thenAnswer(inv -> inv.getArgument(0));

            TenantResponse response = tenantService.updateTwilioConfig(TENANT_ID, request);

            assertThat(response.id()).isEqualTo(TENANT_ID);
        }
    }

    // =========================================================================
    // Sprawdzenie dostępności nazwy
    // =========================================================================

    @Nested
    @DisplayName("isNameAvailable()")
    class IsNameAvailable {

        @Test
        @DisplayName("powinien zwrócić true gdy nazwa jest wolna")
        void shouldReturnTrueWhenNameFree() {
            when(tenantRepository.existsByNameIgnoreCase("Free Name")).thenReturn(false);
            assertThat(tenantService.isNameAvailable("Free Name")).isTrue();
        }

        @Test
        @DisplayName("powinien zwrócić false gdy nazwa jest zajęta")
        void shouldReturnFalseWhenNameTaken() {
            when(tenantRepository.existsByNameIgnoreCase("Taken Name")).thenReturn(true);
            assertThat(tenantService.isNameAvailable("Taken Name")).isFalse();
        }

        @Test
        @DisplayName("powinien zwrócić true gdy nazwa należy do tego samego tenanta (edycja)")
        void shouldReturnTrueWhenNameBelongsToSameTenant() {
            when(tenantRepository.existsByNameIgnoreCaseAndIdNot("Acme Corporation", TENANT_ID))
                    .thenReturn(false);
            assertThat(tenantService.isNameAvailable("Acme Corporation", TENANT_ID)).isTrue();
        }
    }

    // =========================================================================
    // BE-351: flaga aplikacji mobilnej (tenant.mobile_app_enabled)
    // =========================================================================

    @Nested
    @DisplayName("BE-351: flaga aplikacji mobilnej (mobileAppEnabled)")
    class MobileAppFlag {

        @BeforeEach
        void stubTenant() {
            when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.of(activeTenant));
            when(tenantRepository.save(any(Tenant.class))).thenAnswer(inv -> inv.getArgument(0));
        }

        private void callerIs(String role) {
            TenantContext.setUserRole(role);
            TenantContext.setUserId(USER_ID);
        }

        @Test
        @DisplayName("BE-357: czas dzwonienia - domyslnie 30 s, widoczny w odpowiedzi")
        void ringTimeoutDefaultsTo30() {
            assertThat(Tenant.builder().name("x").build().getMobileRingTimeoutSeconds()).isEqualTo(30);
            assertThat(TenantResponse.from(activeTenant).mobileRingTimeoutSeconds()).isEqualTo(30);
        }

        @Test
        @DisplayName("BE-357: SUPER_ADMIN zmienia czas dzwonienia dowolnego tenanta; ta sama wartosc = bez zapisu")
        void superAdminChangesRingTimeout() {
            callerIs("SUPER_ADMIN");

            TenantResponse response = tenantService.updateMobileRingTimeout(TENANT_ID, 45);
            assertThat(response.mobileRingTimeoutSeconds()).isEqualTo(45);
            assertThat(activeTenant.getMobileRingTimeoutSeconds()).isEqualTo(45);

            tenantService.updateMobileRingTimeout(TENANT_ID, 45);
            verify(tenantRepository, org.mockito.Mockito.times(1)).save(any(Tenant.class));
        }

        @Test
        @DisplayName("BE-357: ADMIN zmienia czas dzwonienia WLASNEGO tenanta")
        void adminChangesOwnTenantRingTimeout() {
            callerIs("ADMIN");
            TenantContext.setTenantId(TENANT_ID);

            assertThat(tenantService.updateMobileRingTimeout(TENANT_ID, 20).mobileRingTimeoutSeconds())
                    .isEqualTo(20);
            assertThat(activeTenant.getMobileRingTimeoutSeconds()).isEqualTo(20);
        }

        @org.junit.jupiter.params.ParameterizedTest
        @org.junit.jupiter.params.provider.ValueSource(strings = {"ADMIN", "SUPERVISOR", "AGENT"})
        @DisplayName("BE-357: rola tenanta A nie zmieni tenanta B: CrossTenantAccessException, bez zapisu")
        void adminCannotChangeAnotherTenant(String role) {
            callerIs(role);
            TenantContext.setTenantId(UUID.randomUUID());

            assertThatThrownBy(() -> tenantService.updateMobileRingTimeout(TENANT_ID, 20))
                    .isInstanceOf(com.contactcenter.domain.exception.CrossTenantAccessException.class);
            assertThat(activeTenant.getMobileRingTimeoutSeconds()).isEqualTo(30);
            verify(tenantRepository, org.mockito.Mockito.never()).save(any(Tenant.class));
        }

        @Test
        @DisplayName("BE-357: ADMIN nadal nie zmieni flagi aplikacji mobilnej przez updateTenant")
        void adminStillCannotChangeMobileAppFlag() {
            callerIs("ADMIN");
            TenantContext.setTenantId(TENANT_ID);

            assertThatThrownBy(() -> tenantService.updateTenant(TENANT_ID,
                    new UpdateTenantRequest(null, null, null, null, true)))
                    .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        }

        @org.junit.jupiter.params.ParameterizedTest
        @org.junit.jupiter.params.provider.ValueSource(ints = {-5, 0, 9, 61, 500})
        @DisplayName("BE-357: obrona w serwisie: poza 10-60 -> BusinessValidationException, bez zapisu")
        void serviceRejectsOutOfRange(int seconds) {
            callerIs("SUPER_ADMIN");

            assertThatThrownBy(() -> tenantService.updateMobileRingTimeout(TENANT_ID, seconds))
                    .isInstanceOf(com.contactcenter.domain.exception.BusinessValidationException.class);
            assertThat(activeTenant.getMobileRingTimeoutSeconds()).isEqualTo(30);
            verify(tenantRepository, org.mockito.Mockito.never()).save(any(Tenant.class));
        }

        @Test
        @DisplayName("BE-358: limit ciszy - domyslnie 480 min, widoczny w odpowiedzi")
        void presenceMaxSilenceDefaultsTo480() {
            assertThat(Tenant.builder().name("x").build().getMobilePresenceMaxSilenceMinutes()).isEqualTo(480);
            assertThat(TenantResponse.from(activeTenant).mobilePresenceMaxSilenceMinutes()).isEqualTo(480);
        }

        @Test
        @DisplayName("BE-358: SUPER_ADMIN zmienia limit ciszy dowolnego tenanta; ta sama wartosc = bez zapisu")
        void superAdminChangesPresenceMaxSilence() {
            callerIs("SUPER_ADMIN");

            assertThat(tenantService.updateMobilePresenceMaxSilence(TENANT_ID, 60).mobilePresenceMaxSilenceMinutes())
                    .isEqualTo(60);
            assertThat(activeTenant.getMobilePresenceMaxSilenceMinutes()).isEqualTo(60);

            tenantService.updateMobilePresenceMaxSilence(TENANT_ID, 60);
            verify(tenantRepository, org.mockito.Mockito.times(1)).save(any(Tenant.class));
        }

        @Test
        @DisplayName("BE-358: ADMIN zmienia limit ciszy WLASNEGO tenanta, granice 15 i 1440 dozwolone")
        void adminChangesOwnTenantPresenceMaxSilence() {
            callerIs("ADMIN");
            TenantContext.setTenantId(TENANT_ID);

            tenantService.updateMobilePresenceMaxSilence(TENANT_ID, 15);
            assertThat(activeTenant.getMobilePresenceMaxSilenceMinutes()).isEqualTo(15);
            tenantService.updateMobilePresenceMaxSilence(TENANT_ID, 1440);
            assertThat(activeTenant.getMobilePresenceMaxSilenceMinutes()).isEqualTo(1440);
        }

        @org.junit.jupiter.params.ParameterizedTest
        @org.junit.jupiter.params.provider.ValueSource(strings = {"ADMIN", "SUPERVISOR", "AGENT"})
        @DisplayName("BE-358: rola tenanta A nie zmieni limitu tenanta B: CrossTenantAccessException, bez zapisu")
        void otherTenantCannotChangePresenceMaxSilence(String role) {
            callerIs(role);
            TenantContext.setTenantId(UUID.randomUUID());

            assertThatThrownBy(() -> tenantService.updateMobilePresenceMaxSilence(TENANT_ID, 60))
                    .isInstanceOf(com.contactcenter.domain.exception.CrossTenantAccessException.class);
            assertThat(activeTenant.getMobilePresenceMaxSilenceMinutes()).isEqualTo(480);
            verify(tenantRepository, org.mockito.Mockito.never()).save(any(Tenant.class));
        }

        @org.junit.jupiter.params.ParameterizedTest
        @org.junit.jupiter.params.provider.ValueSource(ints = {-1, 0, 14, 1441, 100000})
        @DisplayName("BE-358: obrona w serwisie: poza 15-1440 -> BusinessValidationException, bez zapisu")
        void serviceRejectsPresenceMaxSilenceOutOfRange(int minutes) {
            callerIs("SUPER_ADMIN");

            assertThatThrownBy(() -> tenantService.updateMobilePresenceMaxSilence(TENANT_ID, minutes))
                    .isInstanceOf(com.contactcenter.domain.exception.BusinessValidationException.class);
            assertThat(activeTenant.getMobilePresenceMaxSilenceMinutes()).isEqualTo(480);
            verify(tenantRepository, org.mockito.Mockito.never()).save(any(Tenant.class));
        }

        @Test
        @DisplayName("BE-359: czas ACW agenta mobilnego - domyslnie 30 s, widoczny w odpowiedzi")
        void afterContactSecondsDefaultsTo30() {
            assertThat(Tenant.builder().name("x").build().getMobileAfterContactSeconds()).isEqualTo(30);
            assertThat(TenantResponse.from(activeTenant).mobileAfterContactSeconds()).isEqualTo(30);
        }

        @Test
        @DisplayName("BE-359: SUPER_ADMIN zmienia czas ACW dowolnego tenanta; ta sama wartosc = bez zapisu")
        void superAdminChangesAfterContactSeconds() {
            callerIs("SUPER_ADMIN");

            assertThat(tenantService.updateMobileAfterContactSeconds(TENANT_ID, 90).mobileAfterContactSeconds())
                    .isEqualTo(90);
            assertThat(activeTenant.getMobileAfterContactSeconds()).isEqualTo(90);

            tenantService.updateMobileAfterContactSeconds(TENANT_ID, 90);
            verify(tenantRepository, org.mockito.Mockito.times(1)).save(any(Tenant.class));
        }

        @Test
        @DisplayName("BE-359: ADMIN zmienia czas ACW WLASNEGO tenanta, granice 0 i 600 dozwolone")
        void adminChangesOwnTenantAfterContactSeconds() {
            callerIs("ADMIN");
            TenantContext.setTenantId(TENANT_ID);

            tenantService.updateMobileAfterContactSeconds(TENANT_ID, 0);
            assertThat(activeTenant.getMobileAfterContactSeconds()).isZero();
            tenantService.updateMobileAfterContactSeconds(TENANT_ID, 600);
            assertThat(activeTenant.getMobileAfterContactSeconds()).isEqualTo(600);
        }

        @org.junit.jupiter.params.ParameterizedTest
        @org.junit.jupiter.params.provider.ValueSource(strings = {"ADMIN", "SUPERVISOR", "AGENT"})
        @DisplayName("BE-359: rola tenanta A nie zmieni czasu ACW tenanta B: CrossTenantAccessException, bez zapisu")
        void otherTenantCannotChangeAfterContactSeconds(String role) {
            callerIs(role);
            TenantContext.setTenantId(UUID.randomUUID());

            assertThatThrownBy(() -> tenantService.updateMobileAfterContactSeconds(TENANT_ID, 90))
                    .isInstanceOf(com.contactcenter.domain.exception.CrossTenantAccessException.class);
            assertThat(activeTenant.getMobileAfterContactSeconds()).isEqualTo(30);
            verify(tenantRepository, org.mockito.Mockito.never()).save(any(Tenant.class));
        }

        @org.junit.jupiter.params.ParameterizedTest
        @org.junit.jupiter.params.provider.ValueSource(ints = {-1, 601, 100000})
        @DisplayName("BE-359: obrona w serwisie: poza 0-600 -> BusinessValidationException, bez zapisu")
        void serviceRejectsAfterContactSecondsOutOfRange(int seconds) {
            callerIs("SUPER_ADMIN");

            assertThatThrownBy(() -> tenantService.updateMobileAfterContactSeconds(TENANT_ID, seconds))
                    .isInstanceOf(com.contactcenter.domain.exception.BusinessValidationException.class);
            assertThat(activeTenant.getMobileAfterContactSeconds()).isEqualTo(30);
            verify(tenantRepository, org.mockito.Mockito.never()).save(any(Tenant.class));
        }

        @Test
        @DisplayName("domyslnie wylaczona; odczyt tenanta zwraca pole")
        void defaultIsFalseAndReadable() {
            assertThat(Tenant.builder().name("x").build().isMobileAppEnabled()).isFalse();
            assertThat(TenantResponse.from(activeTenant).mobileAppEnabled()).isFalse();
        }

        @Test
        @DisplayName("SUPER_ADMIN wlacza: zapis, odpowiedz, audyt TENANT_MOBILE_APP_CHANGED ze stara i nowa wartoscia")
        void superAdminEnables() {
            callerIs("SUPER_ADMIN");

            TenantResponse response = tenantService.updateTenant(TENANT_ID,
                    new UpdateTenantRequest(null, null, null, null, true));

            assertThat(response.mobileAppEnabled()).isTrue();
            assertThat(activeTenant.isMobileAppEnabled()).isTrue();
            org.mockito.ArgumentCaptor<com.contactcenter.domain.audit.AuditLogEvent> audit =
                    org.mockito.ArgumentCaptor.forClass(com.contactcenter.domain.audit.AuditLogEvent.class);
            verify(auditLogService).publishAuditEvent(audit.capture());
            assertThat(audit.getValue().action()).isEqualTo("TENANT_MOBILE_APP_CHANGED");
            assertThat(audit.getValue().entityId()).isEqualTo(TENANT_ID);
            assertThat(audit.getValue().oldValue()).isEqualTo("{\"mobileAppEnabled\":false}");
            assertThat(audit.getValue().newValue()).isEqualTo("{\"mobileAppEnabled\":true}");
        }

        @Test
        @DisplayName("ta sama wartosc = brak audytu; null = bez zmiany")
        void sameValueAndNullAreNoOps() {
            activeTenant.setMobileAppEnabled(true);
            callerIs("SUPER_ADMIN");

            tenantService.updateTenant(TENANT_ID, new UpdateTenantRequest(null, null, null, null, true));
            tenantService.updateTenant(TENANT_ID, new UpdateTenantRequest(null, null, null, null, null));

            assertThat(activeTenant.isMobileAppEnabled()).isTrue();
            verifyNoInteractions(auditLogService);
        }

        @Test
        @DisplayName("BE-350: true -> false unieważnia urządzenia tenanta (bez aktywnej transakcji: od razu)")
        void disablingRevokesDevices() {
            activeTenant.setMobileAppEnabled(true);
            callerIs("SUPER_ADMIN");

            TenantResponse response = tenantService.updateTenant(TENANT_ID,
                    new UpdateTenantRequest(null, null, null, null, false));

            assertThat(response.mobileAppEnabled()).isFalse();
            verify(mobileDeviceRevoker).revokeDevicesOfTenantMobileAppDisabled(TENANT_ID);
        }

        @Test
        @DisplayName("BE-350: błąd rewokatora nie przerywa aktualizacji (ważność wynika z flagi tenanta)")
        void revokerFailureDoesNotFailTheUpdate() {
            activeTenant.setMobileAppEnabled(true);
            callerIs("SUPER_ADMIN");
            org.mockito.Mockito.doThrow(new IllegalStateException("pool exhausted"))
                    .when(mobileDeviceRevoker).revokeDevicesOfTenantMobileAppDisabled(TENANT_ID);

            TenantResponse response = tenantService.updateTenant(TENANT_ID,
                    new UpdateTenantRequest(null, null, null, null, false));

            assertThat(response.mobileAppEnabled()).isFalse();
            assertThat(meters.get("mobile.device.revoke.hook.failed").tag("scope", "tenant_app_disabled")
                    .counter().count()).isEqualTo(1.0);
        }

        @Test
        @DisplayName("BE-350 M1: false -> true unieważnia wcześniej aktywne urządzenia PRZED zapisem flagi")
        void enablingRevokesLeftoverDevicesBeforeFlagIsSaved() {
            callerIs("SUPER_ADMIN");
            org.mockito.InOrder order = org.mockito.Mockito.inOrder(mobileDeviceRevoker, tenantRepository);
            when(mobileDeviceRevoker.revokeDevicesOfTenantMobileAppDisabled(TENANT_ID)).thenAnswer(inv -> {
                assertThat(activeTenant.isMobileAppEnabled()).as("flag still off during revoke").isFalse();
                return 2;
            });

            tenantService.updateTenant(TENANT_ID, new UpdateTenantRequest(null, null, null, null, true));

            order.verify(mobileDeviceRevoker).revokeDevicesOfTenantMobileAppDisabled(TENANT_ID);
            order.verify(tenantRepository).save(any(Tenant.class));
            assertThat(activeTenant.isMobileAppEnabled()).isTrue();
        }

        @Test
        @DisplayName("BE-350 M1: błąd unieważnienia przy włączaniu przerywa PATCH, flaga bez zmiany")
        void enablingFailsWhenRevokeFails() {
            callerIs("SUPER_ADMIN");
            org.mockito.Mockito.doThrow(new IllegalStateException("db down"))
                    .when(mobileDeviceRevoker).revokeDevicesOfTenantMobileAppDisabled(TENANT_ID);

            assertThatThrownBy(() -> tenantService.updateTenant(TENANT_ID,
                    new UpdateTenantRequest(null, null, null, null, true)))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(activeTenant.isMobileAppEnabled()).isFalse();
            verify(tenantRepository, org.mockito.Mockito.never()).save(any(Tenant.class));
        }

        @Test
        @DisplayName("BE-350: semantyka po commicie - rollback = brak unieważnienia, commit = unieważnienie")
        void afterCommitSemantics() {
            activeTenant.setMobileAppEnabled(true);
            callerIs("SUPER_ADMIN");
            org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
            try {
                tenantService.updateTenant(TENANT_ID, new UpdateTenantRequest(null, null, null, null, false));
                verifyNoInteractions(mobileDeviceRevoker);
                // rollback: synchronizacje dostają tylko afterCompletion(ROLLED_BACK), nie afterCommit
                org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()
                        .forEach(sync -> sync.afterCompletion(
                                org.springframework.transaction.support.TransactionSynchronization.STATUS_ROLLED_BACK));
                verifyNoInteractions(mobileDeviceRevoker);

                org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()
                        .forEach(org.springframework.transaction.support.TransactionSynchronization::afterCommit);
                verify(mobileDeviceRevoker).revokeDevicesOfTenantMobileAppDisabled(TENANT_ID);
            } finally {
                org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
            }
        }

        @Test
        @DisplayName("BE-350: false -> false i true -> true nie unieważniają urządzeń")
        void otherTransitionsDoNotRevoke() {
            callerIs("SUPER_ADMIN");
            tenantService.updateTenant(TENANT_ID, new UpdateTenantRequest(null, null, null, null, false)); // f->f
            activeTenant.setMobileAppEnabled(true);
            tenantService.updateTenant(TENANT_ID, new UpdateTenantRequest(null, null, null, null, true));  // t->t

            org.mockito.Mockito.verifyNoInteractions(mobileDeviceRevoker);
        }

        @Test
        @DisplayName("ADMIN / SUPERVISOR / brak roli: AccessDenied, flaga bez zmiany, brak audytu")
        void otherRolesDenied() {
            for (String role : new String[]{"ADMIN", "SUPERVISOR", "AGENT", null}) {
                TenantContext.clear();
                if (role != null) {
                    callerIs(role);
                }
                assertThatThrownBy(() -> tenantService.updateTenant(TENANT_ID,
                        new UpdateTenantRequest(null, null, null, null, true)))
                        .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
            }
            assertThat(activeTenant.isMobileAppEnabled()).isFalse();
            verifyNoInteractions(auditLogService);
        }
    }

    // =========================================================================
    // BE-320: uprawnienie platformy "agenci AI" (tenant.ai_agents_enabled)
    // =========================================================================

    @Nested
    @DisplayName("BE-320: uprawnienie 'agenci AI'")
    class AiAgentsPermission {

        @BeforeEach
        void stubTenant() {
            when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.of(activeTenant));
            when(tenantRepository.save(any(Tenant.class))).thenAnswer(inv -> inv.getArgument(0));
        }

        private void callerIs(String role) {
            TenantContext.setUserRole(role);
            TenantContext.setUserId(USER_ID);
        }

        @Test
        @DisplayName("nowy tenant (Tenant.builder) ma uprawnienie wyłączone")
        void defaultIsFalse() {
            assertThat(Tenant.builder().name("x").build().isAiAgentsEnabled()).isFalse();
            assertThat(new Tenant().isAiAgentsEnabled()).isFalse();
        }

        @Test
        @DisplayName("SUPER_ADMIN włącza: zapis, audyt TENANT_AI_AGENTS_CHANGED ze starą i nową wartością, zdarzenie invalidacji")
        void superAdminEnables() {
            callerIs("SUPER_ADMIN");

            TenantResponse response = tenantService.updateTenant(TENANT_ID,
                    new UpdateTenantRequest(null, null, null, true));

            assertThat(response.aiAgentsEnabled()).isTrue();
            assertThat(activeTenant.isAiAgentsEnabled()).isTrue();

            org.mockito.ArgumentCaptor<com.contactcenter.domain.audit.AuditLogEvent> audit =
                    org.mockito.ArgumentCaptor.forClass(com.contactcenter.domain.audit.AuditLogEvent.class);
            verify(auditLogService).publishAuditEvent(audit.capture());
            assertThat(audit.getValue().action()).isEqualTo("TENANT_AI_AGENTS_CHANGED");
            assertThat(audit.getValue().entityType()).isEqualTo("TENANT");
            assertThat(audit.getValue().entityId()).isEqualTo(TENANT_ID);
            assertThat(audit.getValue().userId()).isEqualTo(USER_ID);
            assertThat(audit.getValue().oldValue()).isEqualTo("{\"aiAgentsEnabled\":false}");
            assertThat(audit.getValue().newValue()).isEqualTo("{\"aiAgentsEnabled\":true}");
            verify(eventPublisher).publishEvent(
                    new com.contactcenter.domain.voicebot.VoicebotConfigChangedEvent(TENANT_ID));
        }

        @Test
        @DisplayName("SUPER_ADMIN wyłącza: stara=true, nowa=false")
        void superAdminDisables() {
            activeTenant.setAiAgentsEnabled(true);
            callerIs("SUPER_ADMIN");

            tenantService.updateTenant(TENANT_ID, new UpdateTenantRequest(null, null, null, false));

            org.mockito.ArgumentCaptor<com.contactcenter.domain.audit.AuditLogEvent> audit =
                    org.mockito.ArgumentCaptor.forClass(com.contactcenter.domain.audit.AuditLogEvent.class);
            verify(auditLogService).publishAuditEvent(audit.capture());
            assertThat(audit.getValue().oldValue()).isEqualTo("{\"aiAgentsEnabled\":true}");
            assertThat(audit.getValue().newValue()).isEqualTo("{\"aiAgentsEnabled\":false}");
            assertThat(activeTenant.isAiAgentsEnabled()).isFalse();
        }

        @Test
        @DisplayName("ta sama wartość = brak audytu i brak zdarzenia (idempotentne)")
        void sameValueIsNoOp() {
            callerIs("SUPER_ADMIN");

            tenantService.updateTenant(TENANT_ID, new UpdateTenantRequest(null, null, null, false));

            verifyNoInteractions(auditLogService, eventPublisher);
        }

        @Test
        @DisplayName("pole pominięte (null) nie zmienia uprawnienia i nie wymaga roli SUPER_ADMIN")
        void nullFieldLeavesPermissionUntouched() {
            activeTenant.setAiAgentsEnabled(true);
            callerIs("ADMIN");

            TenantResponse response = tenantService.updateTenant(TENANT_ID,
                    new UpdateTenantRequest("Renamed", null, null, null));

            assertThat(response.aiAgentsEnabled()).isTrue();
            verifyNoInteractions(auditLogService, eventPublisher);
        }

        @Test
        @DisplayName("ADMIN/SUPERVISOR/brak roli: AccessDenied, tenant i audyt nietknięte (druga warstwa za @PreAuthorize)")
        void nonSuperAdminIsDenied() {
            for (String role : new String[]{"ADMIN", "SUPERVISOR", "AGENT", null}) {
                TenantContext.clear();
                if (role != null) {
                    callerIs(role);
                }
                assertThatThrownBy(() -> tenantService.updateTenant(TENANT_ID,
                        new UpdateTenantRequest(null, null, null, true)))
                        .as("rola %s", role)
                        .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
            }
            assertThat(activeTenant.isAiAgentsEnabled()).isFalse();
            verify(tenantRepository, never()).save(any());
            verifyNoInteractions(auditLogService, eventPublisher);
        }

        @Test
        @DisplayName("błąd publikacji audytu nie przerywa zmiany, zdarzenie invalidacji i tak idzie")
        void auditFailureDoesNotBreakChange() {
            callerIs("SUPER_ADMIN");
            doThrow(new IllegalStateException("rabbit down")).when(auditLogService).publishAuditEvent(any());

            TenantResponse response = tenantService.updateTenant(TENANT_ID,
                    new UpdateTenantRequest(null, null, null, true));

            assertThat(response.aiAgentsEnabled()).isTrue();
            verify(eventPublisher).publishEvent(
                    new com.contactcenter.domain.voicebot.VoicebotConfigChangedEvent(TENANT_ID));
        }

        @Test
        @DisplayName("updateTwilioConfig (ADMIN/SUPERVISOR) nie dotyka uprawnienia i nie audytuje jego zmiany")
        void twilioConfigPathDoesNotTouchPermission() {
            activeTenant.setAiAgentsEnabled(true);
            callerIs("ADMIN");
            TenantContext.setTenantId(TENANT_ID);

            tenantService.updateTwilioConfig(TENANT_ID, new TenantTwilioConfigRequest("+48111000111", null));

            assertThat(activeTenant.isAiAgentsEnabled()).isTrue();
            assertThat(activeTenant.getConfig()).doesNotContainKey("ai_agents_enabled");
            verifyNoInteractions(auditLogService, eventPublisher);
        }

        @Test
        @DisplayName("updateTenantConfig(Map) (ścieżka wewnętrzna) nie zmienia kolumny uprawnienia")
        void internalConfigUpdateDoesNotTouchPermission() {
            activeTenant.setAiAgentsEnabled(true);

            tenantService.updateTenantConfig(TENANT_ID, Map.of("ai_agents_enabled", false), Set.of());

            assertThat(activeTenant.isAiAgentsEnabled()).isTrue();
        }

        @Test
        @DisplayName("createTenant: bez jawnego pola = false, bez audytu")
        void createDefaultsToFalse() {
            when(tenantRepository.existsByNameIgnoreCase(any())).thenReturn(false);
            when(tenantRepository.save(any(Tenant.class))).thenAnswer(inv -> {
                Tenant t = inv.getArgument(0);
                t.setId(UUID.randomUUID());
                return t;
            });

            TenantResponse response = tenantService.createTenant(new CreateTenantRequest("Plain", null));

            assertThat(response.aiAgentsEnabled()).isFalse();
            verifyNoInteractions(auditLogService, eventPublisher);
        }

        @Test
        @DisplayName("createTenant z jawnym true: nadane i audytowane (false -> true)")
        void createWithExplicitTrue() {
            callerIs("SUPER_ADMIN");
            when(tenantRepository.existsByNameIgnoreCase(any())).thenReturn(false);
            when(tenantRepository.save(any(Tenant.class))).thenAnswer(inv -> {
                Tenant t = inv.getArgument(0);
                t.setId(UUID.randomUUID());
                return t;
            });

            TenantResponse response = tenantService.createTenant(new CreateTenantRequest("AI", null, true));

            assertThat(response.aiAgentsEnabled()).isTrue();
            org.mockito.ArgumentCaptor<com.contactcenter.domain.audit.AuditLogEvent> audit =
                    org.mockito.ArgumentCaptor.forClass(com.contactcenter.domain.audit.AuditLogEvent.class);
            verify(auditLogService).publishAuditEvent(audit.capture());
            assertThat(audit.getValue().entityId()).isEqualTo(response.id());
            assertThat(audit.getValue().oldValue()).isEqualTo("{\"aiAgentsEnabled\":false}");
            assertThat(audit.getValue().newValue()).isEqualTo("{\"aiAgentsEnabled\":true}");
        }

        @Test
        @DisplayName("M1: createTenant z aiAgentsEnabled=true bez roli SUPER_ADMIN (ADMIN/SUPERVISOR/AGENT/brak) = AccessDenied, nic nie zapisane")
        void createWithTrueDeniedForNonSuperAdmin() {
            when(tenantRepository.existsByNameIgnoreCase(any())).thenReturn(false);
            for (String role : new String[]{"ADMIN", "SUPERVISOR", "AGENT", null}) {
                TenantContext.clear();
                if (role != null) {
                    callerIs(role);
                }
                assertThatThrownBy(() -> tenantService.createTenant(new CreateTenantRequest("Evil", null, true)))
                        .as("rola %s", role)
                        .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
            }
            verify(tenantRepository, never()).save(any());
            verifyNoInteractions(auditLogService, eventPublisher);
        }

        @Test
        @DisplayName("M1: createTenant z aiAgentsEnabled=false/null nie wymaga roli SUPER_ADMIN w serwisie")
        void createWithoutGrantNeedsNoRole() {
            when(tenantRepository.existsByNameIgnoreCase(any())).thenReturn(false);
            when(tenantRepository.save(any(Tenant.class))).thenAnswer(inv -> {
                Tenant t = inv.getArgument(0);
                t.setId(UUID.randomUUID());
                return t;
            });
            callerIs("ADMIN");

            assertThat(tenantService.createTenant(new CreateTenantRequest("Fine", null, false)).aiAgentsEnabled()).isFalse();
        }

        @Test
        @DisplayName("M2: w transakcji audyt idzie dopiero po COMMIT; zdarzenie invalidacji też tylko jako zdarzenie springowe")
        void auditPublishedOnlyAfterCommit() {
            callerIs("SUPER_ADMIN");
            org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
            try {
                tenantService.updateTenant(TENANT_ID, new UpdateTenantRequest(null, null, null, true));

                verifyNoInteractions(auditLogService);
                for (var sync : org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()) {
                    sync.afterCommit();
                }
                org.mockito.ArgumentCaptor<com.contactcenter.domain.audit.AuditLogEvent> audit =
                        org.mockito.ArgumentCaptor.forClass(com.contactcenter.domain.audit.AuditLogEvent.class);
                verify(auditLogService).publishAuditEvent(audit.capture());
                assertThat(audit.getValue().action()).isEqualTo("TENANT_AI_AGENTS_CHANGED");
                assertThat(audit.getValue().userId()).isEqualTo(USER_ID);
            } finally {
                org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
            }
        }

        @Test
        @DisplayName("M2: rollback (afterCommit nie wywołane) = brak wpisu audytu o zmianie, która nie nastąpiła")
        void rollbackLeavesNoAuditEntry() {
            callerIs("SUPER_ADMIN");
            org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
            try {
                tenantService.updateTenant(TENANT_ID, new UpdateTenantRequest(null, null, null, true));
                for (var sync : org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()) {
                    sync.afterCompletion(org.springframework.transaction.support.TransactionSynchronization.STATUS_ROLLED_BACK);
                }
            } finally {
                org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
            }

            verifyNoInteractions(auditLogService);
        }

        @Test
        @DisplayName("M2: createTenant z true i późniejszy błąd (seed retencji) + rollback = brak audytu nieistniejącego tenanta")
        void createRollbackLeavesNoAudit() {
            callerIs("SUPER_ADMIN");
            when(tenantRepository.existsByNameIgnoreCase(any())).thenReturn(false);
            when(tenantRepository.save(any(Tenant.class))).thenAnswer(inv -> {
                Tenant t = inv.getArgument(0);
                t.setId(UUID.randomUUID());
                return t;
            });
            org.mockito.Mockito.doThrow(new IllegalStateException("seed failed")).when(retentionPolicyService)
                    .seedDefaultPolicies(any());
            org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
            try {
                assertThatThrownBy(() -> tenantService.createTenant(new CreateTenantRequest("Doomed", null, true)))
                        .isInstanceOf(IllegalStateException.class);
                for (var sync : org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()) {
                    sync.afterCompletion(org.springframework.transaction.support.TransactionSynchronization.STATUS_ROLLED_BACK);
                }
            } finally {
                org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
            }

            verifyNoInteractions(auditLogService);
        }

        @Test
        @DisplayName("isAiAgentsEnabled: true tylko dla istniejącego tenanta z uprawnieniem; nieznany/null = false")
        void isAiAgentsEnabledReadsColumn() {
            UUID unknown = UUID.randomUUID();
            when(tenantRepository.findAiAgentsEnabledById(TENANT_ID)).thenReturn(Optional.of(true));
            when(tenantRepository.findAiAgentsEnabledById(unknown)).thenReturn(Optional.empty());

            assertThat(tenantService.isAiAgentsEnabled(TENANT_ID)).isTrue();
            assertThat(tenantService.isAiAgentsEnabled(unknown)).isFalse();
            assertThat(tenantService.isAiAgentsEnabled(null)).isFalse();
        }
    }
}
