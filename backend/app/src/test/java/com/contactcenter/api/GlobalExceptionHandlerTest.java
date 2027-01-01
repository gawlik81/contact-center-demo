package com.contactcenter.api;

import com.twilio.exception.ApiException;
import com.contactcenter.domain.telephony.TwilioErrors;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.support.PhoneLeakCapture;
import com.contactcenter.domain.email.EmailAttachmentAccessDeniedException;
import com.contactcenter.domain.exception.ConflictException;
import com.contactcenter.domain.exception.CrossTenantAccessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Testy jednostkowe dla {@link GlobalExceptionHandler}.
 *
 * <p>Weryfikuje:
 * <ul>
 *   <li>HTTP 403 dla {@link CrossTenantAccessException} (kryterium akceptacji BE-002)</li>
 *   <li>HTTP 403 dla {@link AccessDeniedException} (Spring Security)</li>
 *   <li>HTTP 422 dla błędów walidacji Bean Validation</li>
 *   <li>HTTP 500 dla nieobsługiwanych wyjątków</li>
 *   <li>Format odpowiedzi RFC 7807 Problem Details</li>
 * </ul>
 */
@DisplayName("GlobalExceptionHandler – obsługa wyjątków REST API (RFC 7807)")
class GlobalExceptionHandlerTest {

    private static final UUID RESOURCE_ID  = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
    private static final UUID TENANT_A     = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID TENANT_B     = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private GlobalExceptionHandler handler;
    private WebRequest webRequest;

    @BeforeEach
    void setUp() {
        handler = new GlobalExceptionHandler();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/contacts/" + RESOURCE_ID);
        webRequest = new ServletWebRequest(request);
    }

    @Test
    @DisplayName("BE-271: InvalidTokenException -> 401 z jednolitym detail (nie z komunikatem wyjątku)")
    void invalidToken_returnsUniformDetail() {
        ResponseEntity<ProblemDetail> response = handler.handleInvalidTokenException(
                new com.contactcenter.domain.user.InvalidTokenException("sekretny-powod"), webRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getBody().getDetail())
                .isEqualTo(com.contactcenter.security.AuthErrorMessages.UNIFORM_DETAIL);
    }

    @Test
    @DisplayName("BE-374: ContactAnonymizedException -> 409 z error=CONTACT_ANONYMIZED, bez wartosci w detail")
    void contactAnonymized_returns409WithCode() {
        ResponseEntity<ProblemDetail> response = handler.handleInvalidOperationException(
                new com.contactcenter.domain.exception.ContactAnonymizedException(RESOURCE_ID), webRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody().getProperties()).containsEntry("error", "CONTACT_ANONYMIZED");
        assertThat(response.getBody().getDetail()).contains(RESOURCE_ID.toString());
    }

    // =========================================================================
    // Testy CrossTenantAccessException – kryterium akceptacji BE-002
    // =========================================================================

    @Nested
    @DisplayName("CrossTenantAccessException – HTTP 403 (kryterium BE-002)")
    class CrossTenantAccessExceptionTests {

        @Test
        @DisplayName("próba dostępu cross-tenant zwraca HTTP 403 (nie 404)")
        void crossTenantAccess_returns403NotFound() {
            CrossTenantAccessException ex = new CrossTenantAccessException(
                    RESOURCE_ID, TENANT_A, TENANT_B
            );

            ResponseEntity<ProblemDetail> response = handler.handleCrossTenantAccessException(ex, webRequest);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(response.getStatusCode().value()).isEqualTo(403);
        }

        @Test
        @DisplayName("odpowiedź jest w formacie RFC 7807 Problem Details")
        void crossTenantAccess_responseIsProblemDetail() {
            CrossTenantAccessException ex = new CrossTenantAccessException(
                    RESOURCE_ID, TENANT_A, TENANT_B
            );

            ResponseEntity<ProblemDetail> response = handler.handleCrossTenantAccessException(ex, webRequest);

            ProblemDetail problem = response.getBody();
            assertThat(problem).isNotNull();
            assertThat(problem.getStatus()).isEqualTo(403);
            assertThat(problem.getType().toString()).contains("cross-tenant-access-denied");
            assertThat(problem.getTitle()).isNotBlank();
            assertThat(problem.getDetail()).isNotBlank();
        }

