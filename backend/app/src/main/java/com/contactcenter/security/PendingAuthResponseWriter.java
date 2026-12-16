package com.contactcenter.security;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;

/**
 * BE-347: 403 {@code application/problem+json} for a request carrying a pending token (see {@link PendingAuth}).
 * Written directly to the response because {@link JwtAuthFilter} runs before the MVC exception handlers. The stable
 * machine-readable part is the {@code code} property ({@code MFA_REQUIRED} / {@code PASSWORD_CHANGE_REQUIRED}).
 */
final class PendingAuthResponseWriter {

    private PendingAuthResponseWriter() {
    }

    static void write(HttpServletResponse response, ObjectMapper objectMapper, PendingAuth pending) throws IOException {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.FORBIDDEN);
        problem.setType(URI.create(UnauthorizedResponseWriter.ERROR_BASE_URI + pending.problemType()));
        problem.setTitle(pending.title());
        problem.setDetail("Dokończ logowanie, aby korzystać z tego zasobu.");
        problem.setProperty("code", pending.errorCode());
        problem.setProperty("timestamp", Instant.now().toString());

        response.setStatus(HttpStatus.FORBIDDEN.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getWriter(), problem);
    }
}
