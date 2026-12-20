package com.contactcenter.api.customerread;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.api.customer.CustomerController;
import com.contactcenter.api.customer.dto.AgentCustomerResponse;
import com.contactcenter.api.customer.dto.CustomerResponse;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.gdpr.GdprService;
import com.contactcenter.security.TenantContext;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * BE-363: macierz rol i tenantow dla {@code GET /api/customers/{id}} oraz zakazy PATCH/DELETE dla AGENT.
 * Harness jak {@code GdprControllerTest} (osobny pakiet: dwie klasy @SpringBootConfiguration w jednym pakiecie
 * psuja skanowanie klas zagniezdzonych w GdprControllerTest) (WebMvcTest + @EnableMethodSecurity, @WithMockUser); tenant z
 * {@link TenantContext} (statyczny mock), bo filtry sa wylaczone. Izolacje miedzy tenantami (RLS/filtr
 * {@code tenant_id}) pilnuje repozytorium - tu sprawdzamy, ze kontroler przekazuje tenant z kontekstu
 * i mapuje {@link EntityNotFoundException} na 404.
 */
@WebMvcTest(controllers = CustomerController.class)
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("CustomerController GET /{id} - role i tenanty (BE-363)")
class CustomerControllerGetByIdMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableMethodSecurity(prePostEnabled = true)
    @Import({CustomerController.class, GlobalExceptionHandler.class})
    static class MinimalBootConfig {
    }

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID TENANT_B = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    private static final UUID CUSTOMER_ID = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
    private static final String URL = "/api/customers/" + CUSTOMER_ID;

    @Autowired private MockMvc mockMvc;
    @MockitoBean private CustomerService customerService;
    @MockitoBean private GdprService gdprService;

    private MockedStatic<TenantContext> tenantContext;

    @BeforeEach
    void setUp() {
        tenantContext = mockStatic(TenantContext.class);
        tenantContext.when(TenantContext::getTenantId).thenReturn(TENANT_A);

        when(customerService.getCustomerForAgent(CUSTOMER_ID, TENANT_A)).thenReturn(new AgentCustomerResponse(
                CUSTOMER_ID, "Jan", "Kowalski", "EXT-1", List.of("+48501111001"), List.of("jan@example.com"),
                Map.of("vip", "gold"), Instant.parse("2026-12-01T10:00:00Z")));
        when(customerService.getCustomer(CUSTOMER_ID, TENANT_A)).thenReturn(new CustomerResponse(
                CUSTOMER_ID, TENANT_A, "Jan", "Kowalski", "EXT-1", List.of("+48501111001"),
                List.of("jan@example.com"), Map.of("vip", "gold"), Map.of("consent_given", true), "MANUAL",
                false, Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-02-01T00:00:00Z"), null));
        // klient z innego tenanta / zanonimizowany: repozytorium nie zwraca wiersza -> EntityNotFoundException
        when(customerService.getCustomerForAgent(CUSTOMER_ID, TENANT_B))
                .thenThrow(new EntityNotFoundException("Klient nie istnieje"));
        when(customerService.getCustomer(CUSTOMER_ID, TENANT_B))
                .thenThrow(new EntityNotFoundException("Klient nie istnieje"));
    }

    @AfterEach
    void tearDown() {
        tenantContext.close();
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("AGENT, wlasny tenant -> 200 z ograniczonym DTO (bez pol administracyjnych)")
    void agent_ownTenant_restrictedDto() throws Exception {
        mockMvc.perform(get(URL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(CUSTOMER_ID.toString()))
                .andExpect(jsonPath("$.firstName").value("Jan"))
                .andExpect(jsonPath("$.phone[0]").value("+48501111001"))
                .andExpect(jsonPath("$.email[0]").value("jan@example.com"))
                .andExpect(jsonPath("$.customFields.vip").value("gold"))
                .andExpect(jsonPath("$.lastContactAt").exists())
                .andExpect(jsonPath("$.tenantId").doesNotExist())
                .andExpect(jsonPath("$.gdprConsent").doesNotExist())
                .andExpect(jsonPath("$.source").doesNotExist())
                .andExpect(jsonPath("$.deleted").doesNotExist())
                .andExpect(jsonPath("$.createdAt").doesNotExist())
                .andExpect(jsonPath("$.updatedAt").doesNotExist());
        verify(customerService).getCustomerForAgent(CUSTOMER_ID, TENANT_A);
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("AGENT, klient w innym tenancie (lub zanonimizowany) -> 404 problem+json")
    void agent_otherTenantOrAnonymized_404() throws Exception {
        tenantContext.when(TenantContext::getTenantId).thenReturn(TENANT_B);

        mockMvc.perform(get(URL))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("ADMIN -> 200, pelny CustomerResponse bez zmian")
    void admin_fullResponse() throws Exception {
        mockMvc.perform(get(URL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value(TENANT_A.toString()))
                .andExpect(jsonPath("$.gdprConsent.consent_given").value(true))
                .andExpect(jsonPath("$.source").value("MANUAL"))
                .andExpect(jsonPath("$.deleted").value(false))
                .andExpect(jsonPath("$.createdAt").exists());
        verify(customerService).getCustomer(CUSTOMER_ID, TENANT_A);
    }

    @Test
    @WithMockUser(roles = "SUPERVISOR")
    @DisplayName("SUPERVISOR -> 200, pelny CustomerResponse bez zmian")
    void supervisor_fullResponse() throws Exception {
        mockMvc.perform(get(URL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value(TENANT_A.toString()))
                .andExpect(jsonPath("$.gdprConsent").exists());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("ADMIN, klient w innym tenancie -> 404")
    void admin_otherTenant_404() throws Exception {
        tenantContext.when(TenantContext::getTenantId).thenReturn(TENANT_B);
        mockMvc.perform(get(URL)).andExpect(status().isNotFound());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("AGENT: PATCH -> 403, serwis nie wywolany")
    void agent_patchForbidden() throws Exception {
        mockMvc.perform(patch(URL).contentType(MediaType.APPLICATION_JSON).content("{\"firstName\":\"X\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(gdprService);
        org.mockito.Mockito.verify(customerService, org.mockito.Mockito.never())
                .updateCustomer(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("AGENT: DELETE -> 403, anonimizacja nie wywolana")
    void agent_deleteForbidden() throws Exception {
        mockMvc.perform(delete(URL)).andExpect(status().isForbidden());
        verifyNoInteractions(gdprService);
    }
}
