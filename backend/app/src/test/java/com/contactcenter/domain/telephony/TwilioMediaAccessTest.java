package com.contactcenter.domain.telephony;

import com.contactcenter.domain.tenant.TenantTwilioConfigDecrypted;
import com.contactcenter.domain.tenant.TenantTwilioConfigService;
import com.contactcenter.infrastructure.config.TwilioProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("TwilioMediaAccess")
class TwilioMediaAccessTest {

    private final TenantTwilioConfigService configService = mock(TenantTwilioConfigService.class);
    private final TwilioProperties properties = new TwilioProperties();
    private final TwilioMediaAccess access = new TwilioMediaAccess(properties, configService);

    private static final String PATH = "/2010-04-01/Accounts/ACglobal/Recordings/RE1.mp3";
    private static final UUID PLATFORM_TENANT = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        properties.setAccountSid("ACglobal");
        properties.setAuthToken("global-token");
        when(configService.getDecryptedConfig(PLATFORM_TENANT)).thenReturn(Optional.empty());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://api.twilio.com" + PATH,
            "https://API.Twilio.com:443" + PATH,
            "https://api.dublin.ie1.twilio.com" + PATH})
    void acceptsTwilioApiUrls(String url) {
        assertThat(access.authorize(url, PLATFORM_TENANT).uri()).hasToString(url);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://api.twilio.com" + PATH,
            "https://evil.example" + PATH,
            "https://api.twilio.com.evil.example" + PATH,
            "https://eviltwilio.com" + PATH,
            "https://api.eviltwilio.com" + PATH,
            "https://api.twilio.com@evil.example" + PATH,
            "https://evil.example@api.twilio.com" + PATH,
            "https://evil.example\\@api.twilio.com" + PATH,
            "https://evil.example#@api.twilio.com" + PATH,
            "https://evil.example/?u=https://api.twilio.com",
            "https://api.twilio.com:8443" + PATH,
            "https://api.twilio.com." + PATH,
            "https://api%2etwilio.com" + PATH,
            "//api.twilio.com" + PATH,
            "https:api.twilio.com",
            // outside the account of the credentials used
            "https://api.twilio.com/2010-04-01/Accounts/ACother/Recordings/RE1.mp3",
            "https://api.twilio.com/2010-04-01/Accounts/ACglobalX/Recordings/RE1.mp3",
            "https://api.twilio.com/2010-04-01/Accounts/ACglobal/../ACother/Recordings/RE1.mp3",
            "https://api.twilio.com/2010-04-01/Accounts/ACglobal/%2e%2e/ACother/Recordings/RE1.mp3",
            "https://api.twilio.com/x?p=/2010-04-01/Accounts/ACglobal/"})
    void rejectsEverythingElse(String url) {
        assertThatThrownBy(() -> access.authorize(url, PLATFORM_TENANT))
                .isInstanceOfAny(IllegalStateException.class, IllegalArgumentException.class);
    }

    @Test
    @DisplayName("credentials tenanta gdy skonfigurowane, w przeciwnym razie globalne")
    void tenantCredentialsWithGlobalFallback() {
        UUID own = ownAccountTenant();

        assertThat(access.authorize("https://api.twilio.com/2010-04-01/Accounts/ACtenant/Recordings/RE1", own)
                .authorization()).isEqualTo(basic("ACtenant:tenant-token"));
        assertThat(access.authorize("https://api.twilio.com" + PATH, PLATFORM_TENANT).authorization())
                .isEqualTo(basic("ACglobal:global-token"));
        assertThatThrownBy(() -> access.authorize("https://api.twilio.com" + PATH, own))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("błąd odczytu konfiguracji nie przełącza na credentials platformy")
    void configReadErrorFails() {
        UUID tenantId = UUID.randomUUID();
        when(configService.getDecryptedConfig(tenantId)).thenThrow(new IllegalStateException("db down"));

        assertThatThrownBy(() -> access.authorize("https://api.twilio.com" + PATH, tenantId))
                .hasMessage("db down");
    }

    private UUID ownAccountTenant() {
        UUID own = UUID.randomUUID();
        when(configService.getDecryptedConfig(own)).thenReturn(Optional.of(
                new TenantTwilioConfigDecrypted("ACtenant", "tenant-token", null, null, null, null, null)));
        return own;
    }

    private static String basic(String credentials) {
        return "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
    }
}
