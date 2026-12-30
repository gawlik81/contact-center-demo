package com.contactcenter.domain.tenant;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.api.tenant.TenantController;
import com.contactcenter.domain.audit.AuditLogService;
import com.contactcenter.domain.email.EmailAccountConfig;
import com.contactcenter.domain.mobiledevice.MobileDeviceRevoker;
import com.contactcenter.domain.retention.RetentionPolicyService;
import com.contactcenter.domain.websocket.WebSocketSessionTerminator;
import com.contactcenter.infrastructure.config.WebMvcConfig;
import com.contactcenter.security.TenantContext;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * BE-465: no endpoint returning {@code TenantResponse} exposes secret keys of {@code tenant.config}, and a PATCH that
 * sends the filtered config back does not wipe them. Real controller and service; only the repository is a mock.
 */
@WebMvcTest(controllers = TenantController.class)
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("BE-465: sekrety z tenant.config nie wychodzą przez API tenantów")
class TenantConfigSecretsMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableMethodSecurity(prePostEnabled = true)
    @Import({TenantController.class, GlobalExceptionHandler.class, WebMvcConfig.class})
    static class MinimalBootConfig {

        @Bean
        TenantService tenantService(TenantRepository repository, TenantRowLock rowLock,
                                    WebSocketSessionTerminator terminator,
                                    TenantStatusGate gate, RetentionPolicyService retention, AuditLogService audit,
                                    ApplicationEventPublisher events, MobileDeviceRevoker revoker) {
            return new TenantServiceImpl(repository, rowLock, terminator, gate, retention, audit, events, revoker,
                    new SimpleMeterRegistry());
        }
    }

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String SECRET = "fake-encrypted-password";

    @Autowired private MockMvc mockMvc;

    @MockitoBean private TenantRepository repository;
    @MockitoBean private TenantRowLock rowLock;
    @MockitoBean private WebSocketSessionTerminator terminator;
    @MockitoBean private TenantStatusGate gate;
    @MockitoBean private RetentionPolicyService retention;
    @MockitoBean private AuditLogService audit;
    @MockitoBean private MobileDeviceRevoker revoker;
    @MockitoBean private AdminMetricsService adminMetrics;

    private Tenant tenant;

    @BeforeEach
    void setUp() {
        Map<String, Object> config = new HashMap<>(Map.of(
                "max_agents", 7, "max_queues", 3, "max_campaigns", 2, "timezone", "Europe/Warsaw",
                "twilio_phone_number", "+48100200300", "twilio_status_callback_url", "https://example.test/cb",
                "email_imap_host", "imap.example.test", "email_username", "box@example.test",
                "email_enabled", true, "email_password", SECRET));
        config.put("some_future_secret", SECRET); // not on the allowlist: hidden by default
        tenant = Tenant.builder().id(TENANT_ID).name("Acme").config(config).createdAt(Instant.now()).build();

        when(repository.findById(TENANT_ID)).thenReturn(Optional.of(tenant));
        when(repository.save(any(Tenant.class))).thenAnswer(invocation -> {
            Tenant saved = invocation.getArgument(0);
            if (saved.getId() == null) { // POST: show that the create response is filtered too
                saved.setId(TENANT_ID);
                saved.getConfig().put("email_password", SECRET);
            }
            return saved;
        });
        when(repository.findPageByOptionalFilters(any(), any(), any())).thenReturn(new PageImpl<>(List.of(tenant)));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    private static void as(String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "u", "p", List.of(new SimpleGrantedAuthority("ROLE_" + role))));
        TenantContext.setUserRole(role);
        if (!"SUPER_ADMIN".equals(role)) {
            TenantContext.setTenantId(TENANT_ID);
        }
    }

    private String call(String method, String path, String body, int expectedStatus) throws Exception {
        var builder = request(HttpMethod.valueOf(method), path);
        if (body != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        var response = mockMvc.perform(builder).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(expectedStatus);
        return response.getContentAsString();
    }

    private static void assertNoSecrets(String json) {
        assertThat(json).contains("max_agents")
                .doesNotContain("email_password", "some_future_secret", SECRET);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUPER_ADMIN", "ADMIN", "SUPERVISOR"})
    @DisplayName("GET i PATCH /config: bez sekretów, z polami niesekretnymi, sekret zostaje w bazie")
    void configEndpoints(String role) throws Exception {
        as(role);
        String path = "/api/tenants/" + TENANT_ID + "/config";

        String read = call("GET", path, null, 200);
        assertNoSecrets(read);
        assertThat(read).contains("\"max_queues\":3", "\"max_campaigns\":2", "Europe/Warsaw", "+48100200300",
                "https://example.test/cb", "imap.example.test", "box@example.test", "\"email_enabled\":true");

        assertNoSecrets(call("PATCH", path, "{\"twilioPhoneNumber\":\"+48999888777\"}", 200));
        assertThat(tenant.getConfig()).containsEntry("email_password", SECRET)
                .containsEntry("some_future_secret", SECRET);
    }

    @ParameterizedTest
    @CsvSource({
            "GET, '', 200, ",
            "GET, /{id}, 200, ",
            "PATCH, /{id}, 200, '{\"limits\":{\"max_agents\":9}}'",
            "POST, '', 201, '{\"name\":\"New tenant\"}'"
    })
    @DisplayName("endpointy SUPER_ADMIN: lista, szczegóły, PATCH, POST bez sekretów")
    void superAdminEndpoints(String method, String suffix, int status, String body) throws Exception {
        as("SUPER_ADMIN");

        assertNoSecrets(call(method, "/api/tenants" + suffix.replace("{id}", TENANT_ID.toString()), body, status));
    }

    @ParameterizedTest
    @CsvSource({
            "SUPER_ADMIN, mobile-ring-timeout, mobileRingTimeoutSeconds, 45",
            "ADMIN, mobile-ring-timeout, mobileRingTimeoutSeconds, 45",
            "SUPER_ADMIN, mobile-presence-max-silence, mobilePresenceMaxSilenceMinutes, 90",
            "ADMIN, mobile-presence-max-silence, mobilePresenceMaxSilenceMinutes, 90",
            "SUPER_ADMIN, mobile-after-contact-seconds, mobileAfterContactSeconds, 60",
            "ADMIN, mobile-after-contact-seconds, mobileAfterContactSeconds, 60"
    })
    @DisplayName("PATCH ustawień mobilnych: odpowiedź bez sekretów")
    void mobileSettingEndpoints(String role, String path, String field, int value) throws Exception {
        as(role);

        assertNoSecrets(call("PATCH", "/api/tenants/" + TENANT_ID + "/" + path,
                "{\"" + field + "\":" + value + "}", 200));
    }

    @Test
    @DisplayName("odesłanie odfiltrowanej odpowiedzi w PATCH nie kasuje zapisanych sekretów")
    void patchingTheFilteredResponseBackKeepsSecrets() throws Exception {
        as("SUPER_ADMIN");
        String tenantPath = "/api/tenants/" + TENANT_ID;
        String filtered = call("GET", tenantPath + "/config", null, 200);

        call("PATCH", tenantPath + "/config", filtered, 200);
        call("PATCH", tenantPath, filtered, 200);

        assertThat(tenant.getConfig()).containsEntry("email_password", SECRET)
                .containsEntry("some_future_secret", SECRET)
                .containsEntry("max_agents", 7);
    }

    @Test
    @DisplayName("lista publicznych kluczy obejmuje wszystkie klucze konfiguracji e-mail poza hasłem")
    void everyEmailKeyExceptThePasswordIsPublic() {
        EmailAccountConfig email = EmailAccountConfig.builder()
                .imapHost("h").smtpHost("h").username("u").password("p").build();

        assertThat(email.toTenantConfig().keySet())
                .filteredOn(key -> !TenantConfigSanitizer.isPublicKey(key))
                .containsExactly("email_password");
    }
}
