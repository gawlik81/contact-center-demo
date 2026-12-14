package com.contactcenter.api.plugin;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.domain.plugin.PluginCatalogQueryService;
import com.contactcenter.domain.plugin.PluginRegistrationService;
import com.contactcenter.domain.plugin.runtime.PluginActivationRefusedException;
import com.contactcenter.domain.plugin.runtime.PluginRuntimeManager;
import com.contactcenter.domain.plugin.runtime.PluginRuntimeSync;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real controller + real {@link GlobalExceptionHandler}: the HTTP contract of a failed enable. */
@DisplayName("PluginAdminController#enable - HTTP kontrakt przy odmowie aktywacji przez wtyczkę")
class PluginAdminControllerEnableMvcTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID INSTALLATION = UUID.randomUUID();

    private PluginRegistrationService registration;
    private PluginRuntimeManager runtime;
    private PluginRuntimeSync sync;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        registration = Mockito.mock(PluginRegistrationService.class);
        runtime = Mockito.mock(PluginRuntimeManager.class);
        sync = Mockito.mock(PluginRuntimeSync.class);
        PluginAdminController controller = new PluginAdminController(
                registration, runtime, Mockito.mock(PluginCatalogQueryService.class), sync);
        mockMvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
        TenantContext.setTenantId(TENANT);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("load() rzuca Refused -> 422 plugin-activation-refused, bez treści wyjątku wtyczki; enabled w DB nietknięte")
    void enableReturns422WhenPluginRefusesActivation() throws Exception {
        doThrow(new PluginActivationRefusedException(
                "onActivate() rzuciło wyjątek: Plugin wymaga konfiguracji 'crmUrlTemplate' (token=SECRET123)",
                new IllegalStateException("x")))
                .when(runtime).load(TENANT, INSTALLATION);

        mockMvc.perform(post("/api/supervisor/plugins/installations/{id}/enable", INSTALLATION)
                        .accept(org.springframework.http.MediaType.APPLICATION_JSON))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.type").value(endsWith("plugin-activation-refused")))
                .andExpect(content().string(not(containsString("crmUrlTemplate"))))
                .andExpect(content().string(not(containsString("SECRET123"))));

        verify(registration, never()).enable(any(), any());
        verify(sync, never()).installationChanged(any(), any());
    }
}
