package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.voicebot.VoicebotPlatformProperties;
import com.contactcenter.domain.voicebot.VoicebotRegion;
import com.contactcenter.domain.voicebot.VoicebotRuntimeConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * BE-323: the bot's beans depend only on the platform kill switch; the deprecated {@code elevenlabs.poc.*} bridge never
 * stops startup (an incomplete configuration leaves it inactive); invalid PLATFORM values do stop it.
 */
@SuppressWarnings("deprecation")
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("ElevenLabs - konfiguracja platformy, kill switch i most PoC (BE-323)")
class ElevenLabsPocConfigurationTest {

    private static final String KEY = "super-secret-key";
    private static final UUID TENANT = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");

    @Configuration
    @EnableConfigurationProperties({ElevenLabsPocProperties.class, VoicebotPlatformProperties.class})
    @Import({ElevenLabsClient.class, ElevenLabsBotSessionStore.class, ElevenLabsVoicebot.class, ElevenLabsPocBridge.class,
            LegacyOnly.class})
    static class Config {}

    /** Stands for the controllers that still use the global PoC secrets. */
    @Configuration
    @ConditionalOnElevenLabsPocBridge
    static class LegacyOnly {
        @Bean
        String legacyMarker() {
            return "legacy";
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Config.class)
            .withBean(ObjectMapper.class, () -> JsonMapper.builder().build())
            .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
            .withBean(TelephonyAdapter.class, () -> mock(TelephonyAdapter.class))
            .withBean(ContactEventService.class, () -> mock(ContactEventService.class));

    private static final String[] VALID = {
            "elevenlabs.poc.enabled=true",
            "elevenlabs.poc.tenant-id=" + TENANT,
            "elevenlabs.poc.agent-id=agent_1",
            "elevenlabs.poc.api-key=" + KEY,
            "elevenlabs.poc.tool-secret=0123456789abcdef0123456789abcdef"};

