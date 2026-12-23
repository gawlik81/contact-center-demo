package com.contactcenter.domain.tenant;

import com.contactcenter.domain.audit.AuditLogEvent;
import com.contactcenter.domain.audit.AuditLogService;
import com.contactcenter.domain.exception.PushCredentialException;
import com.contactcenter.domain.exception.PushCredentialException.Code;
import com.contactcenter.domain.exception.TwilioApiException;
import com.contactcenter.domain.tenant.PushCredentialGateway.RemoteCredential;
import com.contactcenter.infrastructure.config.MobilePushProperties;
import com.contactcenter.infrastructure.config.TwilioProperties;
import com.contactcenter.security.TenantContext;
import com.twilio.exception.ApiConnectionException;
import com.twilio.exception.ApiException;
import com.twilio.http.TwilioRestClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** BE-351: provisioning logic with a mocked Twilio gateway (no network, no real secrets). */
@DisplayName("BE-351: PushCredentialService - provisioning, status, sciezka aplikacji")
class PushCredentialServiceTest {

    private static final UUID TENANT_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID ACTOR_TENANT = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID ACTOR = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final String FRIENDLY = "contact-center-agent-fcm";
    /** Obviously fake, structurally valid service-account JSON (the marker proves it never leaks). */
    private static final String SECRET_MARKER = "FAKE-PRIVATE-KEY-MARKER-DO-NOT-LEAK";
    private static final String FAKE_KEY_JSON = "{\"type\":\"service_account\",\"project_id\":\"fake-project\","
            + "\"private_key\":\"-----BEGIN PRIVATE KEY-----\\n" + SECRET_MARKER + "\\n-----END PRIVATE KEY-----\\n\","
            + "\"client_email\":\"fake@fake-project.iam.example.invalid\"}";
    private static final String SID_OLD = "CRoldoldoldoldoldoldoldoldoldoldold0";
    private static final String SID_NEW = "CRnewnewnewnewnewnewnewnewnewnewnew0";

    private TenantTwilioConfigRepository configRepository;
    private TenantRepository tenantRepository;
    private PushCredentialGateway gateway;
    private PushCredentialErrorStore errorStore;
    private AuditLogService auditLogService;
    private MobilePushProperties pushProperties;
    private TwilioProperties twilioProperties;
    private PushCredentialServiceImpl service;

    @BeforeEach
    void setUp() {
        configRepository = mock(TenantTwilioConfigRepository.class);
        tenantRepository = mock(TenantRepository.class);
        gateway = mock(PushCredentialGateway.class);
        errorStore = mock(PushCredentialErrorStore.class);
        auditLogService = mock(AuditLogService.class);
        pushProperties = new MobilePushProperties();
        pushProperties.setServiceAccountKey(FAKE_KEY_JSON);
        twilioProperties = new TwilioProperties();
        when(tenantRepository.existsById(TENANT_ID)).thenReturn(true);
        when(errorStore.find(any())).thenReturn(Optional.empty());

        service = new PushCredentialServiceImpl(configRepository, tenantRepository, gateway, pushProperties,
                twilioProperties, new FcmServiceAccountValidator(JsonMapper.builder().build()), errorStore,
                auditLogService, mock(PlatformTransactionManager.class));

        TenantContext.setTenantId(ACTOR_TENANT);
        TenantContext.setUserId(ACTOR);
        TenantContext.setUserRole("SUPER_ADMIN");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static TenantTwilioConfig tenantConfig(String sid, Instant at) {
        return TenantTwilioConfig.builder().configId(UUID.randomUUID()).tenantId(TENANT_ID)
                .accountSid("AC" + "0".repeat(32)).authToken("fake-auth-token")
                .pushCredentialSidFcm(sid).pushCredentialsProvisionedAt(at).build();
    }

    private void tenantHasConfig(TenantTwilioConfig config) {
        when(configRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.of(config));
    }

    // ----------------------------------------------------------------- authorization & publisher key

    @Test
    @DisplayName("nie-SUPER_ADMIN (ADMIN, brak roli): AccessDenied, Twilio i baza nietkniete")
    void onlySuperAdmin() {
        for (String role : new String[]{"ADMIN", "SUPERVISOR", "AGENT", null}) {
            TenantContext.clear();
            if (role != null) {
                TenantContext.setUserRole(role);
            }
            assertThatThrownBy(() -> service.provisionFcm(TENANT_ID)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> service.getFcmStatus(TENANT_ID)).isInstanceOf(AccessDeniedException.class);
        }
        verifyNoInteractions(gateway, configRepository, auditLogService);
    }

    @Test
    @DisplayName("brak klucza wydawcy w srodowisku: PUSH_PUBLISHER_KEY_MISSING, Twilio nietkniete")
    void publisherKeyMissing() {
        pushProperties.setServiceAccountKey("  ");

        assertThatThrownBy(() -> service.provisionFcm(TENANT_ID))
                .isInstanceOfSatisfying(PushCredentialException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.PUSH_PUBLISHER_KEY_MISSING));
        verifyNoInteractions(gateway);
    }

