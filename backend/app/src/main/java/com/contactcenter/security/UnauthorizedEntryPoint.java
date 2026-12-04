package com.contactcenter.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * {@code authenticationEntryPoint} łańcucha bezpieczeństwa jako bean (BE-257): brak lub unieważnione uwierzytelnienie
 * na chronionym zasobie -> 401 ProblemDetail zamiast domyślnego 403 ({@code Http403ForbiddenEntryPoint}); frontend
 * odświeża/wylogowuje wyłącznie na 401. Treść ({@code detail}) jest jednolita - patrz
 * {@link UnauthorizedResponseWriter#UNIFORM_DETAIL}. {@code accessDeniedHandler} (uwierzytelniony bez roli) pozostaje
 * domyślny -> 403.
 */
@Component
public class UnauthorizedEntryPoint implements AuthenticationEntryPoint {

    private final ObjectMapper objectMapper;
    private final UnauthorizedMetrics metrics;

    public UnauthorizedEntryPoint(ObjectMapper objectMapper, UnauthorizedMetrics metrics) {
        this.objectMapper = objectMapper;
        this.metrics = metrics;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException {
        metrics.record(UnauthorizedMetrics.reasonOf(request));
        UnauthorizedResponseWriter.write(response, objectMapper);
    }
}
