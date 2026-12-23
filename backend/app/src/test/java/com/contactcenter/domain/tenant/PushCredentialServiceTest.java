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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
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
    private static final String TENANT_ACCOUNT = "AC" + "0".repeat(32);
    private static final String GLOBAL_ACCOUNT = "AC" + "9".repeat(32);
    private static final String SID_OLD = "CRoldoldoldoldoldoldoldoldoldoldold0";
    private static final String SID_NEW = "CRnewnewnewnewnewnewnewnewnewnewnew0";

    private TenantTwilioConfigRepository configRepository;
    private TenantRepository tenantRepository;
    private PushCredentialGateway gateway;
    private PushCredentialErrorStore errorStore;
    private InMemoryPushCredentialLock lock;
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

        lock = new InMemoryPushCredentialLock();

        service = new PushCredentialServiceImpl(new TwilioAccountResolverImpl(configRepository, twilioProperties),
                configRepository, tenantRepository, gateway, pushProperties,
                new FcmServiceAccountValidator(JsonMapper.builder().build()), errorStore, lock,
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
                .accountSid(TENANT_ACCOUNT).authToken("fake-auth-token")
                .apiKeySid("SK" + "1".repeat(32)).apiKeySecret("fake-tenant-api-secret")
                .pushCredentialSidFcm(sid).pushCredentialsProvisionedAt(at).build();
    }

    private void tenantHasConfig(TenantTwilioConfig config) {
        when(configRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.of(config));
        when(configRepository.findByTenantIdForUpdate(TENANT_ID)).thenReturn(Optional.of(config));
    }

    /** The global fallback account with a complete API key (what a deployed environment has). */
    private void globalAccountWithApiKey() {
        twilioProperties.setAccountSid(GLOBAL_ACCOUNT);
        twilioProperties.setAuthToken("fake-global-token");
        twilioProperties.setApiKeySid("SK" + "8".repeat(32));
        twilioProperties.setApiKeySecret("fake-global-api-secret");
        when(configRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());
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
        when(configRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.of(before));
        when(configRepository.findByTenantIdForUpdate(TENANT_ID)).thenReturn(Optional.of(after));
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
        globalAccountWithApiKey();
        when(gateway.findFcm(any(), eq(FRIENDLY))).thenReturn(Optional.empty());
        when(gateway.createFcm(any(), eq(FRIENDLY), eq(FAKE_KEY_JSON)))
                .thenReturn(new RemoteCredential(SID_NEW, Instant.parse("2026-12-23T09:00:00Z")));

        PushCredentialStatus status = service.provisionFcm(TENANT_ID);

        verify(configRepository, never()).save(any());
        assertThat(status.account()).isEqualTo(PushCredentialStatus.Account.GLOBAL);
        assertThat(status.state()).isEqualTo(PushCredentialStatus.State.CONFIGURED);
        assertThat(status.provisionedAt()).isEqualTo(Instant.parse("2026-12-23T09:00:00Z"));
        // the SID is cached: the app path does not call Twilio again
        assertThat(service.requireFcmCredential(TENANT_ID).credentialSid()).isEqualTo(SID_NEW);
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
    @DisplayName("status: nieudana ostatnia proba zakladania = ERROR z kodem i data (bez filtra po updated_at)")
    void statusError() {
        Instant errorAt = Instant.parse("2026-12-22T10:00:00Z");
        TenantTwilioConfig config = tenantConfig(null, null);
        // unrelated save after the failure (e.g. a phone number edit) must not hide a real ERROR
        config.setUpdatedAt(errorAt.plusSeconds(3600));
        tenantHasConfig(config);
        when(errorStore.find(TENANT_ID)).thenReturn(Optional.of(new PushCredentialErrorStore.LastError("TWILIO_20003", errorAt)));

        PushCredentialStatus error = service.getFcmStatus(TENANT_ID);

        assertThat(error.state()).isEqualTo(PushCredentialStatus.State.ERROR);
        assertThat(error.lastErrorCode()).isEqualTo("TWILIO_20003");
        assertThat(error.lastErrorAt()).isEqualTo(errorAt);
        assertThat(error.statusReadErrorCode()).isNull();
    }

    @Test
    @DisplayName("status: signingKeyConfigured mowi, czy konto ma klucz API (FE-202 ostrzega przy mobileAppEnabled bez niego)")
    void statusSigningKeyFlag() {
        tenantHasConfig(tenantConfig(SID_OLD, Instant.now()));
        assertThat(service.getFcmStatus(TENANT_ID).signingKeyConfigured()).isTrue();

        TenantTwilioConfig noKey = tenantConfig(SID_OLD, Instant.now());
        noKey.setApiKeySid(null);
        noKey.setApiKeySecret(null);
        tenantHasConfig(noKey);
        PushCredentialStatus status = service.getFcmStatus(TENANT_ID);
        assertThat(status.signingKeyConfigured()).isFalse();
        assertThat(status.state()).isEqualTo(PushCredentialStatus.State.CONFIGURED);
    }

    @Test
    @DisplayName("status globalnego konta: blad ODCZYTU = UNKNOWN z kodem, bez lastErrorAt (to nie jest nieudane zakladanie)")
    void statusGlobalLookupFailure() {
        globalAccountWithApiKey();
        when(gateway.findFcm(any(), anyString())).thenThrow(new ApiException("x " + SECRET_MARKER, 20003, null, 401, null));

        PushCredentialStatus status = service.getFcmStatus(TENANT_ID);

        assertThat(status.state()).isEqualTo(PushCredentialStatus.State.UNKNOWN);
        assertThat(status.statusReadErrorCode()).isEqualTo("TWILIO_20003");
        assertThat(status.lastErrorCode()).isNull();
        assertThat(status.lastErrorAt()).isNull();
        assertThat(status.toString()).doesNotContain(SECRET_MARKER);
    }

    @Test
    @DisplayName("status globalnego konta po odczycie bez bledu: UNKNOWN zachowuje prawdziwy, wczesniejszy blad zakladania")
    void statusUnknownKeepsRealProvisioningError() {
        globalAccountWithApiKey();
        Instant errorAt = Instant.parse("2026-12-22T10:00:00Z");
        when(errorStore.find(TENANT_ID)).thenReturn(Optional.of(new PushCredentialErrorStore.LastError("TWILIO_20003", errorAt)));
        when(gateway.findFcm(any(), anyString())).thenThrow(new ApiConnectionException("down"));

        PushCredentialStatus status = service.getFcmStatus(TENANT_ID);

        assertThat(status.state()).isEqualTo(PushCredentialStatus.State.UNKNOWN);
        assertThat(status.statusReadErrorCode()).isEqualTo("TWILIO_NO_RESPONSE");
        assertThat(status.lastErrorCode()).isEqualTo("TWILIO_20003");
        assertThat(status.lastErrorAt()).isEqualTo(errorAt);
    }

    // ----------------------------------------------------------------- app path

    @Test
    @DisplayName("sciezka aplikacji: tenant z SID dostaje go; bez SID = PUSH_NOT_CONFIGURED (nie wymaga roli SUPER_ADMIN)")
    void requireSid() {
        TenantContext.setUserRole("AGENT");
        tenantHasConfig(tenantConfig(SID_OLD, Instant.now()));
        assertThat(service.requireFcmCredential(TENANT_ID).credentialSid()).isEqualTo(SID_OLD);

        tenantHasConfig(tenantConfig(null, null));
        assertThatThrownBy(() -> service.requireFcmCredential(TENANT_ID))
                .isInstanceOfSatisfying(PushCredentialException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.PUSH_NOT_CONFIGURED));
    }

    @Test
    @DisplayName("sciezka aplikacji, konto globalne: SID znaleziony po nazwie; brak = PUSH_NOT_CONFIGURED; blad Twilio = TwilioApiException")
    void requireSidGlobal() {
        globalAccountWithApiKey();

        when(gateway.findFcm(any(), eq(FRIENDLY))).thenReturn(Optional.of(new RemoteCredential(SID_NEW, null)));
        assertThat(service.requireFcmCredential(TENANT_ID).credentialSid()).isEqualTo(SID_NEW);
    }

    @Test
    @DisplayName("sciezka aplikacji, konto globalne bez poswiadczenia: PUSH_NOT_CONFIGURED")
    void requireSidGlobalMissing() {
        globalAccountWithApiKey();
        when(gateway.findFcm(any(), anyString())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.requireFcmCredential(TENANT_ID))
                .isInstanceOfSatisfying(PushCredentialException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.PUSH_NOT_CONFIGURED));
    }

    @Test
    @DisplayName("sciezka aplikacji, konto globalne: blad Twilio = TwilioApiException i NIE jest cache'owany (kolejne wywolanie pyta znowu)")
    void requireSidGlobalFailing() {
        globalAccountWithApiKey();
        when(gateway.findFcm(any(), anyString())).thenThrow(new ApiConnectionException("down"));

        assertThatThrownBy(() -> service.requireFcmCredential(TENANT_ID)).isInstanceOf(TwilioApiException.class);
        assertThatThrownBy(() -> service.requireFcmCredential(TENANT_ID)).isInstanceOf(TwilioApiException.class);
        verify(gateway, times(2)).findFcm(any(), anyString());
    }

    @Test
    @DisplayName("M3: brak poswiadczenia w koncie globalnym jest cache'owany - wiele odczytow = jedno zapytanie do Twilio")
    void negativeResultIsCached() {
        globalAccountWithApiKey();
        when(gateway.findFcm(any(), anyString())).thenReturn(Optional.empty());

        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> service.requireFcmCredential(TENANT_ID)).isInstanceOf(PushCredentialException.class);
            assertThat(service.getFcmStatus(TENANT_ID).state()).isEqualTo(PushCredentialStatus.State.MISSING);
        }

        verify(gateway, times(1)).findFcm(any(), anyString());
    }

    @Test
    @DisplayName("M3: negatywny wpis wygasa po krotkim TTL, a udane zalozenie zastepuje go natychmiast")
    void negativeEntryIsShortAndReplacedByProvisioning() throws InterruptedException {
        pushProperties.setGlobalSidNegativeCacheSeconds(1);
        service = newService();
        globalAccountWithApiKey();
        when(gateway.findFcm(any(), anyString())).thenReturn(Optional.empty());
        assertThat(service.getFcmStatus(TENANT_ID).state()).isEqualTo(PushCredentialStatus.State.MISSING);

        // a successful PUT replaces the remembered "not found" at once
        when(gateway.createFcm(any(), anyString(), anyString())).thenReturn(new RemoteCredential(SID_NEW, Instant.now()));
        service.provisionFcm(TENANT_ID);
        assertThat(service.requireFcmCredential(TENANT_ID).credentialSid()).isEqualTo(SID_NEW);
        verify(gateway, times(2)).findFcm(any(), anyString()); // status read + the PUT's own find; reads after it hit the cache

        // and a stale negative entry expires on its own
        PushCredentialServiceImpl other = newService();
        other.getFcmStatus(TENANT_ID);
        Thread.sleep(1_200);
        other.getFcmStatus(TENANT_ID);
        verify(gateway, times(4)).findFcm(any(), anyString());
    }

    @Test
    @DisplayName("M3: jeden klient TwilioRestClient dla konta globalnego (nie nowy na kazde wywolanie)")
    void globalClientIsReused() {
        globalAccountWithApiKey();
        when(gateway.findFcm(any(), anyString())).thenReturn(Optional.empty());
        when(gateway.createFcm(any(), anyString(), anyString())).thenReturn(new RemoteCredential(SID_NEW, Instant.now()));
        when(gateway.updateFcm(any(), anyString(), anyString(), anyString()))
                .thenReturn(new RemoteCredential(SID_NEW, Instant.now()));

        service.provisionFcm(TENANT_ID); // find + create
        service.provisionFcm(TENANT_ID); // find (negative cache is replaced, but provisioning always asks) + create/update

        ArgumentCaptor<TwilioRestClient> clients = ArgumentCaptor.forClass(TwilioRestClient.class);
        verify(gateway, atLeast(2)).findFcm(clients.capture(), anyString());
        assertThat(clients.getAllValues()).hasSizeGreaterThanOrEqualTo(2).allSatisfy(c ->
                assertThat(c).isSameAs(clients.getAllValues().get(0)));
    }

    // ----------------------------------------------------------------- D2 / A1: one account, signing key from it

    @Test
    @DisplayName("D2: tenant z wlasnym kontem (auth token), ale bez klucza API: 404 TWILIO_APIKEY_MISSING, bez fallbacku na klucz globalny")
    void tenantWithoutApiKeyHasNoMobileAndNoFallback() {
        globalAccountWithApiKey(); // a complete global key exists - it must NOT be used
        TenantTwilioConfig noKey = tenantConfig(SID_OLD, Instant.now());
        noKey.setApiKeySid(null);
        noKey.setApiKeySecret(null);
        tenantHasConfig(noKey);

        assertThatThrownBy(() -> service.requireFcmCredential(TENANT_ID))
                .isInstanceOfSatisfying(PushCredentialException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.TWILIO_APIKEY_MISSING));
        verifyNoInteractions(gateway);
    }

    @Test
    @DisplayName("D2: konto globalne bez klucza API (tylko auth token): TWILIO_APIKEY_MISSING")
    void globalWithoutApiKey() {
        twilioProperties.setAccountSid(GLOBAL_ACCOUNT);
        twilioProperties.setAuthToken("fake-global-token");
        when(configRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.requireFcmCredential(TENANT_ID))
                .isInstanceOfSatisfying(PushCredentialException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.TWILIO_APIKEY_MISSING));
    }

    @Test
    @DisplayName("A1: poswiadczenie i podpisujace je konto to jedno (tenant): ten sam Account SID i klucz API z jednego zrodla")
    void credentialAccountEqualsSigningAccountTenant() {
        globalAccountWithApiKey(); // different global values must never leak into the result
        tenantHasConfig(tenantConfig(SID_OLD, Instant.now()));

        PushCredentialService.FcmCredentialRef ref = service.requireFcmCredential(TENANT_ID);

        assertThat(ref.credentialSid()).isEqualTo(SID_OLD);
        assertThat(ref.account().source()).isEqualTo(ResolvedTwilioAccount.Source.TENANT);
        assertThat(ref.account().accountSid()).isEqualTo(TENANT_ACCOUNT);
        assertThat(ref.account().apiKeySid()).isEqualTo("SK" + "1".repeat(32));
        assertThat(ref.account().apiKeySecret()).isEqualTo("fake-tenant-api-secret");
        assertThat(ref.account().toString()).doesNotContain("fake-tenant-api-secret", TENANT_ACCOUNT);
    }

    @Test
    @DisplayName("A1: poswiadczenie i podpisujace je konto to jedno (globalne): wszystko z konta globalnego")
    void credentialAccountEqualsSigningAccountGlobal() {
        globalAccountWithApiKey();
        when(gateway.findFcm(any(), anyString())).thenReturn(Optional.of(new RemoteCredential(SID_NEW, null)));

        PushCredentialService.FcmCredentialRef ref = service.requireFcmCredential(TENANT_ID);

        assertThat(ref.credentialSid()).isEqualTo(SID_NEW);
        assertThat(ref.account().source()).isEqualTo(ResolvedTwilioAccount.Source.GLOBAL);
        assertThat(ref.account().accountSid()).isEqualTo(GLOBAL_ACCOUNT);
        assertThat(ref.account().apiKeySid()).isEqualTo("SK" + "8".repeat(32));
        assertThat(ref.account().apiKeySecret()).isEqualTo("fake-global-api-secret");
    }

    // ----------------------------------------------------------------- M1: lock

    @Test
    @DisplayName("M1: drugie rownolegle zakladanie dla tego samego konta dostaje 409 PUSH_PROVISIONING_IN_PROGRESS i niczego nie tworzy")
    void concurrentProvisioningIsRejectedWhileFirstRuns() throws Exception {
        globalAccountWithApiKey();
        CountDownLatch inCreate = new CountDownLatch(1);
        CountDownLatch releaseCreate = new CountDownLatch(1);
        AtomicInteger creates = new AtomicInteger();
        when(gateway.findFcm(any(), anyString())).thenReturn(Optional.empty());
        when(gateway.createFcm(any(), anyString(), anyString())).thenAnswer(inv -> {
            creates.incrementAndGet();
            inCreate.countDown();
            releaseCreate.await(10, TimeUnit.SECONDS);
            return new RemoteCredential(SID_NEW, Instant.now());
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<PushCredentialStatus> first = pool.submit(asSuperAdmin(() -> service.provisionFcm(TENANT_ID)));
            assertThat(inCreate.await(10, TimeUnit.SECONDS)).isTrue();

            Future<PushCredentialStatus> second = pool.submit(asSuperAdmin(() -> service.provisionFcm(TENANT_ID)));
            assertThatThrownBy(() -> second.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(PushCredentialException.class)
                    .satisfies(e -> assertThat(((PushCredentialException) e.getCause()).getCode())
                            .isEqualTo(Code.PUSH_PROVISIONING_IN_PROGRESS));

            releaseCreate.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS).outcome()).isEqualTo("CREATED");
        } finally {
            releaseCreate.countDown();
            pool.shutdownNow();
        }

        assertThat(creates.get()).isEqualTo(1);
        assertThat(lock.isHeld(GLOBAL_ACCOUNT)).isFalse();
    }

    @Test
    @DisplayName("M1: wiele rownoleglych PUT na to samo konto - Twilio widzi dokladnie jedno create (fake bramka trzyma stan konta)")
    void manyParallelPutsCreateExactlyOnce() throws Exception {
        globalAccountWithApiKey();
        FakeTwilioAccount account = new FakeTwilioAccount();
        PushCredentialGateway fake = account.gateway();
        service = newServiceWith(fake);

        int threads = 12;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Object>> results = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(asSuperAdmin(() -> {
                    start.await();
                    try {
                        return service.provisionFcm(TENANT_ID).outcome();
                    } catch (PushCredentialException e) {
                        return e.getCode();
                    }
                })));
            }
            start.countDown();
            int ok = 0;
            for (Future<Object> f : results) {
                Object r = f.get(20, TimeUnit.SECONDS);
                if ("CREATED".equals(r) || "UPDATED".equals(r)) {
                    ok++;
                } else {
                    assertThat(r).isEqualTo(Code.PUSH_PROVISIONING_IN_PROGRESS);
                }
            }
            assertThat(ok).isGreaterThanOrEqualTo(1);
        } finally {
            pool.shutdownNow();
        }

        assertThat(account.creates()).isEqualTo(1);
        assertThat(account.credentialCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("M1: blokada zwolniona po bledzie Twilio, a po jej zwolnieniu kolejne zakladanie dziala")
    void lockReleasedAfterFailure() {
        globalAccountWithApiKey();
        when(gateway.findFcm(any(), anyString())).thenThrow(new ApiConnectionException("timeout"));
        assertThatThrownBy(() -> service.provisionFcm(TENANT_ID)).isInstanceOf(PushCredentialException.class);
        assertThat(lock.isHeld(GLOBAL_ACCOUNT)).isFalse();

        reset(gateway); // re-stubbing a throwing mock with when() would run the stubbed call
        when(gateway.findFcm(any(), anyString())).thenReturn(Optional.empty());
        when(gateway.createFcm(any(), anyString(), anyString())).thenReturn(new RemoteCredential(SID_NEW, Instant.now()));
        assertThat(service.provisionFcm(TENANT_ID).outcome()).isEqualTo("CREATED");
    }

    @Test
    @DisplayName("M1: blokady sa per konto: tenant z wlasnym kontem nie czeka na konto globalne")
    void lockIsPerTargetAccount() {
        tenantHasConfig(tenantConfig(null, null));
        lock.tryAcquire(GLOBAL_ACCOUNT); // somebody provisions the global account
        when(gateway.findFcm(any(), anyString())).thenReturn(Optional.empty());
        when(gateway.createFcm(any(), anyString(), anyString())).thenReturn(new RemoteCredential(SID_NEW, Instant.now()));

        assertThat(service.provisionFcm(TENANT_ID).outcome()).isEqualTo("CREATED");
    }

    @Test
    @DisplayName("M1: Redis niedostepny = fail closed (PUSH_PROVISIONING_FAILED), Twilio nietkniete")
    void lockStoreDownFailsClosed() {
        globalAccountWithApiKey();
        lock.unavailable = true;

        assertThatThrownBy(() -> service.provisionFcm(TENANT_ID))
                .isInstanceOfSatisfying(PushCredentialException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.PUSH_PROVISIONING_FAILED));
        verifyNoInteractions(gateway);
    }

    // ----------------------------------------------------------------- item 5: unexpected failures

    @Test
    @DisplayName("blad spoza ApiException (np. AuthenticationException, blad parsowania): PUSH_PROVISIONING_FAILED/TWILIO_UNEXPECTED, bez przyczyny i tresci")
    void unexpectedRuntimeFailureIsMapped() {
        tenantHasConfig(tenantConfig(null, null));
        when(gateway.findFcm(any(), anyString())).thenThrow(new IllegalStateException("parse " + SECRET_MARKER));

        assertThatThrownBy(() -> service.provisionFcm(TENANT_ID))
                .isInstanceOfSatisfying(PushCredentialException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(Code.PUSH_PROVISIONING_FAILED);
                    assertThat(e.getMessage()).contains("TWILIO_UNEXPECTED").doesNotContain(SECRET_MARKER);
                    assertThat(e.getCause()).isNull();
                });
        verify(errorStore).record(TENANT_ID, "TWILIO_UNEXPECTED");
        ArgumentCaptor<AuditLogEvent> audit = ArgumentCaptor.forClass(AuditLogEvent.class);
        verify(auditLogService).publishAuditEvent(audit.capture());
        assertThat(audit.getValue().newValue()).contains("TWILIO_UNEXPECTED").doesNotContain(SECRET_MARKER);
        verify(configRepository, never()).save(any());
    }

    // ----------------------------------------------------------------- helpers

    private PushCredentialServiceImpl newService() {
        return newServiceWith(gateway);
    }

    private PushCredentialServiceImpl newServiceWith(PushCredentialGateway gw) {
        return new PushCredentialServiceImpl(new TwilioAccountResolverImpl(configRepository, twilioProperties),
                configRepository, tenantRepository, gw, pushProperties,
                new FcmServiceAccountValidator(JsonMapper.builder().build()), errorStore, lock,
                auditLogService, mock(PlatformTransactionManager.class));
    }

    /** TenantContext is a ThreadLocal: every worker thread acts as the SUPER_ADMIN. */
    private static <T> Callable<T> asSuperAdmin(Callable<T> body) {
        return () -> {
            TenantContext.setTenantId(ACTOR_TENANT);
            TenantContext.setUserId(ACTOR);
            TenantContext.setUserRole("SUPER_ADMIN");
            try {
                return body.call();
            } finally {
                TenantContext.clear();
            }
        };
    }

    /** One Twilio account that, like the real one, does not enforce unique friendly names. */
    private static final class FakeTwilioAccount {
        private final List<RemoteCredential> credentials = new CopyOnWriteArrayList<>();
        private final AtomicInteger creates = new AtomicInteger();

        PushCredentialGateway gateway() {
            return new PushCredentialGateway() {
                @Override
                public Optional<RemoteCredential> findFcm(TwilioRestClient client, String friendlyName) {
                    pause();
                    return credentials.stream().findFirst();
                }

                @Override
                public RemoteCredential createFcm(TwilioRestClient client, String friendlyName, String secret) {
                    pause();
                    RemoteCredential created = new RemoteCredential("CR" + creates.incrementAndGet(), Instant.now());
                    credentials.add(created);
                    return created;
                }

                @Override
                public RemoteCredential updateFcm(TwilioRestClient client, String sid, String friendlyName, String secret) {
                    pause();
                    return new RemoteCredential(sid, Instant.now());
                }
            };
        }

        private static void pause() {
            try {
                Thread.sleep(25); // widens the find-then-create window a race would need
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        int creates() {
            return creates.get();
        }

        int credentialCount() {
            return credentials.size();
        }
    }

    @Test
    @DisplayName("tenant bez wlasnej konfiguracji i bez globalnego konta: sciezka aplikacji = PUSH_NOT_CONFIGURED")
    void requireSidNoAccount() {
        when(configRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.requireFcmCredential(TENANT_ID))
                .isInstanceOfSatisfying(PushCredentialException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.PUSH_NOT_CONFIGURED));
        verifyNoInteractions(gateway);
    }
}
