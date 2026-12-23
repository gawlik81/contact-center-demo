package com.contactcenter.domain.tenant;

import com.contactcenter.api.supervisor.twilio.dto.TenantTwilioConfigRequest;
import com.contactcenter.domain.audit.AuditLogService;
import com.contactcenter.domain.exception.PushCredentialException;
import com.contactcenter.domain.tenant.PushCredentialGateway.RemoteCredential;
import com.contactcenter.infrastructure.config.MobilePushProperties;
import com.contactcenter.infrastructure.config.TwilioProperties;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BE-351 on a REAL PostgreSQL (V172 columns + CHECK, encrypted account columns, real transactions): SID persistence,
 * idempotent re-provisioning, clearing the pair in the same transaction as the account change, SUPER_ADMIN gate and
 * the caller's TenantContext surviving the cross-tenant write. Twilio itself is a mock (no network).
 */
@DisplayName("BE-351: provisioning Push Credential na prawdziwej bazie (V172)")
class PushCredentialProvisioningIntegrationTest {

    private static final String ACCOUNT_A = "AC" + "a1b2c3d4e5f60718293a4b5c6d7e8f90";
    private static final String ACCOUNT_B = "AC" + "0f9e8d7c6b5a49382716a5b4c3d2e1f0";
    private static final String API_KEY_SID = "SK" + "d".repeat(32);
    private static final String SID_1 = "CR" + "1".repeat(32);
    private static final String SID_2 = "CR" + "2".repeat(32);
    private static final String FAKE_KEY_JSON = "{\"type\":\"service_account\",\"project_id\":\"fake\","
            + "\"private_key\":\"-----BEGIN PRIVATE KEY-----\\nFAKE-INTEGRATION-MARKER\\n-----END PRIVATE KEY-----\","
            + "\"client_email\":\"fake@fake.iam.example.invalid\"}";

    private static HikariDataSource pool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static PushCredentialGateway gateway;
    private static PushCredentialService pushService;
    private static TenantTwilioConfigService configService;

    private UUID tenant;
    private UUID actorTenant;

    @BeforeAll
    static void start() {
        pool = PostgresTestDatabase.superuserPool(3);
        jdbc = new JdbcTemplate(pool);
        gateway = mock(PushCredentialGateway.class);
        MobilePushProperties pushProperties = new MobilePushProperties();
        pushProperties.setServiceAccountKey(FAKE_KEY_JSON);
        ctx = JpaTestContext.create(
                pool,
                new Class<?>[]{TenantTwilioConfig.class},
                new Class<?>[]{TenantTwilioConfigRepository.class, TenantTwilioConfigServiceImpl.class,
                        PushCredentialServiceImpl.class, FcmServiceAccountValidator.class,
                        TwilioAccountResolverImpl.class},
                c -> {
                    c.getBeanFactory().registerSingleton("tenantRepository", alwaysExisting());
                    c.getBeanFactory().registerSingleton("pushCredentialGateway", gateway);
                    c.getBeanFactory().registerSingleton("pushCredentialErrorStore", mock(PushCredentialErrorStore.class));
                    c.getBeanFactory().registerSingleton("pushCredentialLock", new InMemoryPushCredentialLock());
                    c.getBeanFactory().registerSingleton("auditLogService", mock(AuditLogService.class));
                    c.getBeanFactory().registerSingleton("mobilePushProperties", pushProperties);
                    c.getBeanFactory().registerSingleton("twilioProperties", new TwilioProperties());
                    c.getBeanFactory().registerSingleton("objectMapper", JsonMapper.builder().build());
                },
                Map.of());
        pushService = ctx.getBean(PushCredentialService.class);
        configService = ctx.getBean(TenantTwilioConfigService.class);
    }

    private static TenantRepository alwaysExisting() {
        TenantRepository repository = mock(TenantRepository.class);
        when(repository.existsById(any())).thenReturn(true);
        return repository;
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        pool.close();
    }

    @BeforeEach
    void setUp() {
        reset(gateway);
        tenant = PostgresTestDatabase.insertTenant(jdbc, "BE-351 tenant " + UUID.randomUUID());
        actorTenant = PostgresTestDatabase.insertTenant(jdbc, "BE-351 platform " + UUID.randomUUID());
        asTenantAdmin();
        configService.saveConfig(tenant, request(ACCOUNT_A));
        asSuperAdmin();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        jdbc.update("DELETE FROM tenant_twilio_config WHERE tenant_id IN (?, ?)", tenant, actorTenant);
    }

