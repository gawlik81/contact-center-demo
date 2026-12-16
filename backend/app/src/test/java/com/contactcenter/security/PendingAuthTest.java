package com.contactcenter.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("PendingAuth (BE-347)")
class PendingAuthTest {

    @Test
    @DisplayName("kody błędów i nazwy claimu to kontrakt z FE")
    void contractIsStable() {
        assertThat(PendingAuth.CLAIM).isEqualTo("pending");
        assertThat(PendingAuth.MFA.errorCode()).isEqualTo("MFA_REQUIRED");
        assertThat(PendingAuth.PASSWORD_CHANGE.errorCode()).isEqualTo("PASSWORD_CHANGE_REQUIRED");
    }

    @Test
    @DisplayName("allows: tylko POST na dokładną ścieżkę z listy kroku")
    void allowListIsExactAndPostOnly() {
        assertThat(PendingAuth.MFA.allows("POST", "/api/auth/mfa/verify")).isTrue();
        assertThat(PendingAuth.MFA.allows("POST", "/api/auth/logout")).isTrue();
        assertThat(PendingAuth.MFA.allows("POST", "/api/auth/change-password")).isFalse();
        assertThat(PendingAuth.MFA.allows("GET", "/api/auth/mfa/verify")).isFalse();
        assertThat(PendingAuth.MFA.allows("POST", "/api/auth/mfa/verify/x")).isFalse();
        assertThat(PendingAuth.PASSWORD_CHANGE.allows("POST", "/api/auth/change-password")).isTrue();
        assertThat(PendingAuth.PASSWORD_CHANGE.allows("POST", "/api/auth/mfa/verify")).isFalse();
        assertThat(PendingAuth.PASSWORD_CHANGE.allows("POST", null)).isFalse();
    }

    @Test
    @DisplayName("fromClaim: brak = token pełny, nieznana wartość = odmowa (nie token pełny)")
    void fromClaim() {
        assertThat(PendingAuth.fromClaim(null)).isNull();
        assertThat(PendingAuth.fromClaim(" ")).isNull();
        assertThat(PendingAuth.fromClaim("MFA")).isEqualTo(PendingAuth.MFA);
        assertThatThrownBy(() -> PendingAuth.fromClaim("SOMETHING")).isInstanceOf(IllegalArgumentException.class);
    }
}
