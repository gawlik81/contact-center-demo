package com.contactcenter.api;

import com.contactcenter.api.contact.ContactController;
import com.contactcenter.domain.campaign.ScheduledCallbackService;
import com.contactcenter.domain.contact.AiSummaryService;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.disposition.CustomDispositionService;
import com.contactcenter.infrastructure.config.WebMvcConfig;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * BE-295: negative {@code page} / {@code size < 1} on a paged GET must give 400 validation-failed (it used to reach
 * PostgreSQL as a negative OFFSET and surface as 409 data-integrity-violation). Representative endpoint:
 * {@code GET /api/contacts}; the guard is central ({@link PagingParamsInterceptor}), so it holds for all of them.
 */
@WebMvcTest(controllers = ContactController.class)
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("Walidacja page/size na stronicowanych GET (BE-295)")
class PagingParamsValidationMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableMethodSecurity(prePostEnabled = true)
    @Import({ContactController.class, GlobalExceptionHandler.class, WebMvcConfig.class})
    static class MinimalBootConfig {
    }

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String VALIDATION_TYPE = "https://contactcenter.io/errors/validation-failed";

    @Autowired private MockMvc mockMvc;

    @MockitoBean private ContactService contactService;
    @MockitoBean private ScheduledCallbackService scheduledCallbackService;
    @MockitoBean private AiSummaryService aiSummaryService;
    @MockitoBean private CustomDispositionService customDispositionService;

    @BeforeEach
    void setUp() {
        TenantContext.setTenantId(TENANT_ID);
        TenantContext.setUserId(UUID.randomUUID());
        TenantContext.setUserRole("ADMIN");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("page=-1 -> 400 validation-failed z errors.page, bez wywolania serwisu i bez echa wartosci")
    void negativePageIs400() throws Exception {
        mockMvc.perform(get("/api/contacts").param("page", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(VALIDATION_TYPE))
                .andExpect(jsonPath("$.errors.page").value("must be greater than or equal to 0"))
                .andExpect(jsonPath("$.errors.size").doesNotExist());

        verifyNoInteractions(contactService);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("size=0 i size=-5 -> 400 z errors.size; razem z page=-1 oba klucze")
    void sizeBelowOneIs400() throws Exception {
        mockMvc.perform(get("/api/contacts").param("size", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.size").value("must be greater than or equal to 1"));
        mockMvc.perform(get("/api/contacts").param("size", "-5"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/contacts").param("page", "-1").param("size", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.page").exists())
                .andExpect(jsonPath("$.errors.size").exists());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("page*size przekraczajace int (page=2147483647, page=1073741824&size=2, domyslny size 20) -> 400 errors.page")
    void overflowingOffsetIs400() throws Exception {
        mockMvc.perform(get("/api/contacts").param("page", "2147483647"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.page").value("page * size is too large"));
        mockMvc.perform(get("/api/contacts").param("page", "1073741824").param("size", "2"))
                .andExpect(status().isBadRequest());
        // largest valid offset: 1073741823 * 2 = 2147483646
        when(contactService.listContacts(any(), any(), any(), anyBoolean()))
                .thenReturn(new PagedResponse<>(java.util.List.of(), 0, 2, 0, 0, true, true));
        mockMvc.perform(get("/api/contacts").param("page", "1073741823").param("size", "2"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("page=0&size=20 i brak parametrow przechodza do kontrolera (200)")
    void validPagingPasses() throws Exception {
        when(contactService.listContacts(any(), any(), any(), anyBoolean()))
                .thenReturn(new PagedResponse<>(java.util.List.of(), 0, 20, 0, 0, true, true));

        mockMvc.perform(get("/api/contacts").param("page", "0").param("size", "20")).andExpect(status().isOk());
        mockMvc.perform(get("/api/contacts")).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("nienumeryczne page nadal daje 400 invalid-parameter-type (ze Spring conversion, nie z interceptora)")
    void nonNumericPageKeepsTypeMismatch() throws Exception {
        mockMvc.perform(get("/api/contacts").param("page", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://contactcenter.io/errors/invalid-parameter-type"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("zamierzone mapowanie DataIntegrityViolationException -> 409 pozostaje nietkniete")
    void dataIntegrityViolationStillConflict() throws Exception {
        when(contactService.listContacts(any(), any(), any(), anyBoolean()))
                .thenThrow(new DataIntegrityViolationException("boom"));

        mockMvc.perform(get("/api/contacts"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://contactcenter.io/errors/data-integrity-violation"));
    }
}