        @Test
        @DisplayName("odpowiedź nie ujawnia do którego tenanta należy zasób")
        void crossTenantAccess_responseDoesNotRevealResourceTenant() {
            CrossTenantAccessException ex = new CrossTenantAccessException(
                    RESOURCE_ID, TENANT_A, TENANT_B
            );

            ResponseEntity<ProblemDetail> response = handler.handleCrossTenantAccessException(ex, webRequest);

            ProblemDetail problem = response.getBody();
            assertThat(problem).isNotNull();
            // Komunikat dla klienta nie może ujawniać tenant_id zasobu
            String detail = problem.getDetail();
            assertThat(detail).doesNotContain(TENANT_B.toString());
            assertThat(detail).doesNotContain(TENANT_A.toString());
        }

        @Test
        @DisplayName("odpowiedź zawiera timestamp")
        void crossTenantAccess_responseContainsTimestamp() {
            CrossTenantAccessException ex = new CrossTenantAccessException(
                    RESOURCE_ID, TENANT_A
            );

            ResponseEntity<ProblemDetail> response = handler.handleCrossTenantAccessException(ex, webRequest);

            ProblemDetail problem = response.getBody();
            assertThat(problem).isNotNull();
            assertThat(problem.getProperties()).containsKey("timestamp");
        }

        @Test
        @DisplayName("bezpieczna wersja (bez resourceTenantId) też zwraca HTTP 403")
        void crossTenantAccess_safeVersion_returns403() {
            // Wersja bez ujawniania resourceTenantId
            CrossTenantAccessException ex = new CrossTenantAccessException(
                    RESOURCE_ID, TENANT_A
            );

            ResponseEntity<ProblemDetail> response = handler.handleCrossTenantAccessException(ex, webRequest);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        }
    }

    // =========================================================================
    // Testy EmailAttachmentAccessDeniedException – BE-143
    // =========================================================================

    @Nested
    @DisplayName("EmailAttachmentAccessDeniedException – HTTP 403 (BE-143)")
    class EmailAttachmentAccessDeniedExceptionTests {

        @Test
        @DisplayName("obcy s3Key załącznika zwraca HTTP 403 (nie 400)")
        void emailAttachmentAccessDenied_returns403() {
            EmailAttachmentAccessDeniedException ex =
                    new EmailAttachmentAccessDeniedException("Załącznik wskazuje na obiekt S3 spoza dozwolonego zakresu tenanta");

            ResponseEntity<ProblemDetail> response = handler.handleEmailAttachmentAccessDeniedException(ex, webRequest);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(response.getStatusCode().value()).isEqualTo(403);
        }

        @Test
        @DisplayName("odpowiedź jest w formacie RFC 7807 Problem Details i zawiera timestamp")
        void emailAttachmentAccessDenied_responseIsProblemDetail() {
            EmailAttachmentAccessDeniedException ex =
                    new EmailAttachmentAccessDeniedException("Załącznik wskazuje na obiekt S3 spoza dozwolonego zakresu tenanta");

            ResponseEntity<ProblemDetail> response = handler.handleEmailAttachmentAccessDeniedException(ex, webRequest);

            ProblemDetail problem = response.getBody();
            assertThat(problem).isNotNull();
            assertThat(problem.getStatus()).isEqualTo(403);
            assertThat(problem.getType().toString()).contains("email-attachment-access-denied");
            assertThat(problem.getTitle()).isNotBlank();
            assertThat(problem.getDetail()).isNotBlank();
            assertThat(problem.getProperties()).containsKey("timestamp");
        }

        @Test
        @DisplayName("odpowiedź dla klienta nie ujawnia surowego s3Key z komunikatu wyjątku")
        void emailAttachmentAccessDenied_responseDoesNotLeakRawKey() {
            String foreignKey = "email-attachments/" + TENANT_B + "/x/plik.pdf";
            EmailAttachmentAccessDeniedException ex =
                    new EmailAttachmentAccessDeniedException("s3Key spoza allow-listy: " + foreignKey);

            ResponseEntity<ProblemDetail> response = handler.handleEmailAttachmentAccessDeniedException(ex, webRequest);

            ProblemDetail problem = response.getBody();
            assertThat(problem).isNotNull();
            assertThat(problem.getDetail()).doesNotContain(foreignKey).doesNotContain(TENANT_B.toString());
        }
    }

    // =========================================================================
    // Testy ConflictException – BE129-02 (code review BE-129, 2026-09-24)
    // =========================================================================