    @Test
    @DisplayName("niepoprawny klucz (nie JSON / zly typ / brak pola): PUSH_PUBLISHER_KEY_INVALID, komunikat bez wartosci")
    void publisherKeyInvalid() {
        String leakyGarbage = "{not json " + SECRET_MARKER;
        for (String bad : List.of(leakyGarbage, "[1,2]", "{\"type\":\"authorized_user\"}",
                "{\"type\":\"service_account\",\"project_id\":\"p\",\"client_email\":\"a@b\"}",
                "{\"type\":\"service_account\",\"project_id\":\"p\",\"client_email\":\"a@b\",\"private_key\":\"x\"}")) {
            pushProperties.setServiceAccountKey(bad);
            assertThatThrownBy(() -> service.provisionFcm(TENANT_ID))
                    .isInstanceOfSatisfying(PushCredentialException.class, e -> {
                        assertThat(e.getCode()).isEqualTo(Code.PUSH_PUBLISHER_KEY_INVALID);
                        assertThat(e.getMessage()).doesNotContain(SECRET_MARKER);
                    });
        }
        verifyNoInteractions(gateway);
    }

    @Test
    @DisplayName("nieistniejacy tenant: ResourceNotFoundException")
    void unknownTenant() {
        UUID unknown = UUID.randomUUID();
        when(tenantRepository.existsById(unknown)).thenReturn(false);

        assertThatThrownBy(() -> service.provisionFcm(unknown))
                .isInstanceOf(com.contactcenter.domain.exception.ResourceNotFoundException.class);
        verifyNoInteractions(gateway);
    }

    // ----------------------------------------------------------------- tenant account

    @Test
    @DisplayName("pierwsze zalozenie w koncie tenanta: tworzy, zapisuje SID i date, status CONFIGURED, outcome CREATED")
    void firstProvisioningCreatesAndStoresPair() {
        TenantTwilioConfig config = tenantConfig(null, null);
        tenantHasConfig(config);
        when(gateway.findFcm(any(), eq(FRIENDLY))).thenReturn(Optional.empty());
        when(gateway.createFcm(any(), eq(FRIENDLY), eq(FAKE_KEY_JSON)))
                .thenReturn(new RemoteCredential(SID_NEW, Instant.now()));

        PushCredentialStatus status = service.provisionFcm(TENANT_ID);

        verify(configRepository).save(config);
        assertThat(config.getPushCredentialSidFcm()).isEqualTo(SID_NEW);
        assertThat(config.getPushCredentialsProvisionedAt()).isNotNull();
        assertThat(status.state()).isEqualTo(PushCredentialStatus.State.CONFIGURED);
        assertThat(status.account()).isEqualTo(PushCredentialStatus.Account.TENANT);
        assertThat(status.outcome()).isEqualTo("CREATED");
        assertThat(status.provisionedAt()).isEqualTo(config.getPushCredentialsProvisionedAt());
        verify(errorStore).clear(TENANT_ID);
    }