    private void asTenantAdmin() {
        TenantContext.clear();
        TenantContext.setTenantId(tenant);
        TenantContext.setUserId(UUID.randomUUID());
        TenantContext.setUserRole("ADMIN");
    }

    private void asSuperAdmin() {
        TenantContext.clear();
        TenantContext.setTenantId(actorTenant);
        TenantContext.setUserId(UUID.randomUUID());
        TenantContext.setUserRole("SUPER_ADMIN");
    }

    private static TenantTwilioConfigRequest request(String accountSid) {
        return new TenantTwilioConfigRequest(accountSid, "fake-auth-token", API_KEY_SID, "fake-api-key-secret", null,
                null, null);
    }

    private Map<String, Object> columns() {
        return jdbc.queryForMap("SELECT push_credential_sid_fcm AS sid, push_credentials_provisioned_at AS at "
                + "FROM tenant_twilio_config WHERE tenant_id = ?", tenant);
    }

    private void twilioHasNothingYet(String newSid) {
        when(gateway.findFcm(any(), anyString())).thenReturn(Optional.empty());
        when(gateway.createFcm(any(), anyString(), eq(FAKE_KEY_JSON)))
                .thenReturn(new RemoteCredential(newSid, Instant.now()));
    }

    @Test
    @DisplayName("provisioning zapisuje SID i date w wierszu tenanta (SUPER_ADMIN z innego tenanta); kontekst wywolujacego przywrocony")
    void storesSidAndDate() {
        twilioHasNothingYet(SID_1);

        PushCredentialStatus status = pushService.provisionFcm(tenant);

        Map<String, Object> row = columns();
        assertThat(row.get("sid")).isEqualTo(SID_1);
        assertThat(row.get("at")).isNotNull();
        assertThat(status.state()).isEqualTo(PushCredentialStatus.State.CONFIGURED);
        assertThat(status.provisionedAt()).isEqualTo(((Timestamp) row.get("at")).toInstant());
        assertThat(TenantContext.getTenantId()).isEqualTo(actorTenant);
        assertThat(TenantContext.getUserRole()).isEqualTo("SUPER_ADMIN");
        PushCredentialService.FcmCredentialRef ref = pushService.requireFcmCredential(tenant);
        assertThat(ref.credentialSid()).isEqualTo(SID_1);
        // the credential's account IS the signing account: same Account SID and API key, from the tenant row
        assertThat(ref.account().source()).isEqualTo(ResolvedTwilioAccount.Source.TENANT);
        assertThat(ref.account().accountSid()).isEqualTo(ACCOUNT_A);
        assertThat(ref.account().apiKeySid()).isEqualTo(API_KEY_SID);
    }

    @Test
    @DisplayName("idempotencja: drugie wywolanie aktualizuje to samo poswiadczenie (jedno create, ten sam SID, nowa data)")
    void secondCallUpdatesNoDuplicate() throws Exception {
        twilioHasNothingYet(SID_1);
        pushService.provisionFcm(tenant);
        Timestamp first = (Timestamp) columns().get("at");
        when(gateway.updateFcm(any(), eq(SID_1), anyString(), eq(FAKE_KEY_JSON)))
                .thenReturn(new RemoteCredential(SID_1, Instant.now()));
        Thread.sleep(5);

        PushCredentialStatus second = pushService.provisionFcm(tenant);

        verify(gateway, times(1)).createFcm(any(), anyString(), anyString());
        assertThat(second.outcome()).isEqualTo("UPDATED");
        assertThat(columns().get("sid")).isEqualTo(SID_1);
        assertThat((Timestamp) columns().get("at")).isAfter(first);
    }

