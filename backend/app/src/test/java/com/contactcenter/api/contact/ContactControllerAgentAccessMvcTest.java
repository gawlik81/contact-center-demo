package com.contactcenter.api.contact;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.api.contact.dto.ContactResponse;
import com.contactcenter.api.contact.dto.CreateContactRequest;
import com.contactcenter.domain.campaign.ScheduledCallbackService;
import com.contactcenter.domain.contact.AiSummaryService;
import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.disposition.CustomDispositionService;
import com.contactcenter.domain.exception.ContactAccessDeniedException;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * BE-315 / BE-316: HTTP contract of the agent access rules on {@link ContactController}: related,
 * available-dispositions, create, accept/abandon/ai-summary wiring (role flag) and the 409 mapping.
 */
@WebMvcTest(controllers = ContactController.class)
@AutoConfigureMockMvc(addFilters = false)
@ContextConfiguration(classes = ContactControllerAgentAccessMvcTest.MinimalBootConfig.class)
@DisplayName("ContactController - dostep agenta (BE-315, BE-316)")
class ContactControllerAgentAccessMvcTest {

    // Deliberately NOT @SpringBootConfiguration: a second one in the same package breaks the config search of
    // other tests ("Found multiple @SpringBootConfiguration"), depending on class order. Referenced explicitly below.
    @Configuration
    @EnableAutoConfiguration
    @EnableMethodSecurity(prePostEnabled = true)
    @Import({ContactController.class, GlobalExceptionHandler.class})
    static class MinimalBootConfig {
    }

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID CONTACT_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID ME = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID OTHER = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final String BASE = "/api/contacts/" + CONTACT_ID;

    @Autowired private MockMvc mockMvc;

    @MockitoBean private ContactService contactService;
    @MockitoBean private ScheduledCallbackService scheduledCallbackService;
    @MockitoBean private AiSummaryService aiSummaryService;
    @MockitoBean private CustomDispositionService customDispositionService;

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private void asRole(String role) {
        TenantContext.setTenantId(TENANT_ID);
        TenantContext.setUserId(ME);
        TenantContext.setUserRole(role);
    }

    private void givenContactOf(UUID agentId) {
        Contact c = Contact.builder().contactId(CONTACT_ID).tenantId(TENANT_ID).agentId(agentId)
                .channel("PHONE").status("ACTIVE").build();
        when(contactService.findContactEntity(CONTACT_ID, TENANT_ID)).thenReturn(Optional.of(c));
        when(scheduledCallbackService.findCallbacksByOriginContactId(CONTACT_ID, TENANT_ID)).thenReturn(List.of());
    }

    // --- related -------------------------------------------------------------------------------

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("GET /related: AGENT on a foreign contact -> 200 [] without touching related data")
    void relatedForeignIsEmpty() throws Exception {
        asRole("AGENT");
        givenContactOf(OTHER);

        mockMvc.perform(get(BASE + "/related")).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());