    @Test
    @DisplayName("idempotencja: drugie wywolanie ze znanym SID aktualizuje (nie tworzy), SID bez zmian")
    void secondCallUpdatesInPlace() {
        Instant first = Instant.parse("2026-12-01T00:00:00Z");
        TenantTwilioConfig config = tenantConfig(SID_OLD, first);
        tenantHasConfig(config);
        when(gateway.updateFcm(any(), eq(SID_OLD), eq(FRIENDLY), eq(FAKE_KEY_JSON)))
                .thenReturn(new RemoteCredential(SID_OLD, Instant.now()));

        PushCredentialStatus status = service.provisionFcm(TENANT_ID);

        verify(gateway, never()).createFcm(any(), anyString(), anyString());
        verify(gateway, never()).findFcm(any(), anyString());
        assertThat(config.getPushCredentialSidFcm()).isEqualTo(SID_OLD);
        assertThat(config.getPushCredentialsProvisionedAt()).isAfter(first);
        assertThat(status.outcome()).isEqualTo("UPDATED");
    }

    @Test
    @DisplayName("brak zapisanego SID, ale poswiadczenie o tej nazwie juz jest w koncie: aktualizacja, bez duplikatu")
    void adoptsExistingCredentialByFriendlyName() {
        TenantTwilioConfig config = tenantConfig(null, null);
        tenantHasConfig(config);
        when(gateway.findFcm(any(), eq(FRIENDLY))).thenReturn(Optional.of(new RemoteCredential(SID_OLD, null)));
        when(gateway.updateFcm(any(), eq(SID_OLD), eq(FRIENDLY), eq(FAKE_KEY_JSON)))
                .thenReturn(new RemoteCredential(SID_OLD, Instant.now()));

        service.provisionFcm(TENANT_ID);

        verify(gateway, never()).createFcm(any(), anyString(), anyString());
        assertThat(config.getPushCredentialSidFcm()).isEqualTo(SID_OLD);
    }

    @Test
    @DisplayName("zapisany SID nie istnieje juz w Twilio (404): szukanie po nazwie, potem utworzenie; nigdy usuwanie")
    void vanishedSidFallsBackToDiscoveryThenCreate() {
        TenantTwilioConfig config = tenantConfig(SID_OLD, Instant.now());
        tenantHasConfig(config);
        when(gateway.updateFcm(any(), eq(SID_OLD), anyString(), anyString()))
                .thenThrow(new ApiException("not found", 20404, null, 404, null));
        when(gateway.findFcm(any(), eq(FRIENDLY))).thenReturn(Optional.empty());
        when(gateway.createFcm(any(), eq(FRIENDLY), eq(FAKE_KEY_JSON)))
                .thenReturn(new RemoteCredential(SID_NEW, Instant.now()));

        PushCredentialStatus status = service.provisionFcm(TENANT_ID);

        assertThat(config.getPushCredentialSidFcm()).isEqualTo(SID_NEW);
        assertThat(status.outcome()).isEqualTo("CREATED");
    }

    @Test
    @DisplayName("Twilio odrzuca: PUSH_PROVISIONING_FAILED, nic nie zapisane, blad zapamietany jako kod, audyt bez sekretu")
    void twilioFailureKeepsStateAndLeaksNothing() {
        TenantTwilioConfig config = tenantConfig(null, null);
        tenantHasConfig(config);
        when(gateway.findFcm(any(), anyString())).thenReturn(Optional.empty());
        when(gateway.createFcm(any(), anyString(), anyString())).thenThrow(
                new ApiException("Bad request quoting " + SECRET_MARKER, 20003, null, 400, null));

        assertThatThrownBy(() -> service.provisionFcm(TENANT_ID))
                .isInstanceOfSatisfying(PushCredentialException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(Code.PUSH_PROVISIONING_FAILED);
                    assertThat(e.getMessage()).contains("TWILIO_20003").doesNotContain(SECRET_MARKER);
                    assertThat(e.getCause()).isNull();
                });

