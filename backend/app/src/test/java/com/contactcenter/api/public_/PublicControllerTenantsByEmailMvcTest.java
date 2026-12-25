package com.contactcenter.api.public_;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.security.TenantLookupRateLimiter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** BE-407: JSON contract of {@code POST /api/public/tenants-by-email} (mobileAppEnabled per organization). */
@WebMvcTest(controllers = PublicController.class)
@AutoConfigureMockMvc(addFilters = false)
@ContextConfiguration(classes = PublicControllerTenantsByEmailMvcTest.MinimalBootConfig.class)
@DisplayName("PublicController tenants-by-email (BE-407)")
class PublicControllerTenantsByEmailMvcTest {

    @Configuration
    @EnableAutoConfiguration
    @Import({PublicController.class, GlobalExceptionHandler.class})
    static class MinimalBootConfig {
    }

    private static final UUID ON = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OFF = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String URL = "/api/public/tenants-by-email";

    @Autowired private MockMvc mockMvc;
    @MockitoBean private UserService userService;
    @MockitoBean private TenantService tenantService;
    @MockitoBean private TenantLookupRateLimiter tenantLookupRateLimiter;

    @Test
    @DisplayName("flaga per organizacja: true i false")
    void flagPerOrganization() throws Exception {
        when(userService.findActiveTenantsByUserEmail("a@example.test"))
                .thenReturn(List.of(new Object[]{ON, "Alfa", true}, new Object[]{OFF, "Beta", false}));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"a@example.test\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenants.length()").value(2))
                .andExpect(jsonPath("$.tenants[0].id").value(ON.toString()))
                .andExpect(jsonPath("$.tenants[0].mobileAppEnabled").value(true))
                .andExpect(jsonPath("$.tenants[1].mobileAppEnabled").value(false))
                .andExpect(jsonPath("$.superAdminAccount").value(false));
    }

    @Test
    @DisplayName("nieznany e-mail: 200, pusta lista, ta sama postac odpowiedzi")
    void unknownEmailUnchanged() throws Exception {
        when(userService.findActiveTenantsByUserEmail("x@example.test")).thenReturn(List.of());

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"x@example.test\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenants.length()").value(0))
                .andExpect(jsonPath("$.superAdminAccount").value(false));
    }

    @Test
    @DisplayName("GET /tenants nadal bez flagi (brak globalnego ujawnienia ustawien)")
    void publicListHasNoFlag() throws Exception {
        com.contactcenter.domain.tenant.Tenant t = com.contactcenter.domain.tenant.Tenant.builder()
                .id(ON).name("Alfa").build();
        when(tenantService.getActiveTenants()).thenReturn(List.of(t));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/public/tenants"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("Alfa"))
                .andExpect(jsonPath("$[0].mobileAppEnabled").doesNotExist());
    }
}
