package com.contactcenter.api.telephony;

import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.queue.Queue;
import com.contactcenter.domain.queue.QueueService;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.api.contact.dto.ActiveContactResponse;
import com.contactcenter.api.telephony.dto.AgentKpiResponse;
import com.contactcenter.security.JwtAuthFilter;
import com.contactcenter.security.JwtParser;
import com.contactcenter.security.JwtParser.JwtClaims;
import com.contactcenter.security.PasswordEncoderConfig;
import com.contactcenter.security.SecurityConfig;
import com.contactcenter.security.TenantContext;
import com.contactcenter.security.TenantFilter;
import com.contactcenter.security.TokenBlacklistService;
import com.contactcenter.security.UserDetailsServiceImpl;
import io.swagger.v3.oas.annotations.Operation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.test.web.servlet.MockMvc;

import java.lang.reflect.Method;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Testy {@link AgentSelfController} ({@code /api/agent/me/**}) przez MockMvc z PRAWDZIWYM
 * łańcuchem bezpieczeństwa ({@link SecurityConfig}, {@link JwtAuthFilter}, {@link TenantFilter}).
 *
 * <p>Wzorzec: ten sam co {@code PluginUiSdkStaticAssetTest} (lokalny {@code @SpringBootConfiguration},
 * bez {@code @EnableJpaRepositories}); {@link JwtParser}, blacklista i serwisy domenowe są mockowane.
 * Parser JWT zwraca claims przypisane do tokenu, a {@code UserDetailsServiceImpl} - użytkownika
 * z rolą z tych claims, więc {@code @PreAuthorize} i {@code TenantContext} są realnie uruchamiane.
 *
 * <p>Pokrycie: happy path, 204 przy braku kontaktu, role (AGENT/SUPERVISOR/ADMIN tak, SUPER_ADMIN nie),
 * 401 bez tokenu / z niepoprawnym tokenem, agentId i tenantId z JWT (nigdy z parametrów żądania),
 * izolacja tenantów, czyszczenie TenantContext po żądaniu.
 */
@WebMvcTest(controllers = AgentSelfController.class)
@Import({AgentSelfController.class, SecurityConfig.class, PasswordEncoderConfig.class, JwtAuthFilter.class, TenantFilter.class,
        UserDetailsServiceImpl.class, com.contactcenter.api.GlobalExceptionHandler.class,
        com.contactcenter.security.UnauthorizedEntryPoint.class})
@DisplayName("AgentSelfController - GET /api/agent/me/**")
class AgentSelfControllerTest {

    /** Minimalna klasa rozruchowa - bez {@code @EnableJpaRepositories}/{@code @EntityScan}. */
    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class MinimalBootConfig {
    }

    private static final String ASSIGNED = "/api/agent/me/assigned-contact";
    private static final String KPI = "/api/agent/me/kpi";
    private static final String ACTIVE = "/api/agent/me/active-contacts";

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_TENANT_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID AGENT_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID OTHER_AGENT_ID = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean private com.contactcenter.security.UnauthorizedMetrics unauthorizedMetrics;
    @MockitoBean private JwtParser jwtParser;
    @MockitoBean private TokenBlacklistService tokenBlacklistService;
    @MockitoBean private com.contactcenter.security.TokenRevocationService tokenRevocationService;
    @MockitoBean private com.contactcenter.domain.tenant.TenantStatusGate tenantStatusGate;
    @MockitoBean private UserService userService;
    @MockitoBean private UserDetailsServiceImpl userDetailsService;
    @MockitoBean private ContactService contactService;
    @MockitoBean private QueueService queueService;
    @MockitoBean private com.contactcenter.domain.telephony.AgentAnswerClaims answerClaims;

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    /** Rejestruje token "jwt-{role}" jako prawidłowy dla podanego użytkownika i roli; zwraca nagłówek. */
    private String bearerFor(String role, UUID tenantId, UUID userId) {
        String token = "jwt-" + role + "-" + userId;
        when(jwtParser.parse(token)).thenReturn(
                new JwtClaims(tenantId, userId, role, "user@example.com", Instant.now().plusSeconds(600)));
        when(tokenBlacklistService.isBlacklisted(token)).thenReturn(false);
        when(userDetailsService.loadUserByUsername(anyString())).thenReturn(
                new User("user@example.com", "x", List.of(new SimpleGrantedAuthority("ROLE_" + role))));
        return "Bearer " + token;
    }

    private Contact assignedContact(UUID queueId, UUID customerId) {
        return Contact.builder()
                .contactId(UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc"))
                .tenantId(TENANT_ID)
                .agentId(AGENT_ID)
                .queueId(queueId)
                .customerId(customerId)
                .channel("PHONE")
                .status("ASSIGNED")
                .remoteAddress("+48501234567")
                .build();
    }

    /** Row shape of findAgentKpiToday after BE-158: [contacts_count, avg_handle_time, sla_percent]. */
    private static Object[] kpiRow(Object count, Object aht, Object sla) {
        return new Object[]{count, aht, sla};
    }


    // =========================================================================
    // GET /api/agent/me/assigned-contact
    // =========================================================================

    @Nested
    @DisplayName("GET /assigned-contact")
    class AssignedContact {

        @Test
        @DisplayName("200 z danymi kontaktu ASSIGNED, nazwą kolejki i customerId")
        void should_return200WithContact_when_agentHasAssignedContact() throws Exception {
            UUID queueId = UUID.randomUUID();
            UUID customerId = UUID.randomUUID();
            Contact contact = assignedContact(queueId, customerId);
            when(contactService.findAssignedContactForAgent(AGENT_ID, TENANT_ID)).thenReturn(Optional.of(contact));
            when(queueService.findQueueEntity(queueId, TENANT_ID))
                    .thenReturn(Optional.of(Queue.builder().name("Sales PL").build()));

            mockMvc.perform(get(ASSIGNED).header("Authorization", bearerFor("AGENT", TENANT_ID, AGENT_ID)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.contactId").value(contact.getContactId().toString()))
                    .andExpect(jsonPath("$.channel").value("PHONE"))
                    .andExpect(jsonPath("$.customerIdentifier").value("+48501234567"))
                    .andExpect(jsonPath("$.queueName").value("Sales PL"))
                    .andExpect(jsonPath("$.customerId").value(customerId.toString()));
        }

        @Test
        @DisplayName("BE-157: customerName to nazwa klienta ze wspolnego mapowania, nie remoteAddress")
        void should_returnRealCustomerName_when_customerResolvable() throws Exception {
            UUID customerId = UUID.randomUUID();
            Contact contact = assignedContact(null, customerId);
            when(contactService.findAssignedContactForAgent(AGENT_ID, TENANT_ID)).thenReturn(Optional.of(contact));
            when(contactService.resolveCustomerDisplayName(any(Contact.class), eq(TENANT_ID)))
                    .thenReturn("Jan Kowalski");

            mockMvc.perform(get(ASSIGNED).header("Authorization", bearerFor("AGENT", TENANT_ID, AGENT_ID)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.customerName").value("Jan Kowalski"))
                    .andExpect(jsonPath("$.customerIdentifier").value("+48501234567"))
                    .andExpect(jsonPath("$.channel").value("PHONE"));
        }

        @Test
        @DisplayName("customerId jest null gdy klient nieznany")
        void should_returnNullCustomerId_when_customerUnknown() throws Exception {
            when(contactService.findAssignedContactForAgent(AGENT_ID, TENANT_ID))
                    .thenReturn(Optional.of(assignedContact(null, null)));

            mockMvc.perform(get(ASSIGNED).header("Authorization", bearerFor("AGENT", TENANT_ID, AGENT_ID)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.customerId").doesNotExist());
        }

        @Test
        @DisplayName("queueName to pusty string gdy kontakt nie ma kolejki (bez wywołania QueueService)")
        void should_returnEmptyQueueName_when_contactHasNoQueue() throws Exception {
            when(contactService.findAssignedContactForAgent(AGENT_ID, TENANT_ID))
                    .thenReturn(Optional.of(assignedContact(null, null)));

            mockMvc.perform(get(ASSIGNED).header("Authorization", bearerFor("AGENT", TENANT_ID, AGENT_ID)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.queueName").value(""));
            verifyNoInteractions(queueService);
        }

        @Test
        @DisplayName("queueName to pusty string gdy kolejka nie istnieje")
        void should_returnEmptyQueueName_when_queueNotFound() throws Exception {
            UUID queueId = UUID.randomUUID();
            when(contactService.findAssignedContactForAgent(AGENT_ID, TENANT_ID))
                    .thenReturn(Optional.of(assignedContact(queueId, null)));
            when(queueService.findQueueEntity(queueId, TENANT_ID)).thenReturn(Optional.empty());

            mockMvc.perform(get(ASSIGNED).header("Authorization", bearerFor("AGENT", TENANT_ID, AGENT_ID)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.queueName").value(""));
        }

        @Test
        @DisplayName("błąd QueueService nie psuje odpowiedzi: 200 z pustym queueName")
        void should_return200WithEmptyQueueName_when_queueLookupThrows() throws Exception {
            UUID queueId = UUID.randomUUID();
            when(contactService.findAssignedContactForAgent(AGENT_ID, TENANT_ID))
                    .thenReturn(Optional.of(assignedContact(queueId, null)));
            when(queueService.findQueueEntity(queueId, TENANT_ID)).thenThrow(new RuntimeException("db down"));

            mockMvc.perform(get(ASSIGNED).header("Authorization", bearerFor("AGENT", TENANT_ID, AGENT_ID)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.queueName").value(""))
                    .andExpect(jsonPath("$.contactId").exists());
        }

        @Test
        @DisplayName("204 bez body gdy agent nie ma kontaktu ASSIGNED")
        void should_return204_when_noAssignedContact() throws Exception {
            when(contactService.findAssignedContactForAgent(AGENT_ID, TENANT_ID)).thenReturn(Optional.empty());

            mockMvc.perform(get(ASSIGNED).header("Authorization", bearerFor("AGENT", TENANT_ID, AGENT_ID)))
                    .andExpect(status().isNoContent())
                    .andExpect(content().string(""));
        }

        @Test
        @DisplayName("agentId i tenantId pochodzą z JWT, parametry żądania agentId/tenantId są ignorowane")
        void should_useAgentAndTenantFromJwt_when_requestParamsTryToOverride() throws Exception {
            when(contactService.findAssignedContactForAgent(AGENT_ID, TENANT_ID)).thenReturn(Optional.empty());

            mockMvc.perform(get(ASSIGNED)
                            .param("agentId", OTHER_AGENT_ID.toString())
                            .param("tenantId", OTHER_TENANT_ID.toString())
                            .header("X-Tenant-Id", OTHER_TENANT_ID.toString())
                            .header("Authorization", bearerFor("AGENT", TENANT_ID, AGENT_ID)))
                    .andExpect(status().isNoContent());

            verify(contactService).findAssignedContactForAgent(AGENT_ID, TENANT_ID);
            verify(contactService, never()).findAssignedContactForAgent(eq(OTHER_AGENT_ID), any());
            verify(contactService, never()).findAssignedContactForAgent(any(), eq(OTHER_TENANT_ID));
        }

        @Test
        @DisplayName("izolacja tenantów: ten sam agent w tenancie B nie widzi kontaktu z tenanta A")
        void should_scopeLookupToTenantFromJwt_when_sameAgentIdInDifferentTenant() throws Exception {
            when(contactService.findAssignedContactForAgent(AGENT_ID, TENANT_ID))
                    .thenReturn(Optional.of(assignedContact(null, null)));
            when(contactService.findAssignedContactForAgent(AGENT_ID, OTHER_TENANT_ID)).thenReturn(Optional.empty());

            mockMvc.perform(get(ASSIGNED).header("Authorization", bearerFor("AGENT", OTHER_TENANT_ID, AGENT_ID)))
                    .andExpect(status().isNoContent());
        }

        @ParameterizedTest(name = "rola {0} ma dostęp (200)")
        @ValueSource(strings = {"AGENT", "SUPERVISOR", "ADMIN"})
        @DisplayName("role AGENT/SUPERVISOR/ADMIN są dopuszczone")
        void should_allowRole(String role) throws Exception {
            when(contactService.findAssignedContactForAgent(AGENT_ID, TENANT_ID))
                    .thenReturn(Optional.of(assignedContact(null, null)));

            mockMvc.perform(get(ASSIGNED).header("Authorization", bearerFor(role, TENANT_ID, AGENT_ID)))
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("SUPER_ADMIN (bez tenanta) dostaje 403 i serwis nie jest wywoływany")
        void should_return403_when_superAdmin() throws Exception {
            mockMvc.perform(get(ASSIGNED).header("Authorization", bearerFor("SUPER_ADMIN", null, AGENT_ID)))
                    .andExpect(status().isForbidden());

            verifyNoInteractions(contactService);
        }

        @Test
        @DisplayName("401 bez nagłówka Authorization")
        void should_return401_when_noToken() throws Exception {
            mockMvc.perform(get(ASSIGNED)).andExpect(status().isUnauthorized());

            verifyNoInteractions(contactService);
        }

        @Test
        @DisplayName("401 przy niepoprawnym tokenie JWT")
        void should_return401_when_invalidToken() throws Exception {
            when(jwtParser.parse("garbage")).thenThrow(new JwtParser.JwtValidationException("bad"));

            mockMvc.perform(get(ASSIGNED).header("Authorization", "Bearer garbage"))
                    .andExpect(status().isUnauthorized());

            verifyNoInteractions(contactService);
        }

        @Test
        @DisplayName("TenantContext jest czyszczony po żądaniu (brak wycieku przez pulę wątków)")
        void should_clearTenantContext_afterRequest() throws Exception {
            when(contactService.findAssignedContactForAgent(AGENT_ID, TENANT_ID)).thenReturn(Optional.empty());

            mockMvc.perform(get(ASSIGNED).header("Authorization", bearerFor("AGENT", TENANT_ID, AGENT_ID)))
                    .andExpect(status().isNoContent());

            // getTenantId() rzuca IllegalStateException, gdy kontekst nie jest ustawiony.
            assertThatThrownBy(TenantContext::getTenantId).isInstanceOf(IllegalStateException.class);
        }
    }

    // =========================================================================
    // GET /api/agent/me/active-contacts (BE-157)
    // =========================================================================

    private static ActiveContactResponse activeContact(String id, String status, String phase, Instant ended) {
        return new ActiveContactResponse(id, "PHONE", "INBOUND", status,
                com.contactcenter.api.contact.dto.ContactPhase.valueOf(phase),
                Instant.parse("2026-10-30T09:00:00Z"), Instant.parse("2026-10-30T09:01:00Z"),
                ended, "WRAP_UP".equals(phase) ? ended : null, UUID.randomUUID().toString(), "+48501234567",
                "Jan Kowalski", UUID.randomUUID().toString(), "Sales PL", null, false, null);
    }

    @Nested
    @DisplayName("GET /active-contacts")
    class ActiveContacts {

        @Test
        @DisplayName("FE-226: answeredByAgent from the contact claim or the call-id claim of the requesting agent")
        void should_markAnsweredCalls() throws Exception {
            String direct = UUID.randomUUID().toString();
            String bridged = UUID.randomUUID().toString();
            String ringing = UUID.randomUUID().toString();
            when(contactService.findActiveContactsForAgent(AGENT_ID, TENANT_ID)).thenReturn(List.of(
                    activeContact(direct, "ACTIVE", "IN_PROGRESS", null),
                    activeContact(bridged, "ACTIVE", "IN_PROGRESS", null),
                    activeContact(ringing, "ASSIGNED", "RINGING", null)));
            when(contactService.findCallSidByContactId(UUID.fromString(bridged), TENANT_ID))
                    .thenReturn(java.util.Optional.of("CA-leg"));
            when(answerClaims.isAnsweredForRead(TENANT_ID, AGENT_ID, direct)).thenReturn(true);
            when(answerClaims.isAnsweredForRead(TENANT_ID, AGENT_ID, "CA-leg")).thenReturn(true);

            when(answerClaims.attemptIdForRead(TENANT_ID, AGENT_ID, "CA-leg")).thenReturn("attempt-of-leg");

            mockMvc.perform(get(ACTIVE).header("Authorization", bearerFor("AGENT", TENANT_ID, AGENT_ID)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].answeredByAttemptId").doesNotExist())
                    .andExpect(jsonPath("$[1].answeredByAttemptId").value("attempt-of-leg"))
                    .andExpect(jsonPath("$[2].answeredByAttemptId").doesNotExist())
                    .andExpect(jsonPath("$[0].answeredByAgent").value(true))
                    .andExpect(jsonPath("$[1].answeredByAgent").value(true))
                    .andExpect(jsonPath("$[2].answeredByAgent").value(false));
        }

        @Test
        @DisplayName("200 z tablica kontaktow i pelnym kontraktem pol (RINGING + WRAP_UP)")
        void should_return200WithAllFields() throws Exception {
            Instant ended = Instant.parse("2026-10-30T09:30:00Z");
            when(contactService.findActiveContactsForAgent(AGENT_ID, TENANT_ID)).thenReturn(List.of(
                    activeContact("c1", "ASSIGNED", "RINGING", null),
                    activeContact("c2", "COMPLETED", "WRAP_UP", ended)));

            mockMvc.perform(get(ACTIVE).header("Authorization", bearerFor("AGENT", TENANT_ID, AGENT_ID)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(2))
                    .andExpect(jsonPath("$[0].contactId").value("c1"))
                    .andExpect(jsonPath("$[0].phase").value("RINGING"))
                    .andExpect(jsonPath("$[0].status").value("ASSIGNED"))
                    .andExpect(jsonPath("$[0].wrapUpStartedAt").doesNotExist())
                    .andExpect(jsonPath("$[0].customerName").value("Jan Kowalski"))
                    .andExpect(jsonPath("$[0].queueName").value("Sales PL"))
                    .andExpect(jsonPath("$[0].customerIdentifier").value("+48501234567"))
                    .andExpect(jsonPath("$[0].assignedAt").value("2026-10-30T09:00:00Z"))
                    .andExpect(jsonPath("$[0].direction").value("INBOUND"))
                    .andExpect(jsonPath("$[0].subject").doesNotExist())
                    .andExpect(jsonPath("$[1].phase").value("WRAP_UP"))
                    .andExpect(jsonPath("$[1].wrapUpStartedAt").value("2026-10-30T09:30:00Z"))
                    .andExpect(jsonPath("$[1].endedAt").value("2026-10-30T09:30:00Z"));
        }

        @Test
        @DisplayName("200 z [] (nie 204) gdy brak kontaktow")
        void should_return200EmptyArray_when_noContacts() throws Exception {
            when(contactService.findActiveContactsForAgent(AGENT_ID, TENANT_ID)).thenReturn(List.of());

            mockMvc.perform(get(ACTIVE).header("Authorization", bearerFor("AGENT", TENANT_ID, AGENT_ID)))
                    .andExpect(status().isOk())
                    .andExpect(content().json("[]"));
        }

        @Test
        @DisplayName("agentId i tenantId pochodza z JWT; parametry zadania sa ignorowane")
        void should_useAgentAndTenantFromJwt() throws Exception {
            when(contactService.findActiveContactsForAgent(AGENT_ID, TENANT_ID)).thenReturn(List.of());

            mockMvc.perform(get(ACTIVE)
                            .param("agentId", OTHER_AGENT_ID.toString())
                            .param("tenantId", OTHER_TENANT_ID.toString())
                            .header("Authorization", bearerFor("AGENT", TENANT_ID, AGENT_ID)))
                    .andExpect(status().isOk());

            verify(contactService).findActiveContactsForAgent(AGENT_ID, TENANT_ID);
            verify(contactService, never()).findActiveContactsForAgent(eq(OTHER_AGENT_ID), any());
            verify(contactService, never()).findActiveContactsForAgent(any(), eq(OTHER_TENANT_ID));
        }

        @ParameterizedTest(name = "rola {0} ma dostep (200)")
        @ValueSource(strings = {"AGENT", "SUPERVISOR", "ADMIN"})
        void should_allowRole(String role) throws Exception {
            when(contactService.findActiveContactsForAgent(AGENT_ID, TENANT_ID)).thenReturn(List.of());

            mockMvc.perform(get(ACTIVE).header("Authorization", bearerFor(role, TENANT_ID, AGENT_ID)))
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("SUPER_ADMIN dostaje 403 i serwis nie jest wywolywany")
        void should_return403_when_superAdmin() throws Exception {
            mockMvc.perform(get(ACTIVE).header("Authorization", bearerFor("SUPER_ADMIN", null, AGENT_ID)))
                    .andExpect(status().isForbidden());

            verifyNoInteractions(contactService);
        }

        @Test
        @DisplayName("401 bez tokenu i przy niepoprawnym tokenie")
        void should_return401_when_noOrInvalidToken() throws Exception {
            mockMvc.perform(get(ACTIVE)).andExpect(status().isUnauthorized());
            when(jwtParser.parse("garbage")).thenThrow(new JwtParser.JwtValidationException("bad"));
            mockMvc.perform(get(ACTIVE).header("Authorization", "Bearer garbage"))
                    .andExpect(status().isUnauthorized());

            verifyNoInteractions(contactService);
        }

        @Test
        @DisplayName("ACTIVE jest zwracany z phase=IN_PROGRESS takze po zmianie sesji (nowy token tego samego agenta)")
        void should_returnActiveContact_afterNewSessionToken() throws Exception {
            when(contactService.findActiveContactsForAgent(AGENT_ID, TENANT_ID))
                    .thenReturn(List.of(activeContact("c1", "ACTIVE", "IN_PROGRESS", null)));

            String firstSession = bearerFor("AGENT", TENANT_ID, AGENT_ID);
            mockMvc.perform(get(ACTIVE).header("Authorization", firstSession)).andExpect(status().isOk());
            // new login = new token, same user id
            String newToken = "jwt-second-session";
            when(jwtParser.parse(newToken)).thenReturn(
                    new JwtClaims(TENANT_ID, AGENT_ID, "AGENT", "user@example.com", Instant.now().plusSeconds(600)));
            when(tokenBlacklistService.isBlacklisted(newToken)).thenReturn(false);

            mockMvc.perform(get(ACTIVE).header("Authorization", "Bearer " + newToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].phase").value("IN_PROGRESS"))
                    .andExpect(jsonPath("$[0].status").value("ACTIVE"));
        }
    }

    // =========================================================================
    // GET /api/agent/me/kpi
    // =========================================================================

    @Nested
    @DisplayName("GET /kpi")
    class Kpi {

        @Test
        @DisplayName("200 z zamapowanymi metrykami KPI; czas pracy od logowania")
        void should_return200WithMappedKpi_when_agentHandledContacts() throws Exception {
            // kolejność wiersza: [count, avgHandleTime, slaPercent] - różne typy Number jak z natywnego SQL
            when(contactService.findAgentKpiToday(eq(AGENT_ID), eq(TENANT_ID), any(), any()))
                    .thenReturn(kpiRow(7L, new java.math.BigDecimal("123.5"), 85.7d));
            when(userService.findLastLoginAt(AGENT_ID, TENANT_ID))
                    .thenReturn(Optional.of(Instant.now().minusSeconds(60)));

            mockMvc.perform(get(KPI).header("Authorization", bearerFor("AGENT", TENANT_ID, AGENT_ID)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.contactsHandledToday").value(7))
                    .andExpect(jsonPath("$.avgHandleTimeSeconds").value(123.5))
                    .andExpect(jsonPath("$.slaPercent").value(85.7))
                    // login 60 s temu (o ile test nie przekroczy północy UTC) - tolerancja na czas wykonania
                    .andExpect(jsonPath("$.workTimeSeconds").value(
                            org.hamcrest.Matchers.allOf(
                                    org.hamcrest.Matchers.greaterThanOrEqualTo(0),
                                    org.hamcrest.Matchers.lessThanOrEqualTo(65))));
        }

        @Test
        @DisplayName("200 z samymi zerami gdy agent nie obsłużył dziś kontaktu (stan pusty)")
        void should_return200WithZeros_when_noContactsToday() throws Exception {
            when(contactService.findAgentKpiToday(eq(AGENT_ID), eq(TENANT_ID), any(), any()))
                    .thenReturn(kpiRow(0L, 0, 0));

            mockMvc.perform(get(KPI).header("Authorization", bearerFor("AGENT", TENANT_ID, AGENT_ID)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.contactsHandledToday").value(0))
                    .andExpect(jsonPath("$.avgHandleTimeSeconds").value(0.0))
                    .andExpect(jsonPath("$.slaPercent").value(0.0))
                    .andExpect(jsonPath("$.workTimeSeconds").value(0));
        }

        @Test
        @DisplayName("zakres dnia to pełna doba UTC [00:00, +24h) obejmująca bieżącą chwilę")
        void should_queryFullUtcDay_when_calculatingKpi() throws Exception {
            when(contactService.findAgentKpiToday(any(), any(), any(), any())).thenReturn(kpiRow(0L, 0, 0));
            Instant before = Instant.now();

            mockMvc.perform(get(KPI).header("Authorization", bearerFor("AGENT", TENANT_ID, AGENT_ID)))
                    .andExpect(status().isOk());

            Instant after = Instant.now();
            ArgumentCaptor<Instant> start = ArgumentCaptor.forClass(Instant.class);
            ArgumentCaptor<Instant> end = ArgumentCaptor.forClass(Instant.class);
            verify(contactService).findAgentKpiToday(eq(AGENT_ID), eq(TENANT_ID), start.capture(), end.capture());

            assertThat(start.getValue()).isEqualTo(start.getValue().truncatedTo(ChronoUnit.DAYS));
            assertThat(end.getValue()).isEqualTo(start.getValue().plus(1, ChronoUnit.DAYS));
            // Test odporny na przekroczenie północy w trakcie wykonania.
            assertThat(start.getValue()).isBetween(before.truncatedTo(ChronoUnit.DAYS),
                    after.truncatedTo(ChronoUnit.DAYS));
        }

        @Test
        @DisplayName("agentId i tenantId pochodzą z JWT, parametry żądania są ignorowane")
        void should_useAgentAndTenantFromJwt_when_requestParamsTryToOverride() throws Exception {
            when(contactService.findAgentKpiToday(any(), any(), any(), any())).thenReturn(kpiRow(0L, 0, 0));

            mockMvc.perform(get(KPI)
                            .param("agentId", OTHER_AGENT_ID.toString())
                            .param("tenantId", OTHER_TENANT_ID.toString())
                            .header("Authorization", bearerFor("AGENT", TENANT_ID, AGENT_ID)))
                    .andExpect(status().isOk());

            verify(contactService).findAgentKpiToday(eq(AGENT_ID), eq(TENANT_ID), any(), any());
            verify(contactService, never()).findAgentKpiToday(eq(OTHER_AGENT_ID), any(), any(), any());
            verify(contactService, never()).findAgentKpiToday(any(), eq(OTHER_TENANT_ID), any(), any());
        }

        @ParameterizedTest(name = "rola {0} ma dostęp (200)")
        @ValueSource(strings = {"AGENT", "SUPERVISOR", "ADMIN"})
        @DisplayName("role AGENT/SUPERVISOR/ADMIN są dopuszczone")
        void should_allowRole(String role) throws Exception {
            when(contactService.findAgentKpiToday(any(), any(), any(), any())).thenReturn(kpiRow(0L, 0, 0));

            mockMvc.perform(get(KPI).header("Authorization", bearerFor(role, TENANT_ID, AGENT_ID)))
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("SUPER_ADMIN (bez tenanta) dostaje 403 i serwis nie jest wywoływany")
        void should_return403_when_superAdmin() throws Exception {
            mockMvc.perform(get(KPI).header("Authorization", bearerFor("SUPER_ADMIN", null, AGENT_ID)))
                    .andExpect(status().isForbidden());

            verifyNoInteractions(contactService);
        }

        @Test
        @DisplayName("401 bez nagłówka Authorization")
        void should_return401_when_noToken() throws Exception {
            mockMvc.perform(get(KPI)).andExpect(status().isUnauthorized());

            verifyNoInteractions(contactService);
        }

        // ---------------------------------------------------------------------
        // BE-158 (a): odporne mapowanie wiersza
        // ---------------------------------------------------------------------

        private AgentSelfController directController() {
            TenantContext.setTenantId(TENANT_ID);
            TenantContext.setUserId(AGENT_ID);
            return new AgentSelfController(contactService, queueService, userService,
                    org.mockito.Mockito.mock(com.contactcenter.domain.telephony.AgentAnswerClaims.class));
        }

        @Test
        @DisplayName("null w dowolnej kolumnie wiersza daje 0 dla tej kolumny")
        void should_mapNullColumnsToZero() throws Exception {
            when(contactService.findAgentKpiToday(any(), any(), any(), any()))
                    .thenReturn(new Object[]{null, null, null});

            mockMvc.perform(get(KPI).header("Authorization", bearerFor("AGENT", TENANT_ID, AGENT_ID)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.contactsHandledToday").value(0))
                    .andExpect(jsonPath("$.avgHandleTimeSeconds").value(0.0))
                    .andExpect(jsonPath("$.slaPercent").value(0.0));
        }

        @Test
        @DisplayName("tylko jedna kolumna null: pozostałe wartości zachowane")
        void should_keepOtherColumns_when_oneColumnNull() {
            when(contactService.findAgentKpiToday(any(), any(), any(), any()))
                    .thenReturn(new Object[]{5L, null, 50.0d});

            AgentKpiResponse body = directController().getKpi().getBody();

            assertThat(body.contactsHandledToday()).isEqualTo(5);
            assertThat(body.avgHandleTimeSeconds()).isZero();
            assertThat(body.slaPercent()).isEqualTo(50.0);
        }

        @Test
        @DisplayName("wiersz za krótki: IllegalStateException z opisem kształtu i agentId, nie AIOOBE")
        void should_throwIllegalState_when_rowTooShort() {
            when(contactService.findAgentKpiToday(any(), any(), any(), any()))
                    .thenReturn(new Object[]{1L, 2.0d});

            assertThatThrownBy(() -> directController().getKpi())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("row shape")
                    .hasMessageContaining("length=2")
                    .hasMessageContaining(AGENT_ID.toString());
        }

        @Test
        @DisplayName("wiersz null: IllegalStateException, nie NPE")
        void should_throwIllegalState_when_rowNull() {
            when(contactService.findAgentKpiToday(any(), any(), any(), any())).thenReturn(null);

            assertThatThrownBy(() -> directController().getKpi())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("null");
        }

        @Test
        @DisplayName("wartość nie-Number: IllegalStateException z klasą wartości, nie ClassCastException")
        void should_throwIllegalState_when_valueNotNumber() {
            when(contactService.findAgentKpiToday(any(), any(), any(), any()))
                    .thenReturn(new Object[]{1L, "abc", 2.0d});

            assertThatThrownBy(() -> directController().getKpi())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("column 1")
                    .hasMessageContaining("java.lang.String");
        }

        @Test
        @DisplayName("zły kształt wiersza przez HTTP kończy się 500, nie wyciekiem ClassCastException")
        void should_return500_when_rowMalformed() throws Exception {
            when(contactService.findAgentKpiToday(any(), any(), any(), any()))
                    .thenReturn(new Object[]{1L});

            mockMvc.perform(get(KPI).header("Authorization", bearerFor("AGENT", TENANT_ID, AGENT_ID)))
                    .andExpect(status().isInternalServerError());
        }

        // ---------------------------------------------------------------------
        // BE-158 (b): workTimeSeconds od logowania
        // ---------------------------------------------------------------------

        private final Instant dayStart = Instant.parse("2026-10-28T00:00:00Z");

        @Test
        @DisplayName("czas pracy = now - lastLoginAt gdy logowanie dziś")
        void workTime_fromLogin() {
            Instant now = Instant.parse("2026-10-28T10:00:00Z");
            assertThat(AgentSelfController.computeWorkTimeSeconds(
                    Instant.parse("2026-10-28T08:30:00Z"), dayStart, now)).isEqualTo(5400);
        }

        @Test
        @DisplayName("lastLoginAt == null -> 0")
        void workTime_nullLogin() {
            assertThat(AgentSelfController.computeWorkTimeSeconds(null, dayStart,
                    Instant.parse("2026-10-28T10:00:00Z"))).isZero();
        }

        @Test
        @DisplayName("logowanie przed północą UTC: liczone od północy")
        void workTime_loginBeforeMidnight() {
            Instant now = Instant.parse("2026-10-28T01:00:00Z");
            assertThat(AgentSelfController.computeWorkTimeSeconds(
                    Instant.parse("2026-10-27T22:00:00Z"), dayStart, now)).isEqualTo(3600);
        }

        @Test
        @DisplayName("lastLoginAt w przyszłości (rozjazd zegarów) -> 0, nigdy ujemny")
        void workTime_futureLogin() {
            assertThat(AgentSelfController.computeWorkTimeSeconds(
                    Instant.parse("2026-10-28T12:00:05Z"), dayStart,
                    Instant.parse("2026-10-28T12:00:00Z"))).isZero();
        }

        @Test
        @DisplayName("brak użytkownika / brak lastLoginAt: workTimeSeconds = 0, pozostałe KPI bez zmian")
        void workTime_zeroWithoutLogin_otherKpiUnchanged() {
            when(contactService.findAgentKpiToday(any(), any(), any(), any()))
                    .thenReturn(kpiRow(3L, 90.0d, 100.0d));
            when(userService.findLastLoginAt(AGENT_ID, TENANT_ID))
                    .thenReturn(Optional.empty());

            AgentKpiResponse body = directController().getKpi().getBody();

            assertThat(body.workTimeSeconds()).isZero();
            assertThat(body.contactsHandledToday()).isEqualTo(3);
            assertThat(body.avgHandleTimeSeconds()).isEqualTo(90.0);
            assertThat(body.slaPercent()).isEqualTo(100.0);
        }

        @Test
        @DisplayName("czas pracy nie zależy od liczby kontaktów: agent po logowaniu bez kontaktów ma > 0")
        void workTime_independentOfContacts() {
            when(contactService.findAgentKpiToday(any(), any(), any(), any()))
                    .thenReturn(kpiRow(0L, 0, 0));
            when(userService.findLastLoginAt(AGENT_ID, TENANT_ID))
                    .thenReturn(Optional.of(Instant.now().minusSeconds(30)));

            AgentKpiResponse body = directController().getKpi().getBody();

            // 0 tylko gdy test trafi dokładnie na północ UTC (login w poprzedniej dobie, 30 s temu)
            assertThat(body.workTimeSeconds()).isBetween(0L, 35L);
            assertThat(body.contactsHandledToday()).isZero();
        }
    }

    // =========================================================================
    // BE-161: nieznana sciezka -> 404 (nie 500); 405 i 401 bez regresji
    // =========================================================================

    @Nested
    @DisplayName("Nieznana sciezka (BE-161)")
    class UnknownPath {

        @Test
        @DisplayName("404 problem+json (nie 500) dla nieistniejacej sciezki z poprawnym JWT")
        void should_return404ProblemJson_when_pathUnknown() throws Exception {
            mockMvc.perform(get("/api/agent/me/does-not-exist")
                            .header("Authorization", bearerFor("AGENT", TENANT_ID, AGENT_ID)))
                    .andExpect(status().isNotFound())
                    .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                    .andExpect(jsonPath("$.status").value(404))
                    .andExpect(jsonPath("$.type").value("https://contactcenter.io/errors/resource-not-found"))
                    .andExpect(jsonPath("$.title").value("Zasób nie istnieje"))
                    .andExpect(jsonPath("$.detail").value("Żądana ścieżka nie istnieje."))
                    // path is not echoed in title/detail; only the standard RFC 7807 "instance" carries it
                    .andExpect(jsonPath("$.title").value(not(containsString("does-not-exist"))))
                    .andExpect(jsonPath("$.detail").value(not(containsString("does-not-exist"))))
                    .andExpect(jsonPath("$.instance").value("/api/agent/me/does-not-exist"));
        }

        @Test
        @DisplayName("404 problem+json takze dla sciezki spoza /api (publiczne zasoby)")
        void should_return404ProblemJson_when_nonApiPathUnknown() throws Exception {
            mockMvc.perform(get("/plugin-assets/nonexistent.js"))
                    .andExpect(status().isNotFound())
                    .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                    .andExpect(jsonPath("$.type").value("https://contactcenter.io/errors/resource-not-found"))
                    .andExpect(jsonPath("$.detail").value(not(containsString("nonexistent.js"))));
        }

        @Test
        @DisplayName("405 problem+json z naglowkiem Allow dla niewlasciwej metody na istniejacej sciezce")
        void should_return405WithAllowHeader_when_wrongMethodOnExistingPath() throws Exception {
            mockMvc.perform(post(KPI).header("Authorization", bearerFor("AGENT", TENANT_ID, AGENT_ID)))
                    .andExpect(status().isMethodNotAllowed())
                    .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                    .andExpect(header().string("Allow", containsString("GET")))
                    .andExpect(jsonPath("$.type").value("https://contactcenter.io/errors/method-not-allowed"));
        }

        @Test
        @DisplayName("401 bez tokenu dla nieistniejacej sciezki chronionej (lancuch filtrow bez zmian)")
        void should_return401_when_noTokenOnUnknownProtectedPath() throws Exception {
            mockMvc.perform(get("/api/agent/me/does-not-exist"))
                    .andExpect(status().isUnauthorized());
        }
    }

    // =========================================================================
    // BE-162: assigned-contact oznaczony jako deprecated w OpenAPI
    // =========================================================================

    @Test
    @DisplayName("assigned-contact: @Operation(deprecated=true) z odwolaniem do active-contacts (BE-162)")
    void should_markAssignedContactDeprecatedInOpenApi() throws Exception {
        Method m = AgentSelfController.class.getMethod("getAssignedContact");
        Operation op = m.getAnnotation(Operation.class);

        assertThat(op.deprecated()).isTrue();
        assertThat(op.description()).contains("GET /api/agent/me/active-contacts");
        assertThat(m.isAnnotationPresent(Deprecated.class)).isTrue();
    }
}