    @Nested
    @DisplayName("ConflictException – HTTP 409 (BE-008, reużyte BE-129 dla rekordów \"w toku\")")
    class ConflictExceptionTests {

        @Test
        @DisplayName("konflikt stanu zasobu zwraca HTTP 409")
        void conflict_returns409() {
            ConflictException ex = new ConflictException("Klient ma powiązany rekord w trakcie realizacji "
                    + "połączenia — anonimizacja odrzucona: customerId=" + RESOURCE_ID);

            ResponseEntity<ProblemDetail> response = handler.handleConflictException(ex, webRequest);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(response.getStatusCode().value()).isEqualTo(409);
        }

        @Test
        @DisplayName("odpowiedź jest w formacie RFC 7807 Problem Details i niesie oryginalny komunikat")
        void conflict_responseIsProblemDetail_carriesOriginalMessage() {
            ConflictException ex = new ConflictException("Klient ma powiązany rekord w trakcie realizacji "
                    + "połączenia — anonimizacja odrzucona: customerId=" + RESOURCE_ID);

            ResponseEntity<ProblemDetail> response = handler.handleConflictException(ex, webRequest);

            ProblemDetail problem = response.getBody();
            assertThat(problem).isNotNull();
            assertThat(problem.getStatus()).isEqualTo(409);
            assertThat(problem.getType().toString()).contains("conflict");
            assertThat(problem.getTitle()).isNotBlank();
            assertThat(problem.getDetail()).contains(RESOURCE_ID.toString());
            assertThat(problem.getProperties()).containsKey("timestamp");
        }
    }

    // =========================================================================
    // Testy AccessDeniedException (Spring Security)
    // =========================================================================

    @Nested
    @DisplayName("AccessDeniedException – HTTP 403 (Spring Security)")
    class AccessDeniedExceptionTests {

        @Test
        @DisplayName("brak uprawnień zwraca HTTP 403")
        void accessDenied_returns403() {
            AccessDeniedException ex = new AccessDeniedException("Access is denied");

            ResponseEntity<ProblemDetail> response = handler.handleAccessDeniedException(ex, webRequest);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        }

        @Test
        @DisplayName("odpowiedź jest w formacie RFC 7807 Problem Details")
        void accessDenied_responseIsProblemDetail() {
            AccessDeniedException ex = new AccessDeniedException("Access is denied");

            ResponseEntity<ProblemDetail> response = handler.handleAccessDeniedException(ex, webRequest);

            ProblemDetail problem = response.getBody();
            assertThat(problem).isNotNull();
            assertThat(problem.getStatus()).isEqualTo(403);
            assertThat(problem.getType().toString()).contains("access-denied");
            assertThat(problem.getTitle()).isNotBlank();
        }
    }

    // =========================================================================
    // Testy MethodArgumentNotValidException (walidacja Bean Validation)
    // =========================================================================

    @Nested
    @DisplayName("MethodArgumentNotValidException – HTTP 422 (walidacja)")
    class ValidationExceptionTests {

        @Test
        @DisplayName("błąd walidacji zwraca HTTP 422")
        void validationError_returns422() {
            MethodArgumentNotValidException ex = buildValidationException("email", "must be a valid email");

            ResponseEntity<ProblemDetail> response = handler.handleValidationException(ex, webRequest);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            assertThat(response.getStatusCode().value()).isEqualTo(422);
        }

        @Test
        @DisplayName("odpowiedź zawiera mapę błędów walidacji z nazwami pól")
        void validationError_responseContainsFieldErrors() {
            MethodArgumentNotValidException ex = buildValidationException("email", "must be a valid email");

            ResponseEntity<ProblemDetail> response = handler.handleValidationException(ex, webRequest);

            ProblemDetail problem = response.getBody();
            assertThat(problem).isNotNull();
            assertThat(problem.getProperties()).containsKey("errors");

            @SuppressWarnings("unchecked")
            var errors = (java.util.Map<String, String>) problem.getProperties().get("errors");
            assertThat(errors).containsKey("email");
            assertThat(errors.get("email")).isEqualTo("must be a valid email");
        }