    @Test
    @DisplayName("zmiana konta Twilio tenanta: obie kolumny NULL w tym samym zapisie, status MISSING, ponowny provisioning zapisuje nowa pare")
    void accountChangeClearsAndReprovisionStoresNewPair() {
        twilioHasNothingYet(SID_1);
        pushService.provisionFcm(tenant);
        assertThat(columns().get("sid")).isEqualTo(SID_1);

        asTenantAdmin();
        configService.saveConfig(tenant, request(ACCOUNT_B));
        asSuperAdmin();

        Map<String, Object> cleared = columns();
        assertThat(cleared.get("sid")).isNull();
        assertThat(cleared.get("at")).isNull();
        assertThat(pushService.getFcmStatus(tenant).state()).isEqualTo(PushCredentialStatus.State.MISSING);
        assertThatThrownBy(() -> pushService.requireFcmCredential(tenant))
                .isInstanceOfSatisfying(PushCredentialException.class,
                        e -> assertThat(e.getCode()).isEqualTo(PushCredentialException.Code.PUSH_NOT_CONFIGURED));

        twilioHasNothingYet(SID_2);
        pushService.provisionFcm(tenant);

        Map<String, Object> reprovisioned = columns();
        assertThat(reprovisioned.get("sid")).isEqualTo(SID_2);
        assertThat(reprovisioned.get("at")).isNotNull();
        assertThat(pushService.getFcmStatus(tenant).state()).isEqualTo(PushCredentialStatus.State.CONFIGURED);
    }

    @Test
    @DisplayName("D1: rotacja sekretow w tym samym koncie (token, klucz API) zachowuje SID i date w bazie")
    void secretRotationKeepsPair() {
        twilioHasNothingYet(SID_1);
        pushService.provisionFcm(tenant);

        asTenantAdmin();
        configService.saveConfig(tenant, new TenantTwilioConfigRequest(
                ACCOUNT_A, "rotated-auth-token", "SK" + "e".repeat(32), "rotated-api-key-secret", null, null, null));
        asSuperAdmin();

        assertThat(columns().get("sid")).isEqualTo(SID_1);
        assertThat(columns().get("at")).isNotNull();
        assertThat(pushService.getFcmStatus(tenant).state()).isEqualTo(PushCredentialStatus.State.CONFIGURED);
        // the tenant is still signed by ITS OWN (rotated) key: no mixing with another source
        assertThat(pushService.requireFcmCredential(tenant).account().apiKeySid()).isEqualTo("SK" + "e".repeat(32));
    }

    @Test
    @DisplayName("D2: tenant z kontem bez klucza API: TWILIO_APIKEY_MISSING (baza, prawdziwy resolver)")
    void tenantWithoutApiKeyHasNoMobile() {
        twilioHasNothingYet(SID_1);
        pushService.provisionFcm(tenant);
        asTenantAdmin();
        configService.saveConfig(tenant, new TenantTwilioConfigRequest(
                ACCOUNT_A, "fake-auth-token", null, "", null, null, null));
        asSuperAdmin();

        assertThatThrownBy(() -> pushService.requireFcmCredential(tenant))
                .isInstanceOfSatisfying(PushCredentialException.class,
                        e -> assertThat(e.getCode()).isEqualTo(PushCredentialException.Code.TWILIO_APIKEY_MISSING));
        assertThat(pushService.getFcmStatus(tenant).signingKeyConfigured()).isFalse();
    }

    @Test
    @DisplayName("zapis konfiguracji bez zmiany konta (inny numer, te same poswiadczenia) zachowuje SID i date")
    void unrelatedConfigChangeKeepsPair() {
        twilioHasNothingYet(SID_1);
        pushService.provisionFcm(tenant);

        asTenantAdmin();
        configService.saveConfig(tenant, new TenantTwilioConfigRequest(
                ACCOUNT_A, "", API_KEY_SID, "", null, "+48221234567", null));
        asSuperAdmin();

        assertThat(columns().get("sid")).isEqualTo(SID_1);
        assertThat(columns().get("at")).isNotNull();
    }

    @Test
    @DisplayName("ADMIN tenanta nie moze zakladac poswiadczen (AccessDenied), baza i Twilio bez zmian; SUPER_ADMIN moze")
    void tenantAdminCannotProvision() {
        asTenantAdmin();

        assertThatThrownBy(() -> pushService.provisionFcm(tenant)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> pushService.getFcmStatus(tenant)).isInstanceOf(AccessDeniedException.class);

        verify(gateway, never()).createFcm(any(), anyString(), anyString());
        assertThat(columns().get("sid")).isNull();
    }

    @Test
    @DisplayName("baza nie przechowuje sekretu wydawcy: zadna kolumna wiersza tenanta nie zawiera klucza")
    void secretIsNeverPersisted() {
        twilioHasNothingYet(SID_1);
        pushService.provisionFcm(tenant);

        String row = jdbc.queryForObject("SELECT row_to_json(t)::text FROM tenant_twilio_config t WHERE tenant_id = ?",
                String.class, tenant);
        assertThat(row).doesNotContain("FAKE-INTEGRATION-MARKER").doesNotContain("PRIVATE KEY");
    }
}