    @Test
    @DisplayName("bez zadnej zmiennej ELEVENLABS_*: aplikacja startuje, beany bota istnieja, most nieaktywny")
    void startsWithoutAnyElevenLabsVariable() {
        runner.withPropertyValues("elevenlabs.poc.tenant-id=", "elevenlabs.poc.api-key=").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ElevenLabsClient.class);
            assertThat(context).hasSingleBean(ElevenLabsBotSessionStore.class);
            assertThat(context).hasSingleBean(ElevenLabsVoicebot.class);
            assertThat(context).doesNotHaveBean("legacyMarker");
            assertThat(context.getBean(ElevenLabsVoicebot.class).handles(TENANT)).isFalse();
            assertThat(context.getBean(ElevenLabsPocBridge.class).runtimeConfig(TENANT)).isEmpty();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "FALSE", "0", "no", "off"})
    @DisplayName("kill switch voicebot.platform.enabled=false: zadnych beanow bota, nawet z kompletnym PoC")
    void killSwitchRemovesEveryBean(String value) {
        runner.withPropertyValues(VALID).withPropertyValues("voicebot.platform.enabled=" + value).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(ElevenLabsClient.class);
            assertThat(context).doesNotHaveBean(ElevenLabsBotSessionStore.class);
            assertThat(context).doesNotHaveBean(ElevenLabsVoicebot.class);
            assertThat(context).doesNotHaveBean(ElevenLabsPocBridge.class);
            assertThat(context).doesNotHaveBean("legacyMarker");
            assertThat(context.getBean(VoicebotPlatformProperties.class).isEnabled()).isFalse();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "1", "yes", "on", ""})
    @DisplayName("kill switch wlaczony (takze pusta wartosc env): beany powstaja")
    void killSwitchOnKeepsBeans(String value) {
        runner.withPropertyValues("voicebot.platform.enabled=" + value).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ElevenLabsClient.class);
            assertThat(context.getBean(VoicebotPlatformProperties.class).isEnabled()).isTrue();
        });
    }

    @Test
    @DisplayName("kompletny PoC: most tworzy konfiguracje runtime tenanta PoC (region US), bez klucza w toString")
    void bridgeBuildsRuntimeConfig() {
        runner.withPropertyValues(VALID).run(context -> {
            assertThat(context).hasNotFailed().hasBean("legacyMarker");
            ElevenLabsPocBridge bridge = context.getBean(ElevenLabsPocBridge.class);
            assertThat(bridge.handles(TENANT)).isTrue();
            assertThat(bridge.handles(UUID.randomUUID())).isFalse();
            assertThat(context.getBean(ElevenLabsVoicebot.class).handles(TENANT)).isTrue();

            VoicebotRuntimeConfig config = bridge.runtimeConfig(TENANT).orElseThrow();
            assertThat(config.region()).isEqualTo(VoicebotRegion.US);
            assertThat(config.agentId()).isEqualTo("agent_1");
            assertThat(config.apiKey()).isEqualTo(KEY);
            assertThat(config.toString()).doesNotContain(KEY);
        });
    }

    @ParameterizedTest
    @CsvSource({
            "elevenlabs.poc.tenant-id=, ELEVENLABS_POC_TENANT_ID",
            "elevenlabs.poc.agent-id=, ELEVENLABS_AGENT_ID",
            "elevenlabs.poc.api-key=, ELEVENLABS_API_KEY",
            "elevenlabs.poc.tool-secret=, ELEVENLABS_TOOL_SECRET",
            "elevenlabs.poc.tool-secret=too-short-secret, ELEVENLABS_TOOL_SECRET",
            "elevenlabs.poc.tool-secret=0123456789abcdef 0123456789abcdef, ELEVENLABS_TOOL_SECRET"})
    @DisplayName("niekompletny PoC: brak bledu startu, most nieaktywny, WARN z nazwa zmiennej bez wartosci")
    void incompleteBridgeIsInactiveNotFatal(String override, String variable, CapturedOutput output) {
        runner.withPropertyValues(VALID).withPropertyValues(override).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(ElevenLabsPocBridge.class).handles(TENANT)).isFalse();
            assertThat(context.getBean(ElevenLabsVoicebot.class).handles(TENANT)).isFalse();
        });
        assertThat(output.getAll()).contains(variable).doesNotContain(KEY);
    }

    @Test
    @DisplayName("klucz z niedozwolonym znakiem: most nieaktywny, log nie cytuje klucza")
    void apiKeyWithIllegalCharacter(CapturedOutput output) {
        runner.withPropertyValues(VALID).withPropertyValues("elevenlabs.poc.api-key=ab\u0001cd-secret").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(ElevenLabsPocBridge.class).handles(TENANT)).isFalse();
        });
        assertThat(output.getAll()).contains("ELEVENLABS_API_KEY").doesNotContain("cd-secret");
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "0", "no", "off", ""})
    @DisplayName("PoC wylaczony (takze pusta wartosc): most nieaktywny, brak tras na starych sekretach")
    void falsyPocFlag(String value) {
        runner.withPropertyValues(VALID).withPropertyValues("elevenlabs.poc.enabled=" + value).run(context -> {
            assertThat(context).hasNotFailed().doesNotHaveBean("legacyMarker");
            assertThat(context.getBean(ElevenLabsPocBridge.class).handles(TENANT)).isFalse();
        });
    }

    @Test
    @DisplayName("nieczytelna flaga elevenlabs.poc.enabled: blad startu wskazujacy wlasciwosc")
    void unparsableFlagFailsStartup() {
        runner.withPropertyValues(VALID).withPropertyValues("elevenlabs.poc.enabled=tak").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("elevenlabs.poc.enabled");
        });
    }

    // ---------------------------------------------------------------------------------- platform properties

    @Test
    @DisplayName("domyslne wartosci platformy: 4 regiony, limity BE-304, TTL 20 min, grace 24 h, brak sufitu")
    void platformDefaults() {
        runner.run(context -> {
            VoicebotPlatformProperties p = context.getBean(VoicebotPlatformProperties.class);
            assertThat(p.baseUrl(VoicebotRegion.US)).hasToString("https://api.elevenlabs.io");
            assertThat(p.baseUrl(VoicebotRegion.EU)).hasToString("https://api.eu.residency.elevenlabs.io");
            assertThat(p.baseUrl(VoicebotRegion.IN)).hasToString("https://api.in.residency.elevenlabs.io");
            assertThat(p.baseUrl(VoicebotRegion.SG)).hasToString("https://api.sg.residency.elevenlabs.io");
            assertThat(p.getConnectTimeout()).hasSeconds(2);
            assertThat(p.getReadTimeout()).hasSeconds(4);
            assertThat(p.getSlotTtl()).hasMinutes(20);
            assertThat(p.getToolSecretGrace()).hasHours(24);
            assertThat(p.getGlobalMaxConcurrentCalls()).isNull();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:8099", "http://127.0.0.1:8099", "http://[::1]:8099", "https://other.example"})
    @DisplayName("http dozwolone tylko dla loopbacku, https dla dowolnego hosta")
    void acceptedBaseUrls(String url) {
        runner.withPropertyValues("voicebot.platform.base-urls.US=" + url)
                .run(context -> assertThat(context).hasNotFailed());
    }

    @ParameterizedTest
    @CsvSource({
            "voicebot.platform.base-urls.US=ftp://x, base-urls.US",
            "voicebot.platform.base-urls.EU=http://api.elevenlabs.io, base-urls.EU",
            "voicebot.platform.base-urls.IN=http://127.0.0.1.evil.example, base-urls.IN",
            "voicebot.platform.base-urls.SG=http://localhost@evil.example, base-urls.SG",
            "voicebot.platform.base-urls.US=https://user:pw@api.elevenlabs.io, base-urls.US",
            "voicebot.platform.base-urls.US=https://api.elevenlabs.io/v1, base-urls.US",
            "voicebot.platform.connect-timeout=3s, connect-timeout",
            "voicebot.platform.read-timeout=5s, read-timeout",
            "voicebot.platform.read-timeout=0s, read-timeout",
            "voicebot.platform.slot-ttl=0s, slot-ttl",
            "voicebot.platform.tool-secret-grace=8d, tool-secret-grace"})
    @DisplayName("niepoprawna konfiguracja PLATFORMY zatrzymuje start (limity BE-304 nie do podniesienia)")
    void invalidPlatformConfigurationFailsStartup(String override, String property) {
        runner.withPropertyValues(override).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause().hasMessageContaining(property);
        });
    }

    @Test
    @DisplayName("region spoza listy nie da sie ustawic: nieznany klucz mapy zatrzymuje start")
    void unknownRegionKeyCannotBeBound() {
        runner.withPropertyValues("voicebot.platform.base-urls.XX=https://evil.example").run(context ->
                assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("adres tylko z mapy: kazdy region enuma ma wpis, null i usuniety wpis nie daja adresu")
    void baseUrlOnlyFromPlatformMap() {
        VoicebotPlatformProperties properties = new VoicebotPlatformProperties();
        for (VoicebotRegion region : VoicebotRegion.values()) {
            assertThat(properties.baseUrl(region).getScheme()).isEqualTo("https");
        }
        assertThatThrownBy(() -> properties.baseUrl(null)).isInstanceOf(IllegalArgumentException.class);

        properties.getBaseUrls().remove(VoicebotRegion.SG);
        assertThatThrownBy(() -> properties.baseUrl(VoicebotRegion.SG)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(properties::validate).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("base-urls.SG");
    }

    @Test
    @DisplayName("sufit globalny: pusty/0/ujemny = brak sufitu, dodatni zwracany")
    void globalCeiling() {
        runner.withPropertyValues("voicebot.platform.global-max-concurrent-calls=").run(context ->
                assertThat(context.getBean(VoicebotPlatformProperties.class).getGlobalMaxConcurrentCalls()).isNull());
        runner.withPropertyValues("voicebot.platform.global-max-concurrent-calls=0").run(context ->
                assertThat(context.getBean(VoicebotPlatformProperties.class).getGlobalMaxConcurrentCalls()).isNull());
        runner.withPropertyValues("voicebot.platform.global-max-concurrent-calls=25").run(context ->
                assertThat(context.getBean(VoicebotPlatformProperties.class).getGlobalMaxConcurrentCalls()).isEqualTo(25));
    }
}