        @Test
        @DisplayName("odpowiedź jest w formacie RFC 7807 z type validation-failed")
        void validationError_responseIsProblemDetail() {
            MethodArgumentNotValidException ex = buildValidationException("name", "must not be blank");

            ResponseEntity<ProblemDetail> response = handler.handleValidationException(ex, webRequest);

            ProblemDetail problem = response.getBody();
            assertThat(problem).isNotNull();
            assertThat(problem.getType().toString()).contains("validation-failed");
            assertThat(problem.getTitle()).isNotBlank();
            assertThat(problem.getDetail()).isNotBlank();
        }

        @Test
        @DisplayName("wiele błędów walidacji na różnych polach – wszystkie w mapie errors")
        void multipleValidationErrors_allFieldsInErrorsMap() {
            MethodArgumentNotValidException ex = buildMultiFieldValidationException();

            ResponseEntity<ProblemDetail> response = handler.handleValidationException(ex, webRequest);

            ProblemDetail problem = response.getBody();
            assertThat(problem).isNotNull();
            assertThat(problem.getProperties()).containsKey("errors");

            @SuppressWarnings("unchecked")
            var errors = (java.util.Map<String, String>) problem.getProperties().get("errors");
            assertThat(errors).containsKey("email");
            assertThat(errors).containsKey("name");
        }

        // Helper: buduje MethodArgumentNotValidException z jednym błędem pola
        private MethodArgumentNotValidException buildValidationException(String field, String message) {
            BindingResult bindingResult = mock(BindingResult.class);
            FieldError fieldError = new FieldError("object", field, message);
            when(bindingResult.getFieldErrors()).thenReturn(List.of(fieldError));

            MethodArgumentNotValidException ex = mock(MethodArgumentNotValidException.class);
            when(ex.getBindingResult()).thenReturn(bindingResult);
            return ex;
        }

        // Helper: buduje MethodArgumentNotValidException z wieloma błędami
        private MethodArgumentNotValidException buildMultiFieldValidationException() {
            BindingResult bindingResult = mock(BindingResult.class);
            List<FieldError> errors = List.of(
                    new FieldError("object", "email", "must be a valid email"),
                    new FieldError("object", "name", "must not be blank")
            );
            when(bindingResult.getFieldErrors()).thenReturn(errors);

            MethodArgumentNotValidException ex = mock(MethodArgumentNotValidException.class);
            when(ex.getBindingResult()).thenReturn(bindingResult);
            return ex;
        }
    }

    // =========================================================================
    // Testy ogólnego handlera Exception
    // =========================================================================

    @Nested
    @DisplayName("BusinessValidationException / IllegalArgumentException (BE-200)")
    class BusinessValidationTests {

        @Test
        @DisplayName("BusinessValidationException -> 422 invalid-argument z komunikatem w detail")
        void businessValidation_returns422WithMessage() {
            ResponseEntity<ProblemDetail> response = handler.handleBusinessValidationException(
                    new com.contactcenter.domain.exception.BusinessValidationException("Email jest zajęty"),
                    webRequest);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            ProblemDetail problem = response.getBody();
            assertThat(problem).isNotNull();
            assertThat(problem.getType().toString()).endsWith("invalid-argument");
            assertThat(problem.getTitle()).isEqualTo("Nieprawidłowe dane");
            assertThat(problem.getDetail()).isEqualTo("Email jest zajęty");
            assertThat(problem.getProperties()).containsKey("timestamp");
        }

        @Test
        @DisplayName("IllegalArgumentException -> 500 internal-error, komunikat nie trafia do odpowiedzi")
        void illegalArgument_returns500WithoutMessage() {
            ResponseEntity<ProblemDetail> response = handler.handleIllegalArgumentException(
                    new IllegalArgumentException("No enum constant com.contactcenter.Foo.BAR"), webRequest);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
            ProblemDetail problem = response.getBody();
            assertThat(problem).isNotNull();
            assertThat(problem.getType().toString()).endsWith("internal-error");
            assertThat(problem.getDetail()).isEqualTo(
                    "Wystąpił nieoczekiwany błąd. Spróbuj ponownie lub skontaktuj się z administratorem.");
            assertThat(problem.getProperties()).containsKey("timestamp");
        }
    }

    @Nested
    @DisplayName("Exception (fallback) – HTTP 500")
    class GenericExceptionTests {

        @Test
        @DisplayName("nieobsługiwany wyjątek zwraca HTTP 500")
        void unexpectedException_returns500() {
            RuntimeException ex = new RuntimeException("Nieoczekiwany błąd DB");

            ResponseEntity<ProblemDetail> response = handler.handleGenericException(ex, webRequest);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        }

