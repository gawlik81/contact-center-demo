package com.contactcenter.domain.mobiledevice;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("MobileVoiceIdentity (BE-350, ADR-18)")
class MobileVoiceIdentityTest {

    private static final UUID USER = UUID.fromString("01234567-89ab-cdef-0123-456789abcdef");
    private static final UUID INSTALLATION = UUID.fromString("89abcdef-0123-4567-89ab-cdef01234567");

    @Test
    @DisplayName("format: agent_<userId bez myślników>_<8 znaków instalacji>")
    void format() {
        assertThat(MobileVoiceIdentity.generate(USER, INSTALLATION))
                .isEqualTo("agent_0123456789abcdef0123456789abcdef_89abcdef");
    }

    @Test
    @DisplayName("tylko znaki alfanumeryczne i _ (zgodnie z CHECK chk_amd_voice_identity), długość mieści się w 121")
    void onlyAllowedCharacters() {
        for (int i = 0; i < 200; i++) {
            String identity = MobileVoiceIdentity.generate(UUID.randomUUID(), UUID.randomUUID());
            assertThat(identity).matches("^[A-Za-z0-9_]{1,121}$");
            assertThat(identity).doesNotContain("-");
        }
    }

    @Test
    @DisplayName("deterministyczna dla pary (agent, instalacja); inna instalacja = inna identity")
    void deterministic() {
        assertThat(MobileVoiceIdentity.generate(USER, INSTALLATION))
                .isEqualTo(MobileVoiceIdentity.generate(USER, INSTALLATION))
                .isNotEqualTo(MobileVoiceIdentity.generate(USER, UUID.fromString("ffffffff-0123-4567-89ab-cdef01234567")));
    }

    @Test
    @DisplayName("brak argumentu: IllegalArgumentException")
    void nullsRejected() {
        assertThatThrownBy(() -> MobileVoiceIdentity.generate(null, INSTALLATION))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MobileVoiceIdentity.generate(USER, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
