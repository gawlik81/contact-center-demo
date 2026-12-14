package com.contactcenter.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Light unit test (no Spring context) of the {@code authenticationManager} bean of {@link SecurityConfig}: an unknown
 * user and a wrong password must be indistinguishable for the caller, and a successful login must not leak the
 * credentials in the returned {@link Authentication}.
 */
@DisplayName("SecurityConfig.authenticationManager")
class AuthenticationManagerBeanTest {

    private static final String KNOWN = "tenant:agent@example.com";
    private static final String PASSWORD = "correct-horse-battery";

    private AuthenticationManager manager;

    @BeforeEach
    void setUp() {
        PasswordEncoder encoder = new BCryptPasswordEncoder(4);
        UserDetailsServiceImpl userDetailsService = mock(UserDetailsServiceImpl.class);
        when(userDetailsService.loadUserByUsername(anyString())).thenAnswer(inv -> {
            if (KNOWN.equals(inv.getArgument(0))) {
                return User.withUsername(KNOWN).password(encoder.encode(PASSWORD)).roles("AGENT").build();
            }
            throw new UsernameNotFoundException("not found");
        });

        SecurityConfig config = new SecurityConfig(mock(TenantFilter.class), mock(JwtAuthFilter.class),
                userDetailsService, encoder, mock(UnauthorizedEntryPoint.class));
        manager = config.authenticationManager(mock(ApplicationEventPublisher.class));
    }

    private static UsernamePasswordAuthenticationToken token(String username, String password) {
        return UsernamePasswordAuthenticationToken.unauthenticated(username, password);
    }

    @Test
    @DisplayName("wrong password and unknown user: same exception type and message (no user enumeration)")
    void wrongPasswordAndUnknownUserAreIndistinguishable() {
        Throwable wrongPassword = org.assertj.core.api.Assertions
                .catchThrowable(() -> manager.authenticate(token(KNOWN, "wrong")));
        Throwable unknownUser = org.assertj.core.api.Assertions
                .catchThrowable(() -> manager.authenticate(token("tenant:nobody@example.com", "wrong")));

        assertThat(wrongPassword).isExactlyInstanceOf(BadCredentialsException.class);
        assertThat(unknownUser).isExactlyInstanceOf(BadCredentialsException.class);
        assertThat(unknownUser.getMessage()).isEqualTo(wrongPassword.getMessage());
    }

    @Test
    @DisplayName("unknown user never surfaces UsernameNotFoundException")
    void unknownUserDoesNotLeakUsernameNotFound() {
        assertThatThrownBy(() -> manager.authenticate(token("tenant:nobody@example.com", PASSWORD)))
                .isExactlyInstanceOf(BadCredentialsException.class);
    }

    @Test
    @DisplayName("successful login: authenticated, credentials erased")
    void successfulLoginErasesCredentials() {
        Authentication result = manager.authenticate(token(KNOWN, PASSWORD));

        assertThat(result.isAuthenticated()).isTrue();
        assertThat(result.getCredentials()).isNull();
        assertThat(result.getName()).isEqualTo(KNOWN);
    }
}