        @Test
        @DisplayName("odpowiedź HTTP 500 jest w formacie RFC 7807")
        void unexpectedException_responseIsProblemDetail() {
            RuntimeException ex = new RuntimeException("Nieoczekiwany błąd");

            ResponseEntity<ProblemDetail> response = handler.handleGenericException(ex, webRequest);

            ProblemDetail problem = response.getBody();
            assertThat(problem).isNotNull();
            assertThat(problem.getStatus()).isEqualTo(500);
            assertThat(problem.getType().toString()).contains("internal-error");
            assertThat(problem.getTitle()).isNotBlank();
        }

        @Test
        @DisplayName("odpowiedź HTTP 500 nie ujawnia szczegółów błędu klientowi")
        void unexpectedException_responseDoesNotRevealInternalDetails() {
            RuntimeException ex = new RuntimeException("SQL error: table tenant not found");

            ResponseEntity<ProblemDetail> response = handler.handleGenericException(ex, webRequest);

            ProblemDetail problem = response.getBody();
            assertThat(problem).isNotNull();
            // Komunikat nie może zawierać szczegółów wewnętrznych (np. SQL stacktrace)
            assertThat(problem.getDetail()).doesNotContain("SQL error");
            assertThat(problem.getDetail()).doesNotContain("tenant not found");
        }

        @Test
        @DisplayName("odpowiedź HTTP 500 zawiera timestamp")
        void unexpectedException_responseContainsTimestamp() {
            Exception ex = new Exception("Błąd");

            ResponseEntity<ProblemDetail> response = handler.handleGenericException(ex, webRequest);

            ProblemDetail problem = response.getBody();
            assertThat(problem).isNotNull();
            assertThat(problem.getProperties()).containsKey("timestamp");
        }
    }

    @Nested
    @DisplayName("ResponseStatusException – zwraca własny status (nie 500)")
    class ResponseStatusExceptionTests {

        @Test
        @DisplayName("4xx: status, detail i message z reason, timestamp")
        void clientError() {
            ResponseEntity<ProblemDetail> response = handler.handleResponseStatusException(
                    new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND, "Brak EML"),
                    webRequest);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            ProblemDetail p = response.getBody();
            assertThat(p).isNotNull();
            assertThat(p.getStatus()).isEqualTo(404);
            assertThat(p.getDetail()).isEqualTo("Brak EML");
            assertThat(p.getProperties()).containsEntry("message", "Brak EML").containsKey("timestamp");
        }

        @Test
        @DisplayName("5xx: zachowuje status 503 i komunikat")
        void serverError() {
            ResponseEntity<ProblemDetail> response = handler.handleResponseStatusException(
                    new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                            "S3 niedostepny", new RuntimeException("cause")),
                    webRequest);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(response.getBody().getProperties()).containsEntry("message", "S3 niedostepny");
        }

        @Test
        @DisplayName("null reason: detail i message = reason phrase statusu")
        void nullReason() {
            ResponseEntity<ProblemDetail> response = handler.handleResponseStatusException(
                    new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST), webRequest);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody().getDetail()).isEqualTo("Bad Request");
            assertThat(response.getBody().getProperties()).containsEntry("message", "Bad Request");
        }
    }

    @Test
    @DisplayName("BE-469: blad Twilio z numerem w komunikacie - brak numeru w odpowiedzi i logu, status bez zmian (404)")
    void telephonyExceptionFromTwilioDoesNotLeakTheNumber() {
        ApiException cause = new ApiException("Invalid number " + PhoneLeakCapture.NUMBER, 21211, null, 400, null);
        TelephonyAdapter.TelephonyException ex = new TelephonyAdapter.TelephonyException("call-1",
                "Nie można zainicjować połączenia przez Twilio: " + TwilioErrors.describe(cause), cause);

        try (PhoneLeakCapture logs = new PhoneLeakCapture()) {
            var response = handler.handleTelephonyException(ex, webRequest);

            assertThat(response.getStatusCode().value()).isEqualTo(404);
            assertThat(response.getBody().getDetail())
                    .contains("code=21211 status=400").doesNotContain(PhoneLeakCapture.DIGITS);
            assertThat(logs.text()).doesNotContain(PhoneLeakCapture.DIGITS);
        }
    }
}