        verifyNoInteractions(scheduledCallbackService);
    }

    @Test
    @WithMockUser(roles = "SUPERVISOR")
    @DisplayName("GET /related: SUPERVISOR on a foreign contact still reads related data")
    void relatedSupervisorUnchanged() throws Exception {
        asRole("SUPERVISOR");
        givenContactOf(OTHER);

        mockMvc.perform(get(BASE + "/related")).andExpect(status().isOk());

        verify(scheduledCallbackService).findCallbacksByOriginContactId(CONTACT_ID, TENANT_ID);
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("GET /related: AGENT on own contact reads related data")
    void relatedOwnContact() throws Exception {
        asRole("AGENT");
        givenContactOf(ME);

        mockMvc.perform(get(BASE + "/related")).andExpect(status().isOk());

        verify(scheduledCallbackService).findCallbacksByOriginContactId(CONTACT_ID, TENANT_ID);
    }

    // --- available-dispositions --------------------------------------------------------------------

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("GET /available-dispositions: foreign contact -> 409; own and unassigned -> 200")
    void availableDispositionsRule() throws Exception {
        asRole("AGENT");
        givenContactOf(OTHER);
        mockMvc.perform(get(BASE + "/available-dispositions")).andExpect(status().isConflict());
        verifyNoInteractions(customDispositionService);

        givenContactOf(ME);
        mockMvc.perform(get(BASE + "/available-dispositions")).andExpect(status().isOk());
        givenContactOf(null);
        mockMvc.perform(get(BASE + "/available-dispositions")).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("GET /available-dispositions: ADMIN on a foreign contact -> 200")
    void availableDispositionsAdmin() throws Exception {
        asRole("ADMIN");
        givenContactOf(OTHER);
        mockMvc.perform(get(BASE + "/available-dispositions")).andExpect(status().isOk());
    }

    // --- create ------------------------------------------------------------------------------------

    private String createBody(UUID agentId) {
        return "{\"channel\":\"PHONE\",\"direction\":\"OUTBOUND\""
                + (agentId != null ? ",\"agentId\":\"" + agentId + "\"" : "") + "}";
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("POST /api/contacts: AGENT with a foreign agentId -> 409, nothing created; own or empty -> 201")
    void createAgentRule() throws Exception {
        asRole("AGENT");
        when(contactService.createContact(any(CreateContactRequest.class), eq(TENANT_ID)))
                .thenReturn(org.mockito.Mockito.mock(ContactResponse.class));

        mockMvc.perform(post("/api/contacts").contentType(MediaType.APPLICATION_JSON).content(createBody(OTHER)))
                .andExpect(status().isConflict());
        verify(contactService, never()).createContact(any(CreateContactRequest.class), any(UUID.class));

        mockMvc.perform(post("/api/contacts").contentType(MediaType.APPLICATION_JSON).content(createBody(ME)))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/contacts").contentType(MediaType.APPLICATION_JSON).content(createBody(null)))
                .andExpect(status().isCreated());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("POST /api/contacts: AGENT sending channelMetadata -> 409 (it carries sip_call_id), nothing created")
    void createAgentMayNotWriteChannelMetadata() throws Exception {
        asRole("AGENT");
        String body = "{\"channel\":\"PHONE\",\"direction\":\"OUTBOUND\",\"agentId\":\"" + ME
                + "\",\"channelMetadata\":{\"sip_call_id\":\"CAforeign\"}}";

        mockMvc.perform(post("/api/contacts").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());

        verify(contactService, never()).createContact(any(CreateContactRequest.class), any(UUID.class));
    }

    @Test
    @WithMockUser(roles = "SUPERVISOR")
    @DisplayName("POST /api/contacts: SUPERVISOR may send channelMetadata")
    void createSupervisorMayWriteChannelMetadata() throws Exception {
        asRole("SUPERVISOR");
        when(contactService.createContact(any(CreateContactRequest.class), eq(TENANT_ID)))
                .thenReturn(org.mockito.Mockito.mock(ContactResponse.class));
        String body = "{\"channel\":\"PHONE\",\"direction\":\"OUTBOUND\",\"channelMetadata\":{\"k\":\"v\"}}";

        mockMvc.perform(post("/api/contacts").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
    }

    @Test
    @WithMockUser(roles = "SUPERVISOR")
    @DisplayName("POST /api/contacts: SUPERVISOR may set any agentId")
    void createSupervisorMaySetAgent() throws Exception {
        asRole("SUPERVISOR");
        when(contactService.createContact(any(CreateContactRequest.class), eq(TENANT_ID)))
                .thenReturn(org.mockito.Mockito.mock(ContactResponse.class));

        mockMvc.perform(post("/api/contacts").contentType(MediaType.APPLICATION_JSON).content(createBody(OTHER)))
                .andExpect(status().isCreated());
    }

    // --- role flag wiring + 409 mapping ----------------------------------------------------------------

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("POST /ai-summary: passes the AGENT flag and maps the refusal to 409")
    void aiSummaryRefusalIs409() throws Exception {
        asRole("AGENT");
        when(aiSummaryService.generateSummary(CONTACT_ID, TENANT_ID, ME, true))
                .thenThrow(new ContactAccessDeniedException("nie twoj"));

        mockMvc.perform(post(BASE + "/ai-summary")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    @WithMockUser(roles = "SUPERVISOR")
    @DisplayName("POST /ai-summary, /accept, /abandon: SUPERVISOR is passed as non-agent")
    void supervisorFlagIsFalse() throws Exception {
        asRole("SUPERVISOR");
        when(aiSummaryService.generateSummary(CONTACT_ID, TENANT_ID, ME, false))
                .thenReturn(new AiSummaryService.AiSummaryResult("s", "m", 1));
        when(contactService.acceptContact(CONTACT_ID, TENANT_ID, ME, false))
                .thenReturn(org.mockito.Mockito.mock(ContactResponse.class));
        when(contactService.abandonContact(CONTACT_ID, TENANT_ID, ME, false))
                .thenReturn(org.mockito.Mockito.mock(ContactResponse.class));

        mockMvc.perform(post(BASE + "/ai-summary")).andExpect(status().isOk());
        mockMvc.perform(post(BASE + "/accept")).andExpect(status().isOk());
        mockMvc.perform(post(BASE + "/abandon")).andExpect(status().isOk());
    }
}
