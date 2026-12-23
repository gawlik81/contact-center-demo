package com.contactcenter.api.tenant;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.domain.exception.PushCredentialException;
import com.contactcenter.domain.exception.PushCredentialException.Code;
import com.contactcenter.domain.tenant.PushCredentialService;
import com.contactcenter.domain.tenant.PushCredentialStatus;
import com.contactcenter.infrastructure.config.WebMvcConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.assertj.core.api.Assertions.assertThat;

/** BE-351: REST contract and role gate of the Push Credential endpoints (SUPER_ADMIN only), error codes. */
@WebMvcTest(controllers = PushCredentialController.class)
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("BE-351: PushCredentialController - SUPER_ADMIN, status bez sekretow, kody bledow")
class PushCredentialControllerMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableMethodSecurity(prePostEnabled = true)
    @Import({PushCredentialController.class, GlobalExceptionHandler.class, WebMvcConfig.class})
    static class MinimalBootConfig {
    }

    private static final UUID TENANT_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Autowired private MockMvc mockMvc;

    @MockitoBean private PushCredentialService service;

    private static PushCredentialStatus configured(String outcome) {
        return new PushCredentialStatus(PushCredentialStatus.State.CONFIGURED, Instant.parse("2026-12-23T10:00:00Z"),
                PushCredentialStatus.Account.TENANT, true, true, null, null, null, outcome);
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("GET jako SUPER_ADMIN: status, data i konto; bez SID-u i sekretu")
    void getStatus() throws Exception {
        when(service.getFcmStatus(TENANT_ID)).thenReturn(configured(null));

        String body = mockMvc.perform(get("/api/tenants/{id}/push-credentials", TENANT_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.platform").value("FCM"))
                .andExpect(jsonPath("$.status").value("CONFIGURED"))
                .andExpect(jsonPath("$.provisionedAt").value("2026-12-23T10:00:00Z"))
                .andExpect(jsonPath("$.account").value("TENANT"))
                .andExpect(jsonPath("$.publisherKeyConfigured").value(true))
                .andExpect(jsonPath("$.signingKeyConfigured").value(true))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContainIgnoringCase("sid").doesNotContainIgnoringCase("secret")
                .doesNotContainIgnoringCase("private");
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("PUT /fcm jako SUPER_ADMIN: wywoluje provisioning i zwraca outcome")
    void provision() throws Exception {
        when(service.provisionFcm(TENANT_ID)).thenReturn(configured("CREATED"));

        mockMvc.perform(put("/api/tenants/{id}/push-credentials/fcm", TENANT_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("CREATED"));

        verify(service).provisionFcm(TENANT_ID);
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("status ERROR niesie kod bledu, nie tresc bledu Twilio")
    void errorStatus() throws Exception {
        when(service.getFcmStatus(TENANT_ID)).thenReturn(new PushCredentialStatus(PushCredentialStatus.State.ERROR,
                null, PushCredentialStatus.Account.TENANT, true, true, "TWILIO_20003",
                Instant.parse("2026-12-23T11:00:00Z"), null, null));

        mockMvc.perform(get("/api/tenants/{id}/push-credentials", TENANT_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ERROR"))
                .andExpect(jsonPath("$.lastErrorCode").value("TWILIO_20003"))
                .andExpect(jsonPath("$.lastErrorAt").value("2026-12-23T11:00:00Z"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("ADMIN tenanta: 403 na GET i PUT, serwis niewywolany")
    void adminForbidden() throws Exception {
        mockMvc.perform(get("/api/tenants/{id}/push-credentials", TENANT_ID)).andExpect(status().isForbidden());
        mockMvc.perform(put("/api/tenants/{id}/push-credentials/fcm", TENANT_ID)).andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("brak klucza wydawcy: 409 z kodem PUSH_PUBLISHER_KEY_MISSING")
    void publisherKeyMissingIs409() throws Exception {
        when(service.provisionFcm(TENANT_ID))
                .thenThrow(new PushCredentialException(Code.PUSH_PUBLISHER_KEY_MISSING, "brak klucza"));

        mockMvc.perform(put("/api/tenants/{id}/push-credentials/fcm", TENANT_ID))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PUSH_PUBLISHER_KEY_MISSING"));
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("Twilio odrzuca: 502 z kodem PUSH_PROVISIONING_FAILED")
    void provisioningFailedIs502() throws Exception {
        when(service.provisionFcm(TENANT_ID))
                .thenThrow(new PushCredentialException(Code.PUSH_PROVISIONING_FAILED, "Twilio (TWILIO_20003)"));

        mockMvc.perform(put("/api/tenants/{id}/push-credentials/fcm", TENANT_ID))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("PUSH_PROVISIONING_FAILED"));
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("PUSH_NOT_CONFIGURED (sciezka aplikacji) mapowany na 409 z kodem")
    void pushNotConfiguredIs409() throws Exception {
        when(service.getFcmStatus(TENANT_ID))
                .thenThrow(new PushCredentialException(Code.PUSH_NOT_CONFIGURED, "brak"));

        mockMvc.perform(get("/api/tenants/{id}/push-credentials", TENANT_ID))
                .andExpect(status().isConflict())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("PUSH_NOT_CONFIGURED")));
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("UNKNOWN (odczyt statusu nieudany) niesie statusReadErrorCode, a nie lastErrorAt")
    void unknownStatus() throws Exception {
        when(service.getFcmStatus(TENANT_ID)).thenReturn(new PushCredentialStatus(PushCredentialStatus.State.UNKNOWN,
                null, PushCredentialStatus.Account.GLOBAL, true, false, null, null, "TWILIO_20003", null));

        mockMvc.perform(get("/api/tenants/{id}/push-credentials", TENANT_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNKNOWN"))
                .andExpect(jsonPath("$.statusReadErrorCode").value("TWILIO_20003"))
                .andExpect(jsonPath("$.signingKeyConfigured").value(false))
                .andExpect(jsonPath("$.lastErrorAt").doesNotExist());
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("rownolegle zakladanie: 409 PUSH_PROVISIONING_IN_PROGRESS")
    void provisioningInProgressIs409() throws Exception {
        when(service.provisionFcm(TENANT_ID))
                .thenThrow(new PushCredentialException(Code.PUSH_PROVISIONING_IN_PROGRESS, "trwa"));

        mockMvc.perform(put("/api/tenants/{id}/push-credentials/fcm", TENANT_ID))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PUSH_PROVISIONING_IN_PROGRESS"));
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("TWILIO_APIKEY_MISSING (sciezka tokenu mobilnego) mapowany na 404 z kodem jak token webowy")
    void apiKeyMissingIs404() throws Exception {
        when(service.getFcmStatus(TENANT_ID))
                .thenThrow(new PushCredentialException(Code.TWILIO_APIKEY_MISSING, "brak klucza API"));

        mockMvc.perform(get("/api/tenants/{id}/push-credentials", TENANT_ID))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TWILIO_APIKEY_MISSING"));
    }
}
