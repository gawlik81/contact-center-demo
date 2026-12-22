package com.contactcenter.api.email;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.domain.email.EmailEncryptionService;
import com.contactcenter.domain.email.EmailMessage;
import com.contactcenter.domain.email.EmailMessageService;
import com.contactcenter.domain.email.EmailPollingService;
import com.contactcenter.domain.idempotency.IdempotencyService;
import com.contactcenter.domain.email.EmailSendService;
import com.contactcenter.domain.exception.BusinessValidationException;
import com.contactcenter.domain.exception.ResourceNotFoundException;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.security.TenantContext;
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
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** BE-370: HTTP-owe mapowanie POST /api/email/messages/outbound (customerId): 200 / 404 / 422, bez customerId bez zmian. */
@WebMvcTest(controllers = EmailController.class)
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("POST /api/email/messages/outbound z customerId (BE-370) - MockMvc")
class EmailOutboundCustomerMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableMethodSecurity(prePostEnabled = true)
    @Import({EmailController.class, GlobalExceptionHandler.class})
    static class MinimalBootConfig {
    }

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID AGENT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID CUSTOMER = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final String URL = "/api/email/messages/outbound";

    @Autowired private MockMvc mockMvc;
    @MockitoBean private EmailMessageService emailMessageService;
    @MockitoBean private EmailSendService emailSendService;
    @MockitoBean private TenantService tenantService;
    @MockitoBean private EmailEncryptionService encryptionService;
    @MockitoBean private EmailPollingService emailPollingService;
    @MockitoBean private IdempotencyService idempotencyService;

    private MockedStatic<TenantContext> tenantContext;

    @BeforeEach
    void setUp() {
        tenantContext = mockStatic(TenantContext.class);
        tenantContext.when(TenantContext::getTenantId).thenReturn(TENANT);
        tenantContext.when(TenantContext::getUserId).thenReturn(AGENT);
    }

    @AfterEach
    void tearDown() {
        tenantContext.close();
    }

    private static EmailMessage saved(String to) {
        return EmailMessage.builder().id(UUID.randomUUID()).tenantId(TENANT).direction("OUTBOUND")
                .fromAddress("agent@example.com").toAddress(to).subject("T").bodyHtml("b")
                .messageIdHeader("<x@example.com>").deliveryStatus("SENT").sentAt(Instant.now()).build();
    }

    private static String json(String... pairs) {
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i < pairs.length; i += 2) {
            sb.append(i == 0 ? "" : ",").append('"').append(pairs[i]).append("\":").append(pairs[i + 1]);
        }
        return sb.append('}').toString();
    }

    private static String q(String v) {
        return '"' + v + '"';
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("bodyText + customerId bez toAddress (mobile) -> 200, sendNewToCustomer, sendNew/Linked nie")
    void bodyText_ok() throws Exception {
        when(emailSendService.sendNewToCustomer(eq(TENANT), eq(CUSTOMER), isNull(), eq("Temat"), eq("a < b"),
                eq(AGENT), any())).thenReturn(saved("karta@example.com"));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content(json("customerId", q(CUSTOMER.toString()), "subject", q("Temat"),
                                "bodyText", q("a < b"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.toAddresses[0]").value("karta@example.com"));

        verify(emailSendService, never()).sendNew(any(), any(), any(), any(), any(), any());
        verify(emailSendService, never()).sendNewLinkedToCustomer(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("REGRESJA WEB: bodyHtml + customerId + wybrany drugi adres -> HTML i adres przekazane bez zmian")
    void webHtmlWithCustomer_passesHtmlAndChosenAddressUnchanged() throws Exception {
        when(emailSendService.sendNewLinkedToCustomer(eq(TENANT), eq(CUSTOMER), eq("drugi@example.com"), eq("T"),
                eq("<p><b>Dzień dobry</b></p>"), eq(AGENT), any())).thenReturn(saved("drugi@example.com"));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content(json("customerId", q(CUSTOMER.toString()), "toAddress", q("drugi@example.com"),
                                "subject", q("T"), "bodyHtml", q("<p><b>Dzień dobry</b></p>"))))
                .andExpect(status().isOk());

        verify(emailSendService, never()).sendNewToCustomer(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("klient cudzego tenanta -> 404")
    void otherTenantCustomer_404() throws Exception {
        when(emailSendService.sendNewToCustomer(any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new ResourceNotFoundException("Klient nie istnieje lub nie należy do tego tenanta"));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content(json("customerId", q(CUSTOMER.toString()), "subject", q("T"), "bodyText", q("b"))))
                .andExpect(status().isNotFound());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("adres spoza karty / klient bez e-maila (BusinessValidationException) -> 422 z detail")
    void addressNotOnCard_422() throws Exception {
        when(emailSendService.sendNewToCustomer(any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new BusinessValidationException("Adres odbiorcy nie należy do adresów z karty klienta"));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content(json("customerId", q(CUSTOMER.toString()), "toAddress", q("obcy@evil.example"),
                                "subject", q("T"), "bodyText", q("b"))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value("Adres odbiorcy nie należy do adresów z karty klienta"));
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("bez customerId, bodyHtml: dotychczasowa sciezka sendNew")
    void withoutCustomerId_unchanged() throws Exception {
        when(emailSendService.sendNew(eq(TENANT), eq("klient@example.com"), eq("T"), eq("<p>b</p>"), eq(AGENT),
                isNull())).thenReturn(saved("klient@example.com"));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content(json("toAddress", q("klient@example.com"), "subject", q("T"),
                                "bodyHtml", q("<p>b</p>"))))
                .andExpect(status().isOk());

        verify(emailSendService, never()).sendNewToCustomer(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("bodyHtml bez toAddress -> 422, ksztalt jak dotad: errors.toAddress")
    void htmlWithoutToAddress_422WithFieldMap() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content(json("subject", q("T"), "bodyHtml", q("b"))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors.toAddress").value("Adres odbiorcy jest wymagany"));
        verify(emailSendService, never()).sendNew(any(), any(), any(), any(), any(), any());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("oba pola bodyHtml i bodyText -> 422 (errors.bodyText), serwis nie wolany")
    void bothBodies_422() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content(json("customerId", q(CUSTOMER.toString()), "toAddress", q("a@b.pl"),
                                "subject", q("T"), "bodyHtml", q("<p>x</p>"), "bodyText", q("x"))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors.bodyText").exists());
        verifyNoInteractions(emailSendService);
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("zadne z pol tresci -> 422 (errors.bodyHtml)")
    void noBody_422() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content(json("toAddress", q("a@b.pl"), "subject", q("T"))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors.bodyHtml").value("Treść wiadomości jest wymagana"));
        verifyNoInteractions(emailSendService);
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("bodyText bez customerId -> 422 (errors.customerId)")
    void bodyTextWithoutCustomer_422() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content(json("toAddress", q("a@b.pl"), "subject", q("T"), "bodyText", q("x"))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors.customerId").exists());
        verifyNoInteractions(emailSendService);
    }
}
