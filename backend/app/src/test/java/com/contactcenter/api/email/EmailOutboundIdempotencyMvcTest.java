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

import com.contactcenter.domain.idempotency.IdempotencyConflictException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** BE-391: HTTP-owe mapowanie nagłówka Idempotency-Key w POST /api/email/messages/outbound: replay, 409 z kodem, 422. */
@WebMvcTest(controllers = EmailController.class)
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("POST /api/email/messages/outbound z Idempotency-Key (BE-391) - MockMvc")
class EmailOutboundIdempotencyMvcTest {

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

    private static final String BODY = "{\"customerId\":\"" + CUSTOMER + "\",\"subject\":\"Temat\",\"bodyText\":\"Tresc\"}";

    @BeforeEach
    void stubFingerprint() {
        when(idempotencyService.fingerprint(any())).thenReturn("hash");
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("pierwsze zadanie z kluczem -> 200 bez Idempotent-Replayed; replay -> 200 z Idempotent-Replayed: true")
    void replayHeader() throws Exception {
        EmailMessage message = EmailMessage.builder().id(UUID.randomUUID()).tenantId(TENANT).direction("OUTBOUND")
                .fromAddress("a@example.com").toAddress("k@example.com").subject("T").bodyHtml("b")
                .messageIdHeader("<x@example.com>").deliveryStatus("SENT").sentAt(Instant.now()).build();
        when(idempotencyService.execute(any(), any(), any(), any(), any()))
                .thenReturn(new IdempotencyService.Outcome<>(message, false))
                .thenReturn(new IdempotencyService.Outcome<>(message, true));

        mockMvc.perform(post(URL).header("Idempotency-Key", "abc-1").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"));
        mockMvc.perform(post(URL).header("Idempotency-Key", "abc-1").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(message.getId().toString()));
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("odmowa klucza -> 409 z polem code (KEY_REUSED_WITH_DIFFERENT_REQUEST / OUTCOME_UNKNOWN / REQUEST_IN_PROGRESS)")
    void conflictsCarryCode() throws Exception {
        for (IdempotencyConflictException.Code code : IdempotencyConflictException.Code.values()) {
            doThrow(new IdempotencyConflictException(code, "powod"))
                    .when(idempotencyService).execute(any(), any(), any(), any(), any());

            mockMvc.perform(post(URL).header("Idempotency-Key", "abc-2").contentType(MediaType.APPLICATION_JSON)
                            .content(BODY))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value(code.name()));
        }
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("niepoprawny klucz (spacja, pusty) -> 422, nic nie jest wysylane")
    void invalidKey422() throws Exception {
        for (String key : new String[]{"with space", ""}) {
            mockMvc.perform(post(URL).header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(BODY))
                    .andExpect(status().isUnprocessableEntity());
        }
        verify(idempotencyService, never()).execute(any(), any(), any(), any(), any());
        verifyNoInteractions(emailSendService);
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("bez naglowka: mechanizm idempotentnosci w ogole nie jest wolany (zachowanie web bez zmian)")
    void noHeaderBypassesIdempotency() throws Exception {
        when(emailSendService.sendNewToCustomer(any(), any(), any(), any(), any(), any(), any())).thenReturn(
                EmailMessage.builder().id(UUID.randomUUID()).tenantId(TENANT).direction("OUTBOUND")
                        .fromAddress("a@example.com").toAddress("k@example.com").subject("T").bodyHtml("b")
                        .messageIdHeader("<y@example.com>").deliveryStatus("SENT").sentAt(Instant.now()).build());

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isOk());

        verify(idempotencyService, never()).execute(any(), any(), any(), any(), any());
    }
}
