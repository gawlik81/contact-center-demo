package com.contactcenter.domain.tenant;

import com.contactcenter.domain.exception.BusinessValidationException;
import com.contactcenter.api.supervisor.twilio.dto.TenantTwilioConfigRequest;
import com.contactcenter.api.supervisor.twilio.dto.TenantTwilioConfigResponse;
import com.contactcenter.api.supervisor.twilio.dto.TwilioConnectionTestResult;
import com.contactcenter.domain.exception.ResourceNotFoundException;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@DisplayName("TenantTwilioConfigService – logika biznesowa")
@ExtendWith(MockitoExtension.class)
class TenantTwilioConfigServiceTest {

    private static final UUID TENANT_ID = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final String VALID_ACCOUNT_SID = "AC" + "aabbccddeeff00112233445566778899";
    private static final String VALID_AUTH_TOKEN = "auth-token-secret-value";
    private static final String VALID_PHONE = "+48221234567";

    @Mock
    private TenantTwilioConfigRepository configRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private PushCredentialErrorStore pushCredentialErrorStore;

    @InjectMocks
    private TenantTwilioConfigServiceImpl service;

    // =========================================================================
    // saveConfig()
    // =========================================================================

    @Nested
    @DisplayName("saveConfig() – upsert z walidacją")
    class SaveConfigTests {

        @Test
        @DisplayName("tworzy nowy rekord gdy nie istnieje")
        void saveConfig_noExisting_createsNew() {
            when(configRepository.findByTenantIdForUpdate(TENANT_ID)).thenReturn(Optional.empty());
            when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            TenantTwilioConfigRequest request = new TenantTwilioConfigRequest(
                    VALID_ACCOUNT_SID, VALID_AUTH_TOKEN, null, null, null, VALID_PHONE, null);

            TenantTwilioConfigResponse response = service.saveConfig(TENANT_ID, request);

            assertThat(response.accountSid()).isEqualTo(VALID_ACCOUNT_SID);
            assertThat(response.authToken()).contains("●●●●");
            verify(configRepository).save(any(TenantTwilioConfig.class));
        }

        @Test
        @DisplayName("aktualizuje istniejący rekord (upsert)")
        void saveConfig_existing_updates() {
            TenantTwilioConfig existing = TenantTwilioConfig.builder()
                    .configId(UUID.randomUUID())
                    .tenantId(TENANT_ID)
                    .accountSid("ACold")
                    .authToken("old-token")
                    .build();
            when(configRepository.findByTenantIdForUpdate(TENANT_ID)).thenReturn(Optional.of(existing));
            when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            TenantTwilioConfigRequest request = new TenantTwilioConfigRequest(
                    VALID_ACCOUNT_SID, VALID_AUTH_TOKEN, null, null, null, null, null);

            service.saveConfig(TENANT_ID, request);

            assertThat(existing.getAccountSid()).isEqualTo(VALID_ACCOUNT_SID);
        }

        @Test
        @DisplayName("publikuje TwilioConfigChangedEvent po zapisie")
        void saveConfig_publishesChangedEvent() {
            when(configRepository.findByTenantIdForUpdate(TENANT_ID)).thenReturn(Optional.empty());
            when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            service.saveConfig(TENANT_ID, new TenantTwilioConfigRequest(
                    VALID_ACCOUNT_SID, VALID_AUTH_TOKEN, null, null, null, null, null));

            ArgumentCaptor<TwilioConfigChangedEvent> captor =
                    ArgumentCaptor.forClass(TwilioConfigChangedEvent.class);
            verify(eventPublisher).publishEvent(captor.capture());
            assertThat(captor.getValue().tenantId()).isEqualTo(TENANT_ID);
        }

        @Test
        @DisplayName("rzuca BusinessValidationException dla niepoprawnego accountSid")
        void saveConfig_invalidAccountSid_throwsBusinessValidationException() {
            TenantTwilioConfigRequest request = new TenantTwilioConfigRequest(
                    "INVALID-SID", VALID_AUTH_TOKEN, null, null, null, null, null);

            assertThatThrownBy(() -> service.saveConfig(TENANT_ID, request))
                    .isInstanceOf(BusinessValidationException.class)
                    .hasMessageContaining("Account SID");
        }

        @Test
        @DisplayName("rzuca BusinessValidationException dla niepoprawnego phoneNumber")
        void saveConfig_invalidPhoneNumber_throwsBusinessValidationException() {
            TenantTwilioConfigRequest request = new TenantTwilioConfigRequest(
                    VALID_ACCOUNT_SID, VALID_AUTH_TOKEN, null, null, null, "not-e164", null);

            assertThatThrownBy(() -> service.saveConfig(TENANT_ID, request))
                    .isInstanceOf(BusinessValidationException.class)
                    .hasMessageContaining("E.164");
        }

