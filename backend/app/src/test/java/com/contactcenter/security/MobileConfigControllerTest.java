package com.contactcenter.security;

import com.contactcenter.api.public_.MobileConfigController;
import com.contactcenter.infrastructure.config.MobileAppProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** BE-371: wersje o niepoprawnym formacie degraduja do 0.0.0 (nigdy nie blokuja uzytkownikow); poprawne przechodza. */
@DisplayName("MobileConfigController - walidacja formatu wersji (BE-371)")
class MobileConfigControllerTest {

    private static MobileConfigController.PlatformVersions android(String min, String recommended) {
        MobileAppProperties properties = new MobileAppProperties();
        properties.getAndroid().setMinVersion(min);
        properties.getAndroid().setRecommendedVersion(recommended);
        return new MobileConfigController(properties).getConfig().getBody().android();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "1.2.3-beta", "v1.2", "1..2", "abc", "1.2.3.4.5"})
    @DisplayName("pusta lub niepoprawna wartosc -> 0.0.0")
    void invalidFallsBackToNoRestriction(String value) {
        MobileConfigController.PlatformVersions v = android(value, value);
        assertThat(v.minVersion()).isEqualTo("0.0.0");
        assertThat(v.recommendedVersion()).isEqualTo("0.0.0");
    }

    @Test
    @DisplayName("null -> 0.0.0, poprawne 1, 1.4, 1.4.2.7 (z trim) przechodza bez zmian")
    void nullAndValid() {
        assertThat(android(null, " 1.4.2.7 ")).isEqualTo(new MobileConfigController.PlatformVersions("0.0.0", "1.4.2.7"));
        assertThat(android("1", "1.4")).isEqualTo(new MobileConfigController.PlatformVersions("1", "1.4"));
    }
}
