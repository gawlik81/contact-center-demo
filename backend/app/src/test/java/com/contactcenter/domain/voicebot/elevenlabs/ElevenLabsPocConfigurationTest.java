package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@DisplayName("ElevenLabs PoC - konfiguracja i flaga (BE-304)")
class ElevenLabsPocConfigurationTest {

    private static final String KEY = "super-secret-key";

    @Configuration
    @EnableConfigurationProperties(ElevenLabsPocProperties.class)
    @Import({ElevenLabsClient.class, ElevenLabsBotSessionStore.class, ElevenLabsVoicebot.class})
    static class Config {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Config.class)
            .withBean(ObjectMapper.class, () -> JsonMapper.builder().build())
            .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
            .withBean(TelephonyAdapter.class, () -> mock(TelephonyAdapter.class))
            .withBean(ContactEventService.class, () -> mock(ContactEventService.class));

    private static final String[] VALID = {
            "elevenlabs.poc.enabled=true",
            "elevenlabs.poc.tenant-id=aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
            "elevenlabs.poc.agent-id=agent_1",
            "elevenlabs.poc.api-key=" + KEY,
            "elevenlabs.poc.tool-secret=0123456789abcdef0123456789abcdef"};

    @Test
    @DisplayName("domyslnie wylaczone: brak beanow, puste zmienne env nie przeszkadzaja")
    void disabledByDefault() {
        runner.withPropertyValues("elevenlabs.poc.tenant-id=", "elevenlabs.poc.api-key=").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(ElevenLabsVoicebot.class);
            assertThat(context).doesNotHaveBean(ElevenLabsClient.class);
            assertThat(context).doesNotHaveBean(ElevenLabsBotSessionStore.class);
            assertThat(context.getBean(ElevenLabsPocProperties.class).isEnabled()).isFalse();
        });
    }

    @Test
    @DisplayName("wlaczone z kompletem wartosci: beany powstaja")
    void enabled() {
        runner.withPropertyValues(VALID).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ElevenLabsVoicebot.class);
        });
    }

    @ParameterizedTest
    @CsvSource({
            "elevenlabs.poc.tenant-id=, ELEVENLABS_POC_TENANT_ID",
            "elevenlabs.poc.agent-id=, ELEVENLABS_AGENT_ID",
            "elevenlabs.poc.api-key=, ELEVENLABS_API_KEY",
            "elevenlabs.poc.tool-secret=, ELEVENLABS_TOOL_SECRET",
            "elevenlabs.poc.tool-secret=too-short-secret, ELEVENLABS_TOOL_SECRET",
            "elevenlabs.poc.tool-secret=0123456789abcdef 0123456789abcdef, ELEVENLABS_TOOL_SECRET",
            "elevenlabs.poc.base-url=ftp://x, ELEVENLABS_BASE_URL",
            "elevenlabs.poc.base-url=http://api.elevenlabs.io, ELEVENLABS_BASE_URL",
            "elevenlabs.poc.base-url=http://127.0.0.1.evil.example, ELEVENLABS_BASE_URL",
            "elevenlabs.poc.base-url=http://localhost@evil.example, ELEVENLABS_BASE_URL",
            "elevenlabs.poc.connect-timeout=3s, ELEVENLABS_CONNECT_TIMEOUT",
            "elevenlabs.poc.read-timeout=5s, ELEVENLABS_READ_TIMEOUT",
            "elevenlabs.poc.read-timeout=0s, ELEVENLABS_READ_TIMEOUT"})
    @DisplayName("wlaczone z blednym ustawieniem: czytelny blad startu bez wartosci klucza")
    void invalidConfigurationFailsStartup(String override, String variable) {
        runner.withPropertyValues(VALID).withPropertyValues(override).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause().hasMessageContaining(variable)
                    .hasMessageNotContaining(KEY);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:8099", "http://127.0.0.1:8099", "http://[::1]:8099", "https://other.example"})
    @DisplayName("http dozwolone tylko dla loopbacku, https dla dowolnego hosta")
    void acceptedBaseUrls(String url) {
        runner.withPropertyValues(VALID).withPropertyValues("elevenlabs.poc.base-url=" + url)
                .run(context -> assertThat(context).hasNotFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "TRUE", "1", "yes", "on"})
    @DisplayName("kazda wartosc wiazana jako true tworzy wszystkie beany")
    void everyTruthyValueEnablesAllBeans(String value) {
        runner.withPropertyValues(VALID).withPropertyValues("elevenlabs.poc.enabled=" + value).run(context -> {
            assertThat(context).hasSingleBean(ElevenLabsClient.class);
            assertThat(context).hasSingleBean(ElevenLabsBotSessionStore.class);
            assertThat(context).hasSingleBean(ElevenLabsVoicebot.class);
            assertThat(context.getBean(ElevenLabsPocProperties.class).isEnabled()).isTrue();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "0", "no", "off", ""})
    @DisplayName("wartosci falszywe i pusta: wylaczone w properties i bez beanow")
    void falsyValuesDisable(String value) {
        runner.withPropertyValues(VALID).withPropertyValues("elevenlabs.poc.enabled=" + value).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(ElevenLabsVoicebot.class);
            assertThat(context.getBean(ElevenLabsPocProperties.class).isEnabled()).isFalse();
        });
    }

    @Test
    @DisplayName("nieczytelna wartosc flagi: blad startu wskazujacy wlasciwosc")
    void unparsableFlagFailsStartup() {
        runner.withPropertyValues(VALID).withPropertyValues("elevenlabs.poc.enabled=tak").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("elevenlabs.poc.enabled");
        });
    }

    @Test
    @DisplayName("klucz z niedozwolonym znakiem: blad startu nie cytuje klucza")
    void apiKeyWithIllegalCharacter() {
        runner.withPropertyValues(VALID).withPropertyValues("elevenlabs.poc.api-key=ab\u0001cd-secret").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("ELEVENLABS_API_KEY")
                    .hasMessageNotContaining("cd-secret");
        });
    }
}