        @Test
        @DisplayName("akceptuje null phoneNumber (pole opcjonalne)")
        void saveConfig_nullPhoneNumber_accepted() {
            when(configRepository.findByTenantIdForUpdate(TENANT_ID)).thenReturn(Optional.empty());
            when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            assertThatNoException().isThrownBy(() ->
                    service.saveConfig(TENANT_ID, new TenantTwilioConfigRequest(
                            VALID_ACCOUNT_SID, VALID_AUTH_TOKEN, null, null, null, null, null)));
        }
    }

    // =========================================================================
    // BE-351: zmiana konta Twilio czysci Push Credential
    // =========================================================================

    @Nested
    @DisplayName("BE-351: tylko zmiana Account SID czysci SID i date Push Credential (decyzja D1)")
    class PushCredentialInvalidation {

        private static final String OTHER_ACCOUNT_SID = "AC" + "11223344556677889900aabbccddeeff";

        private TenantTwilioConfig provisioned() {
            TenantTwilioConfig config = TenantTwilioConfig.builder()
                    .configId(UUID.randomUUID()).tenantId(TENANT_ID)
                    .accountSid(VALID_ACCOUNT_SID).authToken(VALID_AUTH_TOKEN)
                    .apiKeySid("SK" + "a".repeat(32)).apiKeySecret("fake-api-secret")
                    .pushCredentialSidFcm("CR" + "b".repeat(32))
                    .pushCredentialsProvisionedAt(java.time.Instant.parse("2026-12-20T10:00:00Z"))
                    .build();
            when(configRepository.findByTenantIdForUpdate(TENANT_ID)).thenReturn(Optional.of(config));
            when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
            return config;
        }

        private void save(String accountSid, String authToken, String apiKeySid, String apiKeySecret, String phone) {
            service.saveConfig(TENANT_ID, new TenantTwilioConfigRequest(
                    accountSid, authToken, apiKeySid, apiKeySecret, null, phone, null));
        }

        private void assertCleared(TenantTwilioConfig c) {
            assertThat(c.getPushCredentialSidFcm()).isNull();
            assertThat(c.getPushCredentialsProvisionedAt()).isNull();
        }

        private void assertKept(TenantTwilioConfig c) {
            assertThat(c.getPushCredentialSidFcm()).isEqualTo("CR" + "b".repeat(32));
            assertThat(c.getPushCredentialsProvisionedAt()).isNotNull();
        }

        @Test
        @DisplayName("inny Account SID: obie kolumny wyczyszczone razem (para spelnia CHECK both-or-none)")
        void accountSidChangeClearsPair() {
            TenantTwilioConfig config = provisioned();

            save(OTHER_ACCOUNT_SID, "", "SK" + "a".repeat(32), "", null);

            assertCleared(config);
        }

        @Test
        @DisplayName("D1: rotacja sekretu w tym samym koncie (token, API key SID, sekret API key) zachowuje pare")
        void secretRotationKeepsPair() {
            TenantTwilioConfig config = provisioned();
            save(VALID_ACCOUNT_SID, "", "SK" + "c".repeat(32), "", null);
            assertKept(config);

            TenantTwilioConfig second = provisioned();
            save(VALID_ACCOUNT_SID, "new-auth-token", "SK" + "a".repeat(32), "", null);
            assertKept(second);
            assertThat(second.getAuthToken()).isEqualTo("new-auth-token");

            TenantTwilioConfig third = provisioned();
            save(VALID_ACCOUNT_SID, "", "SK" + "a".repeat(32), "new-api-secret", null);
            assertKept(third);
            assertThat(third.getApiKeySecret()).isEqualTo("new-api-secret");
        }

        @Test
        @DisplayName("zmiana poswiadczen (nie samego numeru) kasuje zapamietany blad provisioningu; zmiana numeru nie")
        void credentialChangeForgetsRememberedError() {
            provisioned();
            save(VALID_ACCOUNT_SID, "", "SK" + "a".repeat(32), "", "+48221234567");
            verify(pushCredentialErrorStore, never()).clear(any());

            save(VALID_ACCOUNT_SID, "new-auth-token", "SK" + "a".repeat(32), "", null);
            verify(pushCredentialErrorStore).clear(TENANT_ID);
        }

        @Test
        @DisplayName("te same poswiadczenia (puste sekrety = zachowaj; identyczne wartosci) i zmiana tylko numeru: bez czyszczenia")
        void unchangedAccountKeepsPair() {
            TenantTwilioConfig config = provisioned();

            save(VALID_ACCOUNT_SID, "", "SK" + "a".repeat(32), "", "+48221234567");
            assertKept(config);

            save(VALID_ACCOUNT_SID, VALID_AUTH_TOKEN, "SK" + "a".repeat(32), "fake-api-secret", null);
            assertKept(config);
        }

