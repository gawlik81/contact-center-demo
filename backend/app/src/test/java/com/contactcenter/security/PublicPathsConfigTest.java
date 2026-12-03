package com.contactcenter.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("PublicPathsConfig.isPublic (BE-263): jedno zrodlo prawdy dla TenantFilter i JwtAuthFilter")
class PublicPathsConfigTest {

    static Stream<String> prefixes() {
        return PublicPathsConfig.PUBLIC_PREFIXES.stream();
    }

    @ParameterizedTest
    @MethodSource("prefixes")
    @DisplayName("kazdy prefiks i prefiks+sufiks jest publiczny")
    void everyPrefixIsPublic(String prefix) {
        assertThat(PublicPathsConfig.isPublic(prefix)).isTrue();
        assertThat(PublicPathsConfig.isPublic(prefix + "x/y")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/agents", "/api/auth/mfa/verify", "/api/auth/logout", "/api/integrations"})
    @DisplayName("sciezki chronione nie sa publiczne")
    void protectedPathsAreNotPublic(String path) {
        assertThat(PublicPathsConfig.isPublic(path)).isFalse();
    }

    @Test
    @DisplayName("null -> false")
    void nullIsNotPublic() {
        assertThat(PublicPathsConfig.isPublic(null)).isFalse();
    }

    /**
     * Charakterystyka znanego problemu P4: prefiksy bez koncowego slasha ({@code /ws}, {@code /api/logs})
     * lapia look-alike. Dzis brak takich mapowan; jesli prefiksy dostana slash, ZAKTUALIZUJ ten test.
     */
    @ParameterizedTest
    @ValueSource(strings = {"/wsfoo", "/api/logsX"})
    @DisplayName("P4 (znane): look-alike prefiksow bez slasha sa traktowane jako publiczne")
    void lookAlikePathsMatchSlashlessPrefixes(String path) {
        assertThat(PublicPathsConfig.isPublic(path)).isTrue();
    }
}
