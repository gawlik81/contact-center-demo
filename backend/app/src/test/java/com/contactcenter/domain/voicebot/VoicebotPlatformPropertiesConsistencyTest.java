package com.contactcenter.domain.voicebot;

import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConfigResponse;
import com.contactcenter.domain.audit.AuditLogService;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BE-323: {@link VoicebotPlatformProperties} is the single source of the platform ceiling and the tool secret grace.
 * The config service (effectiveMaxConcurrentCalls) reads the same bean the slot counter (BE-327) will read.
 */
@DisplayName("BE-323: jedno zrodlo prawdy dla sufitu i grace w VoicebotPlatformProperties")
class VoicebotPlatformPropertiesConsistencyTest {

    private static final UUID TENANT = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");

    @Configuration
    @EnableConfigurationProperties(VoicebotPlatformProperties.class)
    static class Config {}

    /** Built with the constructor Spring uses, from the bound properties bean. */
    private static VoicebotConfigServiceImpl serviceOn(VoicebotPlatformProperties properties) {
        TenantVoicebotConfigRepository repository = mock(TenantVoicebotConfigRepository.class);
        TenantVoicebotConfig stored = TenantVoicebotConfig.newFor(TENANT);
        stored.setAgentId("agent_1");
        stored.setApiKey("sk_unit_test_KEY_0123456789abcdef");
        stored.setToolSecret(new byte[32], Instant.parse("2026-12-01T10:00:00Z"));
        ReflectionTestUtils.setField(stored, "id", UUID.randomUUID());
        when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(stored));
        TenantService tenantService = mock(TenantService.class);
        when(tenantService.isAiAgentsEnabled(any())).thenReturn(true);
        return new VoicebotConfigServiceImpl(repository, tenantService, mock(AuditLogService.class),
                JsonMappers.legacy(), "https://cc.example.com", properties, new MockEnvironment());
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Config.class);

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("sufit z voicebot.platform.global-max-concurrent-calls = effectiveMaxConcurrentCalls bez limitu tenanta")
    void configServiceReadsTheSharedCeiling() {
        runner.withPropertyValues("voicebot.platform.global-max-concurrent-calls=7").run(context -> {
            TenantContext.setTenantId(TENANT);
            VoicebotConfigResponse response = serviceOn(context.getBean(VoicebotPlatformProperties.class)).get(TENANT);

            assertThat(context.getBean(VoicebotPlatformProperties.class).getGlobalMaxConcurrentCalls()).isEqualTo(7);
            assertThat(response.effectiveMaxConcurrentCalls()).isEqualTo(7);
        });
    }

    @Test
    @DisplayName("bez sufitu: effectiveMaxConcurrentCalls = brak limitu (null)")
    void noCeilingMeansNoPlatformLimit() {
        runner.run(context -> {
            TenantContext.setTenantId(TENANT);

            assertThat(context.getBean(VoicebotPlatformProperties.class).getGlobalMaxConcurrentCalls()).isNull();
            assertThat(serviceOn(context.getBean(VoicebotPlatformProperties.class)).get(TENANT).effectiveMaxConcurrentCalls())
                    .isNull();
        });
    }

    /** Independent of the working directory: from the compiled class up to the module, then src/main/java. */
    private static java.nio.file.Path sourceRoot() throws Exception {
        java.nio.file.Path dir = java.nio.file.Path.of(
                VoicebotPlatformProperties.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        while (dir != null && !java.nio.file.Files.isDirectory(dir.resolve("src/main/java"))) {
            dir = dir.getParent();
        }
        assertThat(dir).as("module root").isNotNull();
        return dir.resolve("src/main/java");
    }

    @Test
    @DisplayName("stara zgadnieta nazwa nie istnieje poza platforma: zadna klasa produkcyjna nie czyta jej przez @Value")
    void noProductionClassReadsPlatformKeysByValue() throws Exception {
        try (var files = java.nio.file.Files.walk(sourceRoot())) {
            assertThat(files.filter(f -> f.toString().endsWith(".java")).filter(f -> {
                try {
                    String text = java.nio.file.Files.readString(f);
                    return text.contains("${voicebot.platform.") || text.contains("${voicebot.tool-secret.transition");
                } catch (java.io.IOException e) {
                    throw new IllegalStateException(e);
                }
            })).isEmpty();
        }
    }

    @Test
    @DisplayName("tool-secret-grace z platformy; domyslnie 24 h, rotacja czyta ten sam bean")
    void toolSecretGraceDefaultAndOverride() {
        runner.run(context -> assertThat(context.getBean(VoicebotPlatformProperties.class).getToolSecretGrace())
                .isEqualTo(Duration.ofHours(24)));
        runner.withPropertyValues("voicebot.platform.tool-secret-grace=PT2H").run(context ->
                assertThat(context.getBean(VoicebotPlatformProperties.class).getToolSecretGrace())
                        .isEqualTo(Duration.ofHours(2)));
    }
}