        @Test
        @DisplayName("czyszczenie w tym samym zapisie: encja zapisana raz, z wyzerowana para")
        void clearedInTheSameSave() {
            provisioned();

            save(OTHER_ACCOUNT_SID, "", "SK" + "a".repeat(32), "", null);

            ArgumentCaptor<TenantTwilioConfig> saved = ArgumentCaptor.forClass(TenantTwilioConfig.class);
            verify(configRepository, times(1)).save(saved.capture());
            assertCleared(saved.getValue());
        }
    }

    // =========================================================================
    // getConfig() – masking
    // =========================================================================

    @Nested
    @DisplayName("getConfig() – masking wrażliwych pól")
    class GetConfigTests {

        @Test
        @DisplayName("zwraca empty gdy brak konfiguracji")
        void getConfig_noConfig_returnsEmpty() {
            when(configRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());

            assertThat(service.getConfig(TENANT_ID)).isEmpty();
        }

        @Test
        @DisplayName("maskuje authToken w response")
        void getConfig_masksAuthToken() {
            TenantTwilioConfig config = TenantTwilioConfig.builder()
                    .configId(UUID.randomUUID())
                    .tenantId(TENANT_ID)
                    .accountSid(VALID_ACCOUNT_SID)
                    .authToken("super-secret-token-a3f2")
                    .build();
            when(configRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.of(config));

            TenantTwilioConfigResponse response = service.getConfig(TENANT_ID).orElseThrow();

            assertThat(response.authToken()).doesNotContain("super-secret-token");
            assertThat(response.authToken()).endsWith("a3f2");
            assertThat(response.authToken()).contains("●");
        }

        @Test
        @DisplayName("maskuje apiKeySecret w response")
        void getConfig_masksApiKeySecret() {
            TenantTwilioConfig config = TenantTwilioConfig.builder()
                    .configId(UUID.randomUUID())
                    .tenantId(TENANT_ID)
                    .accountSid(VALID_ACCOUNT_SID)
                    .authToken("token")
                    .apiKeySecret("my-secret-key-xyz9")
                    .build();
            when(configRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.of(config));

            TenantTwilioConfigResponse response = service.getConfig(TENANT_ID).orElseThrow();

            assertThat(response.apiKeySecret()).endsWith("xyz9");
            assertThat(response.apiKeySecret()).contains("●");
        }
    }

    // =========================================================================
    // getDecryptedConfig()
    // =========================================================================

    @Nested
    @DisplayName("getDecryptedConfig() – plaintext dla adapterów")
    class GetDecryptedConfigTests {

        @Test
        @DisplayName("zwraca plaintext authToken (nie maskowany)")
        void getDecryptedConfig_returnsPlaintext() {
            TenantTwilioConfig config = TenantTwilioConfig.builder()
                    .configId(UUID.randomUUID())
                    .tenantId(TENANT_ID)
                    .accountSid(VALID_ACCOUNT_SID)
                    .authToken("plaintext-secret")
                    .build();
            when(configRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.of(config));

            TenantTwilioConfigDecrypted decrypted = service.getDecryptedConfig(TENANT_ID).orElseThrow();

            assertThat(decrypted.authToken()).isEqualTo("plaintext-secret");
            assertThat(decrypted.accountSid()).isEqualTo(VALID_ACCOUNT_SID);
        }
    }

    // =========================================================================
    // deleteConfig()
    // =========================================================================

    @Nested
    @DisplayName("deleteConfig() – usuwanie z eventem")
    class DeleteConfigTests {

        @Test
        @DisplayName("usuwa rekord i publikuje event")
        void deleteConfig_deletesAndPublishesEvent() {
            TenantTwilioConfig config = TenantTwilioConfig.builder()
                    .configId(UUID.randomUUID())
                    .tenantId(TENANT_ID)
                    .accountSid(VALID_ACCOUNT_SID)
                    .authToken("token")
                    .build();
            when(configRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.of(config));

            service.deleteConfig(TENANT_ID);

            verify(configRepository).delete(config);
            verify(eventPublisher).publishEvent(any(TwilioConfigChangedEvent.class));
        }

        @Test
        @DisplayName("rzuca ResourceNotFoundException gdy brak konfiguracji")
        void deleteConfig_noConfig_throwsResourceNotFoundException() {
            when(configRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.deleteConfig(TENANT_ID))
                    .isInstanceOf(ResourceNotFoundException.class);
        }
    }

    // =========================================================================
    // testConnection() – bez prawdziwego Twilio (mockujemy tylko brak konfiguracji)
    // =========================================================================

    @Nested
    @DisplayName("testConnection() – obsługa braku konfiguracji")
    class TestConnectionTests {

        @Test
        @DisplayName("zwraca success=false gdy brak konfiguracji (nie rzuca wyjątku)")
        void testConnection_noConfig_returnsFalse() {
            when(configRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());

            TwilioConnectionTestResult result = service.testConnection(TENANT_ID);

            assertThat(result.success()).isFalse();
            assertThat(result.message()).isNotBlank();
            assertThat(result.testedAt()).isNotNull();
        }
    }
}
