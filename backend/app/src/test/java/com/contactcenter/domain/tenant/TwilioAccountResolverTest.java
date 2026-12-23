package com.contactcenter.domain.tenant;

import com.contactcenter.domain.tenant.ResolvedTwilioAccount.Source;
import com.contactcenter.infrastructure.config.TwilioProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** BE-351 review A1: one source for the whole credential set, never a field-by-field mix. */
@DisplayName("BE-351: TwilioAccountResolver - jedno zrodlo kompletu poswiadczen")
class TwilioAccountResolverTest {

    private static final UUID TENANT_ID = UUID.fromString("66666666-6666-6666-6666-666666666666");

    private TenantTwilioConfigRepository repository;
    private TwilioProperties global;
    private TwilioAccountResolverImpl resolver;

    @BeforeEach
    void setUp() {
        repository = mock(TenantTwilioConfigRepository.class);
        global = new TwilioProperties();
        global.setAccountSid("ACglobal");
        global.setAuthToken("global-token");
        global.setApiKeySid("SKglobal");
        global.setApiKeySecret("global-key-secret");
        global.setTwimlAppSid("APglobal");
        resolver = new TwilioAccountResolverImpl(repository, global);
    }

    private TenantTwilioConfig.TenantTwilioConfigBuilder tenant() {
        return TenantTwilioConfig.builder().tenantId(TENANT_ID).accountSid("ACtenant").authToken("tenant-token");
    }

    private void tenantRow(TenantTwilioConfig config) {
        when(repository.findByTenantId(TENANT_ID)).thenReturn(Optional.of(config));
    }

    @Test
    @DisplayName("brak wiersza tenanta: cale konto globalne (wszystkie pola z properties)")
    void noRowUsesGlobal() {
        when(repository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());

        ResolvedTwilioAccount a = resolver.resolve(TENANT_ID).orElseThrow();

        assertThat(a.source()).isEqualTo(Source.GLOBAL);
        assertThat(a.accountSid()).isEqualTo("ACglobal");
        assertThat(a.apiKeySid()).isEqualTo("SKglobal");
        assertThat(a.apiKeySecret()).isEqualTo("global-key-secret");
        assertThat(a.twimlAppSid()).isEqualTo("APglobal");
        assertThat(a.pushCredentialSidFcm()).isNull();
        assertThat(a.hasApiKey()).isTrue();
    }

    @Test
    @DisplayName("kompletny wiersz tenanta: cale konto tenanta, zadne pole z globalnego")
    void tenantRowUsesTenantOnly() {
        tenantRow(tenant().apiKeySid("SKtenant").apiKeySecret("tenant-key-secret").twimlAppSid("APtenant")
                .pushCredentialSidFcm("CRtenant").build());

        ResolvedTwilioAccount a = resolver.resolve(TENANT_ID).orElseThrow();

        assertThat(a.source()).isEqualTo(Source.TENANT);
        assertThat(a.accountSid()).isEqualTo("ACtenant");
        assertThat(a.authToken()).isEqualTo("tenant-token");
        assertThat(a.apiKeySid()).isEqualTo("SKtenant");
        assertThat(a.apiKeySecret()).isEqualTo("tenant-key-secret");
        assertThat(a.twimlAppSid()).isEqualTo("APtenant");
        assertThat(a.pushCredentialSidFcm()).isEqualTo("CRtenant");
    }

    @Test
    @DisplayName("wiersz tenanta bez klucza API i bez TwiML app: pola zostaja puste - NIE dopelniane z konta globalnego")
    void tenantRowNeverBorrowsFromGlobal() {
        tenantRow(tenant().build());

        ResolvedTwilioAccount a = resolver.resolve(TENANT_ID).orElseThrow();

        assertThat(a.source()).isEqualTo(Source.TENANT);
        assertThat(a.accountSid()).isEqualTo("ACtenant");
        assertThat(a.apiKeySid()).isNull();
        assertThat(a.apiKeySecret()).isNull();
        assertThat(a.twimlAppSid()).isNull();
        assertThat(a.hasApiKey()).isFalse();
    }

    @Test
    @DisplayName("niekompletny klucz API tenanta (SID bez sekretu): hasApiKey=false, bez mieszania z globalnym")
    void halfApiKeyIsNotAKey() {
        tenantRow(tenant().apiKeySid("SKtenant").build());

        ResolvedTwilioAccount a = resolver.resolve(TENANT_ID).orElseThrow();

        assertThat(a.source()).isEqualTo(Source.TENANT);
        assertThat(a.hasApiKey()).isFalse();
        assertThat(a.apiKeySecret()).isNull();
    }

    @Test
    @DisplayName("wiersz bez Account SID lub bez zadnych poswiadczen nie liczy sie jako wlasne konto: konto globalne")
    void incompleteRowFallsBackToGlobalAsAWhole() {
        tenantRow(TenantTwilioConfig.builder().tenantId(TENANT_ID).accountSid("ACtenant").authToken(" ").build());

        ResolvedTwilioAccount a = resolver.resolve(TENANT_ID).orElseThrow();

        assertThat(a.source()).isEqualTo(Source.GLOBAL);
        assertThat(a.accountSid()).isEqualTo("ACglobal");
        assertThat(a.apiKeySid()).isEqualTo("SKglobal");
    }

    @Test
    @DisplayName("brak wiersza i brak globalnego Account SID: pusty wynik")
    void nothingConfigured() {
        when(repository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());
        global.setAccountSid(" ");

        assertThat(resolver.resolve(TENANT_ID)).isEmpty();
    }

    @Test
    @DisplayName("toString jest zredagowany (sekrety nigdy w logach)")
    void toStringIsRedacted() {
        tenantRow(tenant().apiKeySid("SKtenant").apiKeySecret("tenant-key-secret").build());

        String text = resolver.resolve(TENANT_ID).orElseThrow().toString();

        assertThat(text).doesNotContain("tenant-key-secret", "tenant-token", "ACtenant", "SKtenant");
    }
}
