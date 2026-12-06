package com.contactcenter.domain.tenant;

import com.contactcenter.infrastructure.persistence.converter.EncryptedStringConverter;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.RealHibernateFixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-276: pins the hydration of entities read through {@code em.createNativeQuery(sql, Entity.class)} on a REAL
 * Hibernate + PostgreSQL (non-empty result, enum / {@code @Convert} fields asserted). A mocked {@code EntityManager}
 * never goes through Hibernate's result mapping, so it cannot catch a {@code ClassCastException} in hydration.
 * The entity set is the one of the real application ({@code @EntityScan}). Hibernate 7 changes the mapping of
 * native query results, so these tests guard the upgrade.
 */
@DisplayName("BE-276: natywne zapytania z resultClass - TenantAiConfig / TenantTwilioConfig (prawdziwy Hibernate + Postgres)")
class TenantConfigNativeQueryMappingIntegrationTest {

    private static RealHibernateFixture fx;
    private static JdbcTemplate seed;
    private static EncryptedStringConverter converter;
    private static TenantAiConfigRepository aiRepository;
    private static TenantTwilioConfigRepository twilioRepository;

    @BeforeAll
    static void start() {
        fx = RealHibernateFixture.start("be276_tenant_config_role",
                new Class<?>[]{TenantAiConfigRepository.class, TenantTwilioConfigRepository.class},
                "tenant_ai_config", "tenant_twilio_config");
        seed = fx.seed();
        converter = new EncryptedStringConverter(JpaTestContext.TEST_ENCRYPTION_SECRET);
        aiRepository = fx.bean(TenantAiConfigRepository.class);
        twilioRepository = fx.bean(TenantTwilioConfigRepository.class);
    }

    @AfterAll
    static void stop() {
        fx.close();
    }

    private UUID seedAiConfig(String name, String apiKey, String model) {
        UUID tenantId = fx.newTenant(name);
        seed.update("""
                INSERT INTO tenant_ai_config (tenant_id, provider, api_key_encrypted, model_name,
                                              azure_endpoint, azure_deployment_name, summary_prompt_template, is_active)
                VALUES (?, CAST('AZURE_OPENAI' AS ai_provider), ?, ?, 'https://e.example', 'dep', 'tmpl', TRUE)
                """, tenantId, converter.convertToDatabaseColumn(apiKey), model);
        return tenantId;
    }

    private UUID seedTwilioConfig(String name, String accountSid) {
        UUID tenantId = fx.newTenant(name);
        seed.update("""
                INSERT INTO tenant_twilio_config (tenant_id, account_sid, auth_token, api_key_sid, api_key_secret,
                                                  twiml_app_sid, phone_number, status_callback_url, is_active)
                VALUES (?, ?, ?, ?, ?, 'AP1', '+48123456789', 'https://cb.example', TRUE)
                """, tenantId, converter.convertToDatabaseColumn(accountSid), converter.convertToDatabaseColumn("tok"),
                converter.convertToDatabaseColumn("SKxxx"), converter.convertToDatabaseColumn("sec"));
        return tenantId;
    }

    @Test
    @DisplayName("TenantAiConfigRepository.findByTenantId: niepusty wynik, pole enum 'provider' zmapowane")
    void aiConfigWithEnumIsHydrated() {
        UUID tenantId = seedAiConfig("BE-276 ai", "sk-secret", "gpt-x");

        TenantAiConfig found = aiRepository.findByTenantId(tenantId).orElseThrow();

        assertThat(found.getTenantId()).isEqualTo(tenantId);
        assertThat(found.getProvider()).isEqualTo(AiProvider.AZURE_OPENAI);
        assertThat(found.getApiKeyEncrypted()).isEqualTo("sk-secret");
        assertThat(found.getModelName()).isEqualTo("gpt-x");
        assertThat(found.getAzureEndpoint()).isEqualTo("https://e.example");
        assertThat(found.getAzureDeploymentName()).isEqualTo("dep");
        assertThat(found.getSummaryPromptTemplate()).isEqualTo("tmpl");
        assertThat(found.isActive()).isTrue();
        assertThat(found.getCreatedAt()).isNotNull();
    }

    @Test
    @DisplayName("TenantTwilioConfigRepository.findByTenantId: niepusty wynik, pola z @Convert odszyfrowane")
    void twilioConfigWithConvertersIsHydrated() {
        UUID tenantId = seedTwilioConfig("BE-276 twilio", "ACxxx");

        TenantTwilioConfig found = twilioRepository.findByTenantId(tenantId).orElseThrow();

        assertThat(found.getTenantId()).isEqualTo(tenantId);
        assertThat(found.getAccountSid()).isEqualTo("ACxxx");
        assertThat(found.getAuthToken()).isEqualTo("tok");
        assertThat(found.getApiKeySid()).isEqualTo("SKxxx");
        assertThat(found.getApiKeySecret()).isEqualTo("sec");
        assertThat(found.getTwimlAppSid()).isEqualTo("AP1");
        assertThat(found.getPhoneNumber()).isEqualTo("+48123456789");
        assertThat(found.getStatusCallbackUrl()).isEqualTo("https://cb.example");
        assertThat(found.isActive()).isTrue();
    }

    @Test
    @DisplayName("izolacja tenantow: konfiguracja innego tenanta nie wycieka (wynik pusty / tylko wlasna)")
    void otherTenantsConfigDoesNotLeak() {
        UUID tenantA = seedAiConfig("BE-276 iso A", "key-a", "model-a");
        UUID tenantB = seedAiConfig("BE-276 iso B", "key-b", "model-b");
        UUID twilioOwner = seedTwilioConfig("BE-276 iso twilio", "ACiso");
        UUID tenantWithout = fx.newTenant("BE-276 iso none");

        assertThat(aiRepository.findByTenantId(tenantA).orElseThrow().getModelName()).isEqualTo("model-a");
        assertThat(aiRepository.findByTenantId(tenantB).orElseThrow().getModelName()).isEqualTo("model-b");
        assertThat(aiRepository.findByTenantId(tenantWithout)).isEmpty();
        assertThat(twilioRepository.findByTenantId(tenantWithout)).isEmpty();
        assertThat(twilioRepository.findByTenantId(twilioOwner)).isPresent();
        assertThat(twilioRepository.findByTenantId(tenantA)).as("tenant A has no Twilio config").isEmpty();
    }
}