        verify(configRepository, never()).save(any());
        assertThat(config.getPushCredentialSidFcm()).isNull();
        verify(errorStore).record(TENANT_ID, "TWILIO_20003");
        ArgumentCaptor<AuditLogEvent> audit = ArgumentCaptor.forClass(AuditLogEvent.class);
        verify(auditLogService).publishAuditEvent(audit.capture());
        assertThat(audit.getValue().action()).isEqualTo("TENANT_PUSH_CREDENTIAL_PROVISIONING_FAILED");
        assertThat(audit.getValue().newValue()).contains("TWILIO_20003").doesNotContain(SECRET_MARKER);
    }

    @Test
    @DisplayName("brak odpowiedzi Twilio (ApiConnectionException): PUSH_PROVISIONING_FAILED z TWILIO_NO_RESPONSE")
    void noResponseFromTwilio() {
        tenantHasConfig(tenantConfig(null, null));
        when(gateway.findFcm(any(), anyString())).thenThrow(new ApiConnectionException("timeout"));

        assertThatThrownBy(() -> service.provisionFcm(TENANT_ID))
                .isInstanceOfSatisfying(PushCredentialException.class,
                        e -> assertThat(e.getMessage()).contains("TWILIO_NO_RESPONSE"));
        verify(errorStore).record(TENANT_ID, "TWILIO_NO_RESPONSE");
    }

    @Test
    @DisplayName("udane zalozenie: audyt TENANT_PUSH_CREDENTIAL_PROVISIONED bez sekretu i bez SID; aktor z kontekstu")
    void successAuditHasNoSecret() {
        tenantHasConfig(tenantConfig(null, null));
        when(gateway.findFcm(any(), anyString())).thenReturn(Optional.empty());
        when(gateway.createFcm(any(), anyString(), anyString())).thenReturn(new RemoteCredential(SID_NEW, null));

        service.provisionFcm(TENANT_ID);

        ArgumentCaptor<AuditLogEvent> audit = ArgumentCaptor.forClass(AuditLogEvent.class);
        verify(auditLogService).publishAuditEvent(audit.capture());
        AuditLogEvent event = audit.getValue();
        assertThat(event.action()).isEqualTo("TENANT_PUSH_CREDENTIAL_PROVISIONED");
        assertThat(event.entityId()).isEqualTo(TENANT_ID);
        assertThat(event.userId()).isEqualTo(ACTOR);
        assertThat(event.tenantId()).isEqualTo(ACTOR_TENANT);
        assertThat(event.newValue()).doesNotContain(SECRET_MARKER, SID_NEW, "private_key");
        assertThat(event.oldValue()).isNull();
    }

    @Test
    @DisplayName("po provisioningu kontekst wywolujacego (tenant, rola) jest przywrocony")
    void callerContextIsRestored() {
        tenantHasConfig(tenantConfig(null, null));
        when(gateway.findFcm(any(), anyString())).thenReturn(Optional.empty());
        when(gateway.createFcm(any(), anyString(), anyString())).thenReturn(new RemoteCredential(SID_NEW, null));

        service.provisionFcm(TENANT_ID);

        assertThat(TenantContext.getTenantId()).isEqualTo(ACTOR_TENANT);
        assertThat(TenantContext.getUserRole()).isEqualTo("SUPER_ADMIN");
    }

    @Test
    @DisplayName("konto tenanta zmienione w trakcie: PUSH_TENANT_ACCOUNT_CHANGED, SID nie zapisany")
    void accountChangedDuringProvisioning() {
        TenantTwilioConfig before = tenantConfig(null, null);
        TenantTwilioConfig after = tenantConfig(null, null);
        after.setAccountSid("AC" + "1".repeat(32));
        when(configRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.of(before), Optional.of(after));
        when(gateway.findFcm(any(), anyString())).thenReturn(Optional.empty());
        when(gateway.createFcm(any(), anyString(), anyString())).thenReturn(new RemoteCredential(SID_NEW, null));

        assertThatThrownBy(() -> service.provisionFcm(TENANT_ID))
                .isInstanceOfSatisfying(PushCredentialException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.PUSH_TENANT_ACCOUNT_CHANGED));
        verify(configRepository, never()).save(any());
        assertThat(after.getPushCredentialSidFcm()).isNull();
    }

    // ----------------------------------------------------------------- global fallback

    @Test
    @DisplayName("tenant bez wlasnej konfiguracji: poswiadczenie w globalnym koncie, nic nie zapisane w tenant_twilio_config")
    void globalFallbackAccount() {
        twilioProperties.setAccountSid("AC" + "9".repeat(32));
        twilioProperties.setAuthToken("fake-global-token");
        when(configRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());
        when(gateway.findFcm(any(), eq(FRIENDLY))).thenReturn(Optional.empty());
        when(gateway.createFcm(any(), eq(FRIENDLY), eq(FAKE_KEY_JSON)))
                .thenReturn(new RemoteCredential(SID_NEW, Instant.parse("2026-12-23T09:00:00Z")));

        PushCredentialStatus status = service.provisionFcm(TENANT_ID);

        verify(configRepository, never()).save(any());
        assertThat(status.account()).isEqualTo(PushCredentialStatus.Account.GLOBAL);
        assertThat(status.state()).isEqualTo(PushCredentialStatus.State.CONFIGURED);
        assertThat(status.provisionedAt()).isEqualTo(Instant.parse("2026-12-23T09:00:00Z"));
        // the SID is cached: the app path does not call Twilio again
        assertThat(service.requireFcmCredentialSid(TENANT_ID)).isEqualTo(SID_NEW);
        verify(gateway).findFcm(any(TwilioRestClient.class), anyString());
    }

    @Test
    @DisplayName("tenant bez wlasnej konfiguracji i bez globalnego konta: PUSH_NOT_CONFIGURED")
    void noTwilioAccountAtAll() {
        when(configRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.provisionFcm(TENANT_ID))
                .isInstanceOfSatisfying(PushCredentialException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.PUSH_NOT_CONFIGURED));
        verifyNoInteractions(gateway);
    }

    // ----------------------------------------------------------------- status

    @Test
    @DisplayName("status: konto tenanta z SID = CONFIGURED + data; bez SID = MISSING")
    void statusConfiguredAndMissing() {
        Instant at = Instant.parse("2026-12-20T08:00:00Z");
        tenantHasConfig(tenantConfig(SID_OLD, at));
        PushCredentialStatus configured = service.getFcmStatus(TENANT_ID);
        assertThat(configured.state()).isEqualTo(PushCredentialStatus.State.CONFIGURED);
        assertThat(configured.provisionedAt()).isEqualTo(at);
        assertThat(configured.publisherKeyConfigured()).isTrue();

        tenantHasConfig(tenantConfig(null, null));
        PushCredentialStatus missing = service.getFcmStatus(TENANT_ID);
        assertThat(missing.state()).isEqualTo(PushCredentialStatus.State.MISSING);
        assertThat(missing.provisionedAt()).isNull();
    }

    @Test
    @DisplayName("status: nieudana ostatnia proba = ERROR z kodem i data; blad starszy niz zmiana konta jest ignorowany")
    void statusErrorAndStaleError() {
        Instant errorAt = Instant.parse("2026-12-22T10:00:00Z");
        TenantTwilioConfig config = tenantConfig(null, null);
        tenantHasConfig(config);
        when(errorStore.find(TENANT_ID)).thenReturn(Optional.of(new PushCredentialErrorStore.LastError("TWILIO_20003", errorAt)));

        PushCredentialStatus error = service.getFcmStatus(TENANT_ID);
        assertThat(error.state()).isEqualTo(PushCredentialStatus.State.ERROR);
        assertThat(error.lastErrorCode()).isEqualTo("TWILIO_20003");
        assertThat(error.lastErrorAt()).isEqualTo(errorAt);

        config.setUpdatedAt(errorAt.plusSeconds(60)); // account credentials changed after the failure
        PushCredentialStatus stale = service.getFcmStatus(TENANT_ID);
        assertThat(stale.state()).isEqualTo(PushCredentialStatus.State.MISSING);
        assertThat(stale.lastErrorCode()).isNull();
    }

    @Test
    @DisplayName("status globalnego konta: blad Twilio = ERROR z kodem (bez tresci bledu)")
    void statusGlobalLookupFailure() {
        twilioProperties.setAccountSid("AC" + "9".repeat(32));
        twilioProperties.setAuthToken("fake-global-token");
        when(configRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());
        when(gateway.findFcm(any(), anyString())).thenThrow(new ApiException("x " + SECRET_MARKER, 20003, null, 401, null));

        PushCredentialStatus status = service.getFcmStatus(TENANT_ID);

        assertThat(status.state()).isEqualTo(PushCredentialStatus.State.ERROR);
        assertThat(status.lastErrorCode()).isEqualTo("TWILIO_20003");
        assertThat(status.toString()).doesNotContain(SECRET_MARKER);
    }

    // ----------------------------------------------------------------- app path

    @Test
    @DisplayName("sciezka aplikacji: tenant z SID dostaje go; bez SID = PUSH_NOT_CONFIGURED (nie wymaga roli SUPER_ADMIN)")
    void requireSid() {
        TenantContext.setUserRole("AGENT");
        tenantHasConfig(tenantConfig(SID_OLD, Instant.now()));
        assertThat(service.requireFcmCredentialSid(TENANT_ID)).isEqualTo(SID_OLD);

        tenantHasConfig(tenantConfig(null, null));
        assertThatThrownBy(() -> service.requireFcmCredentialSid(TENANT_ID))
                .isInstanceOfSatisfying(PushCredentialException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.PUSH_NOT_CONFIGURED));
    }

    @Test
    @DisplayName("sciezka aplikacji, konto globalne: SID znaleziony po nazwie; brak = PUSH_NOT_CONFIGURED; blad Twilio = TwilioApiException")
    void requireSidGlobal() {
        twilioProperties.setAccountSid("AC" + "9".repeat(32));
        twilioProperties.setAuthToken("fake-global-token");
        when(configRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());

        when(gateway.findFcm(any(), eq(FRIENDLY))).thenReturn(Optional.of(new RemoteCredential(SID_NEW, null)));
        assertThat(service.requireFcmCredentialSid(TENANT_ID)).isEqualTo(SID_NEW);
    }

    @Test
    @DisplayName("sciezka aplikacji, konto globalne bez poswiadczenia: PUSH_NOT_CONFIGURED; blad Twilio: TwilioApiException")
    void requireSidGlobalMissingOrFailing() {
        twilioProperties.setAccountSid("AC" + "9".repeat(32));
        twilioProperties.setAuthToken("fake-global-token");
        when(configRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());

        when(gateway.findFcm(any(), anyString())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.requireFcmCredentialSid(TENANT_ID))
                .isInstanceOfSatisfying(PushCredentialException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.PUSH_NOT_CONFIGURED));

        when(gateway.findFcm(any(), anyString())).thenThrow(new ApiConnectionException("down"));
        assertThatThrownBy(() -> service.requireFcmCredentialSid(TENANT_ID)).isInstanceOf(TwilioApiException.class);
    }

    @Test
    @DisplayName("tenant bez wlasnej konfiguracji i bez globalnego konta: sciezka aplikacji = PUSH_NOT_CONFIGURED")
    void requireSidNoAccount() {
        when(configRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.requireFcmCredentialSid(TENANT_ID))
                .isInstanceOfSatisfying(PushCredentialException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.PUSH_NOT_CONFIGURED));
        verifyNoInteractions(gateway);
    }
}
