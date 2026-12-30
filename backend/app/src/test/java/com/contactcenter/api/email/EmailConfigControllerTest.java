package com.contactcenter.api.email;

import com.contactcenter.api.email.dto.EmailConfigRequest;
import com.contactcenter.api.email.dto.EmailConfigResponse;
import com.contactcenter.domain.email.EmailEncryptionService;
import com.contactcenter.domain.email.EmailMessageService;
import com.contactcenter.domain.email.EmailPollingService;
import com.contactcenter.domain.email.EmailSendService;
import com.contactcenter.domain.idempotency.IdempotencyService;
import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * BE-465: {@code PUT /api/email/config} passes to the service only the keys it changes and the keys it removes.
 * Controller methods are called directly, as in {@link EmailControllerTest}.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("EmailController – zapis konfiguracji email (BE-465)")
class EmailConfigControllerTest {

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID QUEUE_ID = UUID.fromString("44444444-4444-4444-4444-444444444444");

    @Mock private EmailMessageService emailMessageService;
    @Mock private EmailSendService emailSendService;
    @Mock private TenantService tenantService;
    @Mock private EmailEncryptionService encryptionService;
    @Mock private EmailPollingService emailPollingService;
    @Mock private IdempotencyService idempotencyService;

    @Captor private ArgumentCaptor<Map<String, Object>> changes;
    @Captor private ArgumentCaptor<Set<String>> removedKeys;

    private EmailController controller;
    private MockedStatic<TenantContext> tenantContextMock;

    @BeforeEach
    void setUp() {
        controller = new EmailController(
                emailMessageService, emailSendService, tenantService, encryptionService, emailPollingService, idempotencyService);
        tenantContextMock = mockStatic(TenantContext.class);
        tenantContextMock.when(TenantContext::getTenantId).thenReturn(TENANT_ID);
        Tenant tenant = Tenant.builder()
                .config(new HashMap<>(Map.of("email_password", "stored-encrypted", "max_agents", 5)))
                .build();
        when(tenantService.findTenantEntity(TENANT_ID)).thenReturn(Optional.of(tenant));
    }

    @AfterEach
    void tearDown() {
        tenantContextMock.close();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   "})
    @DisplayName("puste hasło nie trafia do zmian, a zapisane jest nadal zgłaszane")
    void blankPasswordIsNotWritten(String password) {
        EmailConfigResponse response = save(password, null);

        assertThat(changes.getValue()).doesNotContainKeys("email_password", "max_agents");
        assertThat(response.hasPassword()).isTrue();
        verifyNoInteractions(encryptionService);
    }

    @Test
    @DisplayName("nowe hasło jest zapisywane zaszyfrowane")
    void newPasswordIsWrittenEncrypted() {
        when(encryptionService.encrypt("fake-password")).thenReturn("fake-encrypted");

        EmailConfigResponse response = save("fake-password", null);

        assertThat(changes.getValue())
                .containsEntry("email_password", "fake-encrypted")
                .doesNotContainValue("fake-password");
        assertThat(response.hasPassword()).isTrue();
    }

    @Test
    @DisplayName("brak domyślnej kolejki usuwa klucz")
    void missingDefaultQueueRemovesTheKey() {
        EmailConfigResponse response = save(null, null);

        assertThat(removedKeys.getValue()).containsExactly("email_default_queue_id");
        assertThat(changes.getValue()).doesNotContainKey("email_default_queue_id");
        assertThat(response.defaultQueueId()).isNull();
    }

    @Test
    @DisplayName("ustawiona domyślna kolejka trafia do zmian")
    void defaultQueueIsWritten() {
        EmailConfigResponse response = save(null, QUEUE_ID);

        assertThat(changes.getValue())
                .containsEntry("email_default_queue_id", QUEUE_ID.toString())
                .containsEntry("email_enabled", true);
        assertThat(removedKeys.getValue()).isEmpty();
        assertThat(response.defaultQueueId()).isEqualTo(QUEUE_ID);
    }

    private EmailConfigResponse save(String password, UUID defaultQueueId) {
        EmailConfigResponse response = controller.updateConfig(new EmailConfigRequest(
                "imap.example.test", 993, true, "smtp.example.test", 587, true,
                "support@example.test", password, 60, true, defaultQueueId)).getBody();
        verify(tenantService).updateTenantConfig(eq(TENANT_ID), changes.capture(), removedKeys.capture());
        return response;
    }
}
