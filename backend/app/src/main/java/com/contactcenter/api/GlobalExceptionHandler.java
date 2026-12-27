package com.contactcenter.api;

import com.contactcenter.domain.email.EmailAttachmentAccessDeniedException;
import com.contactcenter.domain.email.TemplateRenderException;
import com.contactcenter.domain.exception.AiConfigNotFoundException;
import com.contactcenter.domain.exception.BusinessValidationException;
import com.contactcenter.domain.exception.AiSummaryGenerationException;
import com.contactcenter.domain.exception.ConflictException;
import com.contactcenter.domain.idempotency.IdempotencyConflictException;
import com.contactcenter.domain.mobiledevice.VoiceEndpointConflictException;
import com.contactcenter.domain.user.MfaFieldNotSupportedException;
import com.contactcenter.domain.user.MfaResetConflictException;
import com.contactcenter.domain.plugin.runtime.PluginActivationException;
import com.contactcenter.domain.plugin.runtime.PluginActivationRefusedException;
import com.contactcenter.domain.plugin.runtime.PluginActivationTimeoutException;
import com.contactcenter.domain.plugin.runtime.PluginLifecycleCapacityException;
import com.contactcenter.domain.plugin.runtime.PluginQuarantinedException;
import com.contactcenter.domain.exception.EtlSyncInProgressException;
import com.contactcenter.domain.voicebot.VoicebotConfigConflictException;
import com.contactcenter.domain.ivr.IvrDefinitionValidationException;
import com.contactcenter.domain.voicebot.VoicebotConfigValidationException;
import com.contactcenter.domain.voicebot.VoicebotConnectionTestRateLimitedException;
import com.contactcenter.domain.voicebot.VoicebotSecretRateLimitedException;
import com.contactcenter.domain.exception.RoutingRuleConflictException;
import com.contactcenter.domain.exception.TwilioApiException;
import com.contactcenter.domain.exception.WhatsAppApiException;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.exception.AgentLockTimeoutException;
import com.contactcenter.domain.exception.CrossTenantAccessException;
import com.contactcenter.domain.exception.InvalidOperationException;
import com.contactcenter.domain.exception.ContactAccessDeniedException;
import com.contactcenter.domain.exception.MobileAccessDeniedException;
import com.contactcenter.domain.exception.PushCredentialException;
import com.contactcenter.domain.exception.RateLimitExceededException;
import com.contactcenter.domain.exception.ResourceLimitExceededException;
import com.contactcenter.domain.exception.ResourceNotFoundException;
import com.contactcenter.domain.user.InvalidTokenException;
import com.contactcenter.security.AuthErrorMessages;
import com.contactcenter.security.MfaService;
import jakarta.persistence.EntityNotFoundException;
import org.hibernate.exception.GenericJDBCException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.ElementKind;
import jakarta.validation.Path;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MissingRequestCookieException;
import org.springframework.web.bind.MissingPathVariableException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.context.request.async.AsyncRequestTimeoutException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.validation.FieldError;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.net.URI;
import java.time.Instant;
import org.springframework.core.MethodParameter;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Globalny handler wyjątków REST API.
 *
 * <p>Używa RFC 7807 Problem Details (ProblemDetail z Spring 6).
 * Wszystkie błędy zwracane w formacie:
 * <pre>
 * {
 *   "type": "https://contactcenter.io/errors/{error-code}",
 *   "title": "Human-readable error title",
 *   "status": 422,
 *   "detail": "Szczegółowy opis błędu",
 *   "instance": "/api/tenants/123",
 *   "timestamp": "2026-03-13T10:00:00Z",
 *   "errors": { "field": "message" }  // opcjonalnie przy walidacji
 * }
 * </pre>
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final String ERROR_BASE_URI = "https://contactcenter.io/errors/";
    /** Wspólny title/detail dla błędów walidacji parametrów zapytania (BE-272) - oba mechanizmy walidacji. */
    private static final String PARAM_VALIDATION_TITLE = "Nieprawidłowe parametry żądania";
    private static final String PARAM_VALIDATION_DETAIL = "Żądanie zawiera nieprawidłowe parametry";

    /**
     * Błędy walidacji Bean Validation body żądania (@Valid, @Validated).
     *
     * <p>Zwraca HTTP 422 z mapą field → message.
     *
     * <p>BE-273: a request body violation is always 422 with the same shape, whichever exception Spring
     * raises for it: this one, {@link HandlerMethodValidationException} (another parameter of the method
     * carries a constraint, or the body is a {@code List<@Valid X>}) or {@link ConstraintViolationException}
     * ({@code @Validated} controller where only method validation sees the violation).
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleValidationException(
            MethodArgumentNotValidException ex, WebRequest request) {

        Map<String, TreeSet<String>> collected = new TreeMap<>();
        ex.getBindingResult().getFieldErrors()
                .forEach(fe -> collectError(collected, fe.getField(), fe.getDefaultMessage()));
        return bodyValidationFailedResponse(finishErrors(collected));
    }

    /** The only place building the 422 response for request body violations. */
    private ResponseEntity<ProblemDetail> bodyValidationFailedResponse(Map<String, String> errors) {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.UNPROCESSABLE_ENTITY);
        problem.setType(URI.create(ERROR_BASE_URI + "validation-failed"));
        problem.setTitle("Walidacja danych wejściowych nie powiodła się");
        problem.setDetail("Żądanie zawiera nieprawidłowe lub brakujące pola");
        problem.setProperty("timestamp", Instant.now());
        problem.setProperty("errors", errors);

        log.debug("[API] Błąd walidacji: {}", errors);
        return ResponseEntity.unprocessableEntity()
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    /**
     * Próba dostępu cross-tenant – HTTP 403 Forbidden.
     *
     * <p>Zgodnie z kryterium akceptacji BE-002: próba dostępu do zasobu innego
     * tenanta zwraca HTTP 403 (nie 404). Zwracamy 403 zamiast 404, żeby nie ujawniać
     * istnienia zasobu w systemie.
     */
    @ExceptionHandler(CrossTenantAccessException.class)
    public ResponseEntity<ProblemDetail> handleCrossTenantAccessException(
            CrossTenantAccessException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.FORBIDDEN);
        problem.setType(URI.create(ERROR_BASE_URI + "cross-tenant-access-denied"));
        problem.setTitle("Brak dostępu do zasobu");
        // Celowo ogólny komunikat – nie ujawniamy czy zasób istnieje i do kogo należy
        problem.setDetail("Nie masz uprawnień do tego zasobu lub zasób nie istnieje");
        problem.setProperty("timestamp", Instant.now());

        // WARNING z detalami – do analizy security (nie ujawniamy w odpowiedzi HTTP)
        log.warn("[API][CrossTenant][Security] Odmowa dostępu cross-tenant: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(problem);
    }

    /**
     * Klucz S3 załącznika e-mail spoza allow-listy tenanta – HTTP 403 Forbidden (BE-143).
     *
     * <p>Analogicznie do {@link CrossTenantAccessException} (BE-002): próba wysłania wiadomości
     * z załącznikiem wskazującym na obiekt S3 innego tenanta, na obiekt spoza schematu załączników
     * e-mail (nagranie, EML), albo próba wyjścia z prefiksu przez segment {@code .}/{@code ..}.
     * Celowo 403, nie 400 — to przekroczenie granicy tenanta, nie błąd formatu danych.
     */
    @ExceptionHandler(EmailAttachmentAccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleEmailAttachmentAccessDeniedException(
            EmailAttachmentAccessDeniedException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.FORBIDDEN);
        problem.setType(URI.create(ERROR_BASE_URI + "email-attachment-access-denied"));
        problem.setTitle("Brak dostępu do załącznika");
        // Celowo ogólny komunikat – nie ujawniamy szczegółów allow-listy klientowi
        problem.setDetail("Załącznik wskazuje na obiekt S3 spoza dozwolonego zakresu tenanta");
        problem.setProperty("timestamp", Instant.now());

        // WARNING z detalami – do analizy security (surowy s3Key już zsanityzowany przez wołającego)
        log.warn("[API][EmailAttachment][Security] Odmowa dostępu do załącznika: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(problem);
    }

    /**
     * Odmowa aplikacji mobilnej (BE-352) – nadal HTTP 403, ale z stabilnym kodem w polu {@code code}, żeby aplikacja
     * odróżniła "zarejestruj urządzenie ponownie" od "aplikacja wyłączona przez administratora".
     */
    @ExceptionHandler(MobileAccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleMobileAccessDenied(MobileAccessDeniedException ex) {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.FORBIDDEN);
        problem.setType(URI.create(ERROR_BASE_URI + "access-denied"));
        problem.setTitle("Brak uprawnień do zasobu");
        problem.setDetail("Nie masz uprawnień do wykonania tej operacji");
        problem.setProperty("code", ex.getCode().name());
        problem.setProperty("timestamp", Instant.now());
        log.warn("[API][Security] Odmowa aplikacji mobilnej: {}", ex.getCode());
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(problem);
    }

    /**
     * Brak uprawnień (Spring Security) – HTTP 403 Forbidden.
     *
     * <p>Obsługuje AccessDeniedException z Spring Security (np. @PreAuthorize).
     */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleAccessDeniedException(
            AccessDeniedException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.FORBIDDEN);
        problem.setType(URI.create(ERROR_BASE_URI + "access-denied"));
        problem.setTitle("Brak uprawnień do zasobu");
        problem.setDetail("Nie masz uprawnień do wykonania tej operacji");
        problem.setProperty("timestamp", Instant.now());

        log.warn("[API][Security] Próba nieautoryzowanego dostępu: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(problem);
    }

    /**
     * Nieprawidłowe dane logowania (BadCredentialsException) – HTTP 401.
     *
     * <p>Generyczny komunikat: nie ujawniamy czy problem z hasłem czy kontem.
     */
    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<ProblemDetail> handleBadCredentialsException(
            BadCredentialsException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.UNAUTHORIZED);
        problem.setType(URI.create(ERROR_BASE_URI + "invalid-credentials"));
        problem.setTitle("Nieprawidłowe dane uwierzytelniające");
        problem.setDetail("Nieprawidłowe dane logowania lub brak uprawnień");
        problem.setProperty("timestamp", Instant.now());

        log.debug("[API][Auth] Nieprawidłowe dane logowania: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(problem);
    }

    /**
     * Konto nieaktywne (DisabledException) – HTTP 403 Forbidden.
     */
    @ExceptionHandler(DisabledException.class)
    public ResponseEntity<ProblemDetail> handleDisabledException(
            DisabledException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.FORBIDDEN);
        problem.setType(URI.create(ERROR_BASE_URI + "account-disabled"));
        problem.setTitle("Konto nieaktywne");
        problem.setDetail("Konto użytkownika jest nieaktywne. Skontaktuj się z administratorem.");
        problem.setProperty("timestamp", Instant.now());

        log.warn("[API][Auth] Próba logowania na nieaktywne konto");
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(problem);
    }

    /**
     * Nieprawidłowy lub wygasły refresh token – HTTP 401. KAŻDY {@code InvalidTokenException} dostaje jednolity
     * {@code detail} ({@link AuthErrorMessages#UNIFORM_DETAIL}), niezależnie od komunikatu wyjątku (BE-271).
     */
    @ExceptionHandler(InvalidTokenException.class)
    public ResponseEntity<ProblemDetail> handleInvalidTokenException(
            InvalidTokenException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.UNAUTHORIZED);
        problem.setType(URI.create(ERROR_BASE_URI + "invalid-token"));
        problem.setTitle("Nieprawidłowy token");
        // BE-271: the same detail as every other 401 (BE-257); the reason is only in the log and the refresh counter
        problem.setDetail(AuthErrorMessages.UNIFORM_DETAIL);
        problem.setProperty("timestamp", Instant.now());

        log.debug("[API][Auth] Nieprawidłowy refresh token");
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(problem);
    }

    /**
     * Błąd MFA – HTTP 409 Conflict (np. MFA już aktywne).
     */
    @ExceptionHandler(MfaService.MfaException.class)
    public ResponseEntity<ProblemDetail> handleMfaException(
            MfaService.MfaException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.INTERNAL_SERVER_ERROR);
        problem.setType(URI.create(ERROR_BASE_URI + "mfa-error"));
        problem.setTitle("Błąd MFA");
        problem.setDetail(ex.getMessage());
        problem.setProperty("timestamp", Instant.now());

        log.error("[API][MFA] Błąd MFA: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(problem);
    }

    /**
     * Przekroczono limit żądań (logowanie, MFA, wyszukiwanie organizacji) – HTTP 429 Too Many Requests.
     *
     * <p>Nagłówek {@code Retry-After} informuje klienta ile sekund musi czekać
     * (zgodnie z RFC 6585). Wartość = realny pozostały czas okna z wyjątku (limiter logowania: 900 = 15 minut,
     * limiter prób MFA: pozostały TTL licznika, BE-347).
     */
    @ExceptionHandler(RateLimitExceededException.class)
    public ResponseEntity<ProblemDetail> handleRateLimitExceededException(
            RateLimitExceededException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.TOO_MANY_REQUESTS);
        problem.setType(URI.create(ERROR_BASE_URI + "rate-limit-exceeded"));
        problem.setTitle("Zbyt wiele żądań");
        problem.setDetail(ex.getMessage());
        problem.setProperty("timestamp", Instant.now());
        problem.setProperty("retryAfterSeconds", ex.getRetryAfterSeconds());

        log.warn("[API][RateLimit] Przekroczono limit żądań: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", String.valueOf(ex.getRetryAfterSeconds()))
                .body(problem);
    }

    /**
     * Przekroczono limit zasobu tenanta (agents/queues/campaigns) – HTTP 422.
     *
     * <p>Zwraca szczegółowe informacje o typie zasobu, limicie i aktualnej liczbie.
     * Używany przez {@code TenantResourceLimitService} (BE-006).
     */
    @ExceptionHandler(ResourceLimitExceededException.class)
    public ResponseEntity<ProblemDetail> handleResourceLimitExceededException(
            ResourceLimitExceededException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.UNPROCESSABLE_ENTITY);
        problem.setType(URI.create(ERROR_BASE_URI + "resource-limit-exceeded"));
        problem.setTitle("Przekroczono limit zasobów");
        problem.setDetail(ex.getMessage());
        problem.setProperty("timestamp", Instant.now());
        problem.setProperty("error", "RESOURCE_LIMIT_EXCEEDED");
        problem.setProperty("resourceType", ex.getResourceType());
        problem.setProperty("limit", ex.getLimit());
        problem.setProperty("current", ex.getCurrent());

        log.warn("[API][TenantLimit] Przekroczono limit zasobu '{}': limit={}, current={}",
                ex.getResourceType(), ex.getLimit(), ex.getCurrent());
        return ResponseEntity.unprocessableEntity().body(problem);
    }

    /**
     * Zasób nie istnieje – HTTP 404 Not Found.
     *
     * <p>Obsługuje {@link ResourceNotFoundException} dla zasobów domenowych
     * (IVR, audio, itp.) gdzie semantycznie właściwe jest HTTP 404.
     */
    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ProblemDetail> handleResourceNotFoundException(
            ResourceNotFoundException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.NOT_FOUND);
        problem.setType(URI.create(ERROR_BASE_URI + "resource-not-found"));
        problem.setTitle("Zasób nie istnieje");
        problem.setDetail(ex.getMessage());
        problem.setProperty("timestamp", Instant.now());

        log.debug("[API] Zasób nie istnieje: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(problem);
    }

    /**
     * Zasób nie istnieje – HTTP 404 Not Found.
     *
     * <p>Obsługuje {@link EntityNotFoundException} rzucany przez serwisy domenowe
     * gdy encja o podanym ID nie istnieje.
     */
    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<ProblemDetail> handleEntityNotFoundException(
            EntityNotFoundException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.NOT_FOUND);
        problem.setType(URI.create(ERROR_BASE_URI + "entity-not-found"));
        problem.setTitle("Zasób nie istnieje");
        problem.setDetail(ex.getMessage());
        problem.setProperty("timestamp", Instant.now());

        log.debug("[API] Zasób nie istnieje (EntityNotFoundException): {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(problem);
    }

    /**
     * Konflikt równoczesnej modyfikacji (Optimistic Locking) – HTTP 409 Conflict.
     *
     * <p>Rzucany przez Hibernate/Spring Data gdy wiersz został zmodyfikowany
     * przez inną transakcję między odczytem a zapisem (pole {@code @Version}).
     * Klient powinien odświeżyć dane i ponowić operację.
     */
    @ExceptionHandler({ObjectOptimisticLockingFailureException.class, OptimisticLockingFailureException.class})
    public ResponseEntity<ProblemDetail> handleOptimisticLockingException(
            Exception ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.CONFLICT);
        problem.setType(URI.create(ERROR_BASE_URI + "optimistic-locking-conflict"));
        problem.setTitle("Konflikt równoczesnej modyfikacji");
        problem.setDetail("Zasób został zmodyfikowany przez inną operację. Odśwież dane i spróbuj ponownie.");
        problem.setProperty("timestamp", Instant.now());

        log.warn("[API] Konflikt optimistic locking: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
    }

    /**
     * Nieprawidłowy typ parametru path/query (np. UUID zamiast String) – HTTP 400.
     *
     * <p>Rzucany przez Spring MVC gdy konwersja {@code @PathVariable} lub {@code @RequestParam}
     * na wymagany typ się nie powiedzie – np. gdy String {@code "mock-1"} nie może być
     * skonwertowany na {@code UUID}.
     *
     * <p>Zwraca HTTP 400 zamiast domyślnego 500 – błąd leży po stronie klienta (zły format ID).
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ProblemDetail> handleMethodArgumentTypeMismatch(
            MethodArgumentTypeMismatchException ex, WebRequest request) {

        String paramName = ex.getName();
        String value = ex.getValue() != null ? ex.getValue().toString() : "null";
        String requiredType = ex.getRequiredType() != null ? ex.getRequiredType().getSimpleName() : "unknown";

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST);
        problem.setType(URI.create(ERROR_BASE_URI + "invalid-parameter-type"));
        problem.setTitle("Nieprawidłowy format parametru");
        problem.setDetail(String.format(
                "Parametr '%s' ma nieprawidłową wartość '%s' – oczekiwano formatu %s.",
                paramName, value, requiredType));
        problem.setProperty("timestamp", Instant.now());
        problem.setProperty("parameter", paramName);

        log.debug("[API] Nieprawidłowy typ parametru: param={}, value={}, required={}",
                paramName, value, requiredType);
        return ResponseEntity.badRequest().body(problem);
    }

    /**
     * Naruszenie ograniczeń Bean Validation na parametrach metody (@RequestParam, @PathVariable).
     *
     * <p>Rzucany gdy kontroler jest oznaczony {@code @Validated} i parametr @RequestParam
     * lub @PathVariable narusza constraint (np. {@code @Pattern}, {@code @NotNull}).
     * Różni się od {@link MethodArgumentNotValidException} która dotyczy {@code @RequestBody}.
     *
     * <p>Zwraca HTTP 400 Bad Request (błąd danych wejściowych, nie błąd domenowy). Exception: when any
     * violation is on the {@code @RequestBody} parameter, the response is the body 422 (BE-273) and lists
     * the body fields together with any other violated parameters.
     */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ProblemDetail> handleConstraintViolationException(
            ConstraintViolationException ex, WebRequest request) {

        // UWAGA (BE-272): defaultMessage/message trafia do odpowiedzi - komunikaty constraintow NIE moga
        // uzywac ${validatedValue} (ujawnialoby wartosc wejsciowa uzytkownika).
        Map<String, TreeSet<String>> collected = new TreeMap<>();
        boolean bodyViolated = false;
        for (ConstraintViolation<?> cv : ex.getConstraintViolations()) {
            Parameter parameter = violatedParameter(cv);
            boolean inBody = parameter != null && parameter.isAnnotationPresent(
                    org.springframework.web.bind.annotation.RequestBody.class);
            bodyViolated |= inBody;
            String bodyField = inBody ? bodyFieldPath(cv) : "";
            collectError(collected, bodyField.isEmpty() ? extractParamName(cv) : bodyField, cv.getMessage());
        }
        return bodyViolated
                ? bodyValidationFailedResponse(finishErrors(collected))
                : validationFailedResponse(finishErrors(collected));
    }

    /**
     * Naruszenia constraintow na parametrach metody kontrolera bez {@code @Validated} na klasie
     * (Spring 6.1 built-in method validation) - HTTP 400 (BE-163, BE-272), or the body 422 when any
     * violation is on a {@code @RequestBody}/{@code @RequestPart} parameter (BE-273); in that case
     * violations of other parameters are listed in the same {@code errors} map.
     *
     * <p>Ten sam {@code type}/kształt co {@link #handleConstraintViolationException}: obie ścieżki kończą
     * w {@link #validationFailedResponse(Map)}. Klucz = nazwa parametru HTTP (alias z
     * {@code @RequestParam}/{@code @PathVariable}, inaczej nazwa parametru metody); nigdy wartość wejściowa.
     * Komunikaty constraintów nie mogą używać {@code ${validatedValue}}.
     */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ProblemDetail> handleHandlerMethodValidationException(
            HandlerMethodValidationException ex, WebRequest request) {

        Map<String, TreeSet<String>> collected = new TreeMap<>();
        boolean bodyViolated = false;
        for (ParameterValidationResult result : ex.getParameterValidationResults()) {
            MethodParameter mp = result.getMethodParameter();
            boolean inBody = mp.hasParameterAnnotation(org.springframework.web.bind.annotation.RequestBody.class)
                    || mp.hasParameterAnnotation(org.springframework.web.bind.annotation.RequestPart.class);
            bodyViolated |= inBody;
            RequestParam rp = mp.getParameterAnnotation(RequestParam.class);
            PathVariable pv = mp.getParameterAnnotation(PathVariable.class);
            String paramName = httpParamName(rp != null ? rp.name() : null, pv != null ? pv.name() : null,
                    mp.getParameterName() != null ? mp.getParameterName() : "parameter" + mp.getParameterIndex());
            // Object-level errors of a body bean are not reported, same as for MethodArgumentNotValidException
            Iterable<? extends MessageSourceResolvable> errors = inBody && result instanceof ParameterErrors beanErrors
                    ? beanErrors.getFieldErrors()
                    : result.getResolvableErrors();
            for (MessageSourceResolvable error : errors) {
                String key = error instanceof FieldError fe ? fe.getField() : paramName;
                collectError(collected, key, error.getDefaultMessage());
            }
        }
        return bodyViolated
                ? bodyValidationFailedResponse(finishErrors(collected))
                : validationFailedResponse(finishErrors(collected));
    }

    /**
     * Out-of-range paging parameter ({@code page < 0}, {@code size < 1}) detected by
     * {@link PagingParamsInterceptor} - HTTP 400, same shape as other parameter validation errors (BE-295).
     */
    @ExceptionHandler(InvalidPagingParametersException.class)
    public ResponseEntity<ProblemDetail> handleInvalidPagingParameters(InvalidPagingParametersException ex) {
        return validationFailedResponse(ex.getErrors());
    }

    /** Jedyne miejsce budujące odpowiedź 400 dla błędów walidacji parametrów (parytet z konstrukcji). */
    private ResponseEntity<ProblemDetail> validationFailedResponse(Map<String, String> errors) {
        ProblemDetail problem = problem(HttpStatus.BAD_REQUEST, "validation-failed",
                PARAM_VALIDATION_TITLE, PARAM_VALIDATION_DETAIL);
        problem.setProperty("errors", errors);
        log.debug("[API] Błąd walidacji parametrów: {}", errors);
        return ResponseEntity.badRequest()
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    /** Null-safe: brak komunikatu -> "invalid"; zbiór posortowany i bez duplikatów (deterministyczny wynik). */
    private static void collectError(Map<String, TreeSet<String>> acc, String key, String message) {
        acc.computeIfAbsent(key, k -> new TreeSet<>()).add(message != null ? message : "invalid");
    }

    /** Klucze posortowane (TreeMap), wiele komunikatów jednego klucza łączone "; " w kolejności alfabetycznej. */
    private static Map<String, String> finishErrors(Map<String, TreeSet<String>> acc) {
        Map<String, String> errors = new LinkedHashMap<>();
        acc.forEach((k, v) -> errors.put(k, String.join("; ", v)));
        return errors;
    }

    /** Alias HTTP ({@code @RequestParam("x")} / {@code @PathVariable("x")}) ma pierwszeństwo przed nazwą w kodzie. */
    private static String httpParamName(String requestParamName, String pathVariableName, String fallback) {
        if (requestParamName != null && !requestParamName.isBlank()) {
            return requestParamName;
        }
        if (pathVariableName != null && !pathVariableName.isBlank()) {
            return pathVariableName;
        }
        return fallback;
    }

    /**
     * Nazwa parametru HTTP z ConstraintViolation: bierze węzeł PARAMETER ścieżki (pomija węzły kontenera
     * typu {@code <list element>}), a alias z {@code @RequestParam}/{@code @PathVariable} odczytuje
     * refleksyjnie z metody kontrolera. Przy braku metody/parametru - nazwa węzła lub ostatni węzeł.
     */
    private static String extractParamName(ConstraintViolation<?> cv) {
        String lastName = null;
        for (Path.Node node : cv.getPropertyPath()) {
            if (node.getKind() == ElementKind.PARAMETER) {
                String alias = resolveAlias(violatedParameter(cv));
                return alias != null ? alias : node.as(Path.ParameterNode.class).getName();
            }
            if (node.getName() != null) {
                lastName = node.getName();
            }
        }
        return lastName != null ? lastName : "parameter";
    }

    private static String resolveAlias(Parameter p) {
        if (p == null) {
            return null;
        }
        RequestParam rp = p.getAnnotation(RequestParam.class);
        PathVariable pv = p.getAnnotation(PathVariable.class);
        return httpParamName(rp != null ? rp.name().isEmpty() ? rp.value() : rp.name() : null,
                pv != null ? pv.name().isEmpty() ? pv.value() : pv.name() : null, null);
    }

    /** Controller method parameter the violation belongs to, or null when it cannot be resolved. */
    private static Parameter violatedParameter(ConstraintViolation<?> cv) {
        Class<?> beanClass = cv.getRootBeanClass();
        Path.MethodNode methodNode = null;
        for (Path.Node node : cv.getPropertyPath()) {
            if (node.getKind() == ElementKind.METHOD) {
                methodNode = node.as(Path.MethodNode.class);
            }
            if (node.getKind() == ElementKind.PARAMETER) {
                if (beanClass == null || methodNode == null) {
                    return null;
                }
                // root bean may be a CGLIB proxy whose overridden method carries no parameter annotations
                Class<?> userClass = ClassUtils.getUserClass(beanClass);
                try {
                    Class<?>[] types = methodNode.getParameterTypes().toArray(new Class<?>[0]);
                    // findMethod also sees non-public (package-private) handler methods, unlike Class#getMethod
                    Method m = ReflectionUtils.findMethod(userClass, methodNode.getName(), types);
                    return m == null ? null : m.getParameters()[node.as(Path.ParameterNode.class).getParameterIndex()];
                } catch (RuntimeException e) {
                    return null;
                }
            }
        }
        return null;
    }

    /** Dot-joined bean properties below the parameter node; empty for a constraint on the body itself. */
    private static String bodyFieldPath(ConstraintViolation<?> cv) {
        StringBuilder path = new StringBuilder();
        for (Path.Node node : cv.getPropertyPath()) {
            if (node.getKind() == ElementKind.PROPERTY) {
                path.append(path.isEmpty() ? "" : ".").append(node.getName());
            }
        }
        return path.toString();
    }

    /**
     * Walidacja biznesowa (np. zbyt słabe hasło, zajęty email, nieprawidłowy zakres dat) – HTTP 422.
     *
     * <p>{@link BusinessValidationException} niesie celowo napisany, bezpieczny komunikat dla
     * użytkownika, dlatego trafia on do {@code detail} (BE-200). Typ problemu pozostaje
     * {@code invalid-argument} dla zgodności z klientami (FE).
     */
    @ExceptionHandler(BusinessValidationException.class)
    public ResponseEntity<ProblemDetail> handleBusinessValidationException(
            BusinessValidationException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.UNPROCESSABLE_ENTITY);
        problem.setType(URI.create(ERROR_BASE_URI + "invalid-argument"));
        problem.setTitle("Nieprawidłowe dane");
        problem.setDetail(ex.getMessage());
        problem.setProperty("timestamp", Instant.now());

        log.debug("[API] Walidacja biznesowa: {}", ex.getMessage());
        return ResponseEntity.unprocessableEntity().body(problem);
    }

    /**
     * {@link IllegalArgumentException} – HTTP 500 {@code internal-error} (BE-200).
     *
     * <p>Wyjątek rzucają też biblioteki i kod techniczny ({@code Enum.valueOf},
     * {@code UUID.fromString}, Hibernate…), a jego komunikat może zawierać nazwy klas/pól, więc
     * NIE trafia do odpowiedzi; traktujemy go jako błąd programistyczny. Walidację biznesową
     * zgłaszaj przez {@link BusinessValidationException}.
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ProblemDetail> handleIllegalArgumentException(
            IllegalArgumentException ex, WebRequest request) {

        log.error("[API] Nieoczekiwany IllegalArgumentException: {}, message={}",
                request.getDescription(false), ex.getMessage(), ex);
        return internalErrorResponse();
    }

    /**
     * Kolizja harmonogramów reguł routingu – HTTP 409 Conflict.
     *
     * <p>Rzucany przez {@code PhoneRoutingRuleService} gdy nowa / modyfikowana reguła
     * nakłada się na istniejące aktywne reguły dla tego samego numeru telefonu (BE-034).
     * Odpowiedź zawiera listę {@code collidingRuleIds}.
     */
    @ExceptionHandler(RoutingRuleConflictException.class)
    public ResponseEntity<Map<String, Object>> handleRoutingRuleConflictException(
            RoutingRuleConflictException ex, WebRequest request) {

        log.warn("[API][RoutingRule] Kolizja harmonogramów: {}", ex.getMessage());

        Map<String, Object> body = Map.of(
                "collidingRuleIds", ex.getCollidingRuleIds(),
                "message", ex.getMessage()
        );
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    /**
     * Kolizja harmonogramów wykryta przez trigger PostgreSQL – HTTP 409 Conflict (fallback).
     *
     * <p>Trigger {@code trg_routing_rule_collision} rzuca {@code RAISE EXCEPTION 'routing_rule_collision'}.
     * Aplikacja wykrywa kolizje przed zapisem, ale trigger działa jako last-resort safeguard.
     * DataIntegrityViolationException owija PSQLException z komunikatem zawierającym
     * {@code routing_rule_collision}.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ProblemDetail> handleDataIntegrityViolationException(
            DataIntegrityViolationException ex, WebRequest request) {

        String msg = ex.getMessage() != null ? ex.getMessage() : "";
        Throwable cause = ex.getCause();
        String causeMsg = cause != null && cause.getMessage() != null ? cause.getMessage() : "";

        if (msg.contains("routing_rule_collision") || causeMsg.contains("routing_rule_collision")) {
            log.warn("[API][RoutingRule][DB] Trigger wykrył kolizję harmonogramów: {}", causeMsg);
            ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.CONFLICT);
            problem.setType(URI.create(ERROR_BASE_URI + "routing-rule-collision"));
            problem.setTitle("Kolizja harmonogramów reguł routingu");
            problem.setDetail("Reguła routingu nakłada się na istniejącą regułę dla tego numeru telefonu");
            problem.setProperty("timestamp", Instant.now());
            return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
        }

        // Inne naruszenia integralności danych → 409 Generic
        log.warn("[API] Naruszenie integralności danych: {}", ex.getMessage());
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.CONFLICT);
        problem.setType(URI.create(ERROR_BASE_URI + "data-integrity-violation"));
        problem.setTitle("Naruszenie integralności danych");
        problem.setDetail("Operacja narusza ograniczenia danych");
        problem.setProperty("timestamp", Instant.now());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
    }

    /**
     * Konfiguracja voicebota nie może być zapisana w obecnym stanie (BE-321) - HTTP 409 z polem {@code code}
     * (VERSION_CONFLICT, AI_AGENTS_NOT_ALLOWED, CONFIGURATION_INCOMPLETE) do mapowania w UI.
     */
    @ExceptionHandler(VoicebotConfigConflictException.class)
    public ResponseEntity<ProblemDetail> handleVoicebotConfigConflict(VoicebotConfigConflictException ex) {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.CONFLICT);
        problem.setType(URI.create(ERROR_BASE_URI + "voicebot-config-conflict"));
        problem.setTitle("Konflikt konfiguracji voicebota");
        problem.setDetail(ex.getMessage());
        problem.setProperty("code", ex.getCode().name());
        problem.setProperty("timestamp", Instant.now());

        log.info("[API] Konflikt konfiguracji voicebota: code={}", ex.getCode());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
    }

    /**
     * Nieprawidłowe dane konfiguracji voicebota (BE-321) - HTTP 400 z mapą {@code errors} (pole -> komunikat;
     * komunikaty nigdy nie zawierają przesłanych wartości).
     */
    @ExceptionHandler(VoicebotConfigValidationException.class)
    public ResponseEntity<ProblemDetail> handleVoicebotConfigValidation(VoicebotConfigValidationException ex) {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST);
        problem.setType(URI.create(ERROR_BASE_URI + "validation-failed"));
        problem.setTitle("Walidacja danych wejściowych nie powiodła się");
        problem.setDetail("Żądanie zawiera nieprawidłowe lub brakujące pola");
        problem.setProperty("timestamp", Instant.now());
        problem.setProperty("errors", ex.getErrors());

        log.debug("[API] Błąd walidacji konfiguracji voicebota: pola={}", ex.getErrors().keySet());
        return ResponseEntity.badRequest().body(problem);
    }

    /**
     * Nieprawidłowa definicja drzewa IVR (BE-337) - HTTP 400 z mapą {@code errors}
     * ({@code nodes.<node_id>.<pole>} -> komunikat).
     */
    @ExceptionHandler(IvrDefinitionValidationException.class)
    public ResponseEntity<ProblemDetail> handleIvrDefinitionValidation(IvrDefinitionValidationException ex) {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST);
        problem.setType(URI.create(ERROR_BASE_URI + "validation-failed"));
        problem.setTitle("Walidacja danych wejściowych nie powiodła się");
        problem.setDetail("Definicja IVR zawiera nieprawidłowe pola");
        problem.setProperty("timestamp", Instant.now());
        problem.setProperty("errors", ex.getErrors());

        log.debug("[API] Błąd walidacji definicji IVR: pola={}", ex.getErrors().keySet());
        return ResponseEntity.badRequest().body(problem);
    }

    @ExceptionHandler(VoicebotConnectionTestRateLimitedException.class)
    public ResponseEntity<ProblemDetail> handleVoicebotConnectionTestRateLimited(
            VoicebotConnectionTestRateLimitedException ex) {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.TOO_MANY_REQUESTS);
        problem.setType(URI.create(ERROR_BASE_URI + "rate-limit-exceeded"));
        problem.setTitle("Zbyt wiele testów połączenia");
        problem.setDetail(ex.getMessage());
        problem.setProperty("code", "VOICEBOT_CONNECTION_TEST_RATE_LIMITED");
        problem.setProperty("retryAfterSeconds", ex.getRetryAfterSeconds());
        problem.setProperty("timestamp", Instant.now());

        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", String.valueOf(ex.getRetryAfterSeconds()))
                .body(problem);
    }

    /**
     * Zbyt wiele rotacji sekretu narzędzia voicebota (BE-322) - HTTP 429 z nagłówkiem {@code Retry-After} (sekundy do
     * końca okna limitu). Komunikat nie zawiera żadnych wartości.
     */
    @ExceptionHandler(VoicebotSecretRateLimitedException.class)
    public ResponseEntity<ProblemDetail> handleVoicebotSecretRateLimited(VoicebotSecretRateLimitedException ex) {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.TOO_MANY_REQUESTS);
        problem.setType(URI.create(ERROR_BASE_URI + "rate-limit-exceeded"));
        problem.setTitle("Zbyt wiele rotacji sekretu");
        problem.setDetail(ex.getMessage());
        problem.setProperty("code", "TOOL_SECRET_ROTATION_RATE_LIMITED");
        problem.setProperty("retryAfterSeconds", ex.getRetryAfterSeconds());
        problem.setProperty("timestamp", Instant.now());

        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", String.valueOf(ex.getRetryAfterSeconds()))
                .body(problem);
    }

    /**
     * Konflikt stanu zasobu – HTTP 409 Conflict.
     *
     * <p>Przykład: próba usunięcia agenta z aktywnymi kontaktami (BE-008).
     */
    @ExceptionHandler(EtlSyncInProgressException.class)
    public ResponseEntity<ProblemDetail> handleEtlSyncInProgress(EtlSyncInProgressException ex) {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.CONFLICT);
        problem.setType(URI.create(ERROR_BASE_URI + "etl-sync-in-progress"));
        problem.setTitle("Synchronizacja ETL już trwa");
        problem.setDetail(ex.getMessage());
        problem.setProperty("code", EtlSyncInProgressException.CODE);
        problem.setProperty("timestamp", Instant.now());

        log.warn("[API] Ręczny trigger ETL odrzucony: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
    }

    /**
     * Instalacja wtyczki w kwarantannie po timeoucie {@code onActivate} (BE-244 N2) - HTTP 409 Conflict zamiast
     * ogolnego 500 z {@code PluginActivationException}. To stan zasobu (nie blad serwera): ponowna proba ma sens po
     * wygasnieciu kwarantanny albo po zmianie wersji/konfiguracji. Szczegoly (pozostaly czas) w {@code detail}.
     */
    @ExceptionHandler(PluginQuarantinedException.class)
    public ResponseEntity<ProblemDetail> handlePluginQuarantinedException(
            PluginQuarantinedException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.CONFLICT);
        problem.setType(URI.create(ERROR_BASE_URI + "plugin-quarantined"));
        problem.setTitle("Wtyczka w kwarantannie");
        problem.setDetail(ex.getMessage());
        problem.setProperty("message", ex.getMessage()); // mirrors "detail" for the frontend interceptor
        problem.setProperty("timestamp", Instant.now());

        log.warn("[API][Plugin] Aktywacja odrzucona - kwarantanna: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
    }

    /**
     * Activation of a plugin installation failed (JAR missing/corrupt/replaced, classloading, entry point,
     * {@code onActivate}) - HTTP 422: the request was understood but the plugin version cannot be activated; the
     * installation stays disabled (the enable
     * endpoint is not transactional: the DB is untouched because {@code load()} runs BEFORE the enable write).
     * The client gets a GENERIC message only:
     * object keys, hashes and class names stay in the log (they describe storage internals and aid probing).
     * Subclasses with their own handlers (quarantine 409, timeout 409, capacity 503) win over this one.
     */
    @ExceptionHandler(PluginActivationException.class)
    public ResponseEntity<ProblemDetail> handlePluginActivationException(
            PluginActivationException ex, WebRequest request) {

        String message = "Nie udało się aktywować wtyczki. Pakiet wtyczki jest niedostępny lub nieprawidłowy; "
                + "skontaktuj się z administratorem platformy.";
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.UNPROCESSABLE_ENTITY);
        problem.setType(URI.create(ERROR_BASE_URI + "plugin-activation-failed"));
        problem.setTitle("Aktywacja wtyczki nie powiodła się");
        problem.setDetail(message);
        problem.setProperty("message", message); // mirrors "detail" for the frontend interceptor
        problem.setProperty("timestamp", Instant.now());

        log.error("[API][Plugin] Aktywacja wtyczki nie powiodła się: {}", ex.getMessage(), ex);
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(problem);
    }

    /**
     * The plugin's own {@code onActivate} threw (typically missing/invalid configuration) - HTTP 422 with a hint to
     * check the configuration. The plugin's exception message is third-party text (may echo config/secrets), so it
     * stays in the server log only.
     */
    @ExceptionHandler(PluginActivationRefusedException.class)
    public ResponseEntity<ProblemDetail> handlePluginActivationRefusedException(
            PluginActivationRefusedException ex, WebRequest request) {

        String message = "Wtyczka odrzuciła aktywację. Sprawdź konfigurację wtyczki (wymagane parametry) "
                + "i spróbuj ponownie; jeśli problem się powtarza, skontaktuj się z administratorem platformy.";
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.UNPROCESSABLE_ENTITY);
        problem.setType(URI.create(ERROR_BASE_URI + "plugin-activation-refused"));
        problem.setTitle("Wtyczka odrzuciła aktywację");
        problem.setDetail(message);
        problem.setProperty("message", message);
        problem.setProperty("timestamp", Instant.now());

        // the single WARN (third-party text, truncated); the full stack trace only at DEBUG
        String logged = ex.getMessage() == null ? "" : ex.getMessage();
        if (logged.length() > 500) {
            logged = logged.substring(0, 500) + "...[obcięto]";
        }
        log.warn("[API][Plugin] Wtyczka odrzuciła aktywację: {}", logged);
        log.debug("[API][Plugin] Wtyczka odrzuciła aktywację - stacktrace", ex);
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(problem);
    }

    /** {@code onActivate}/{@code onDeactivate} did not finish in time - the installation is quarantined: HTTP 409. */
    @ExceptionHandler(PluginActivationTimeoutException.class)
    public ResponseEntity<ProblemDetail> handlePluginActivationTimeoutException(
            PluginActivationTimeoutException ex, WebRequest request) {

        String message = "Wtyczka nie zakończyła aktywacji w wymaganym czasie i została wstrzymana. "
                + "Spróbuj ponownie później lub zmień wersję wtyczki.";
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.CONFLICT);
        problem.setType(URI.create(ERROR_BASE_URI + "plugin-activation-timeout"));
        problem.setTitle("Przekroczono czas aktywacji wtyczki");
        problem.setDetail(message);
        problem.setProperty("message", message);
        problem.setProperty("timestamp", Instant.now());

        log.warn("[API][Plugin] Timeout aktywacji wtyczki: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
    }

    /** The lifecycle callback pool is saturated (nothing wrong with the plugin) - HTTP 503 + Retry-After. */
    @ExceptionHandler(PluginLifecycleCapacityException.class)
    public ResponseEntity<ProblemDetail> handlePluginLifecycleCapacityException(
            PluginLifecycleCapacityException ex, WebRequest request) {

        String message = "Platforma jest chwilowo przeciążona operacjami na wtyczkach. Spróbuj ponownie za chwilę.";
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.SERVICE_UNAVAILABLE);
        problem.setType(URI.create(ERROR_BASE_URI + "plugin-capacity"));
        problem.setTitle("Brak wolnych zasobów dla wtyczek");
        problem.setDetail(message);
        problem.setProperty("message", message);
        problem.setProperty("timestamp", Instant.now());

        log.warn("[API][Plugin] Pula callbacków wtyczek przeciążona: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header("Retry-After", "30").body(problem);
    }

    /** BE-373: {@code mfaEnabled} sent to PATCH /api/users/{id} - HTTP 400 with an {@code errors} map (field -> message). */
    @ExceptionHandler(MfaFieldNotSupportedException.class)
    public ResponseEntity<ProblemDetail> handleMfaFieldNotSupported(MfaFieldNotSupportedException ex) {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST);
        problem.setType(URI.create(ERROR_BASE_URI + "validation-failed"));
        problem.setTitle("Walidacja danych wejściowych nie powiodła się");
        problem.setDetail(ex.getMessage());
        problem.setProperty("timestamp", Instant.now());
        problem.setProperty("errors", Map.of(MfaFieldNotSupportedException.FIELD, ex.getMessage()));

        log.debug("[API] Pole mfaEnabled w PATCH użytkownika odrzucone");
        return ResponseEntity.badRequest().body(problem);
    }

    /** BE-353: voice channel switch refused - HTTP 409 with {@code code} (CALL_IN_PROGRESS, NO_ACTIVE_DEVICE). */
    @ExceptionHandler(VoiceEndpointConflictException.class)
    public ResponseEntity<ProblemDetail> handleVoiceEndpointConflict(VoiceEndpointConflictException ex) {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.CONFLICT);
        problem.setType(URI.create(ERROR_BASE_URI + "voice-endpoint-conflict"));
        problem.setTitle("Zmiana kanału głosowego niemożliwa");
        problem.setDetail(ex.getMessage());
        problem.setProperty("code", ex.getCode().name());
        problem.setProperty("timestamp", Instant.now());

        log.info("[API] Zmiana kanału głosowego odrzucona: code={}", ex.getCode());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
    }

    /**
     * BE-355: the agent is on the MOBILE channel without a live device, so a call (answer, transfer) cannot be put
     * through - HTTP 409 with {@code code=NO_DIAL_TARGET}. More specific than the {@link TelephonyAdapter.TelephonyException}
     * handler (404). Nothing was changed before the refusal.
     */
    @ExceptionHandler(TelephonyAdapter.NoDialTargetException.class)
    public ResponseEntity<ProblemDetail> handleNoDialTarget(TelephonyAdapter.NoDialTargetException ex) {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.CONFLICT);
        problem.setType(URI.create(ERROR_BASE_URI + "no-dial-target"));
        problem.setTitle("Brak celu dzwonienia");
        problem.setDetail("Nie masz aktywnego urządzenia mobilnego - zaloguj się w aplikacji mobilnej albo "
                + "przełącz kanał na przeglądarkę.");
        problem.setProperty("code", "NO_DIAL_TARGET");
        problem.setProperty("timestamp", Instant.now());

        log.info("[API][Telephony] Brak celu dzwonienia: callId={}, agentId={}", ex.getCallId(), ex.getAgentId());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
    }

    /**
     * BE-356 (M1): a MOBILE agent used the browser "Answer" endpoint. The phone is rung by the server-side ring-first
     * leg and answered in the app - HTTP 409 with {@code code=ANSWER_ON_MOBILE}. Nothing was changed, the contact is
     * not assigned by the controller.
     */
    @ExceptionHandler(TelephonyAdapter.AnswerOnMobileException.class)
    public ResponseEntity<ProblemDetail> handleAnswerOnMobile(TelephonyAdapter.AnswerOnMobileException ex) {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.CONFLICT);
        problem.setType(URI.create(ERROR_BASE_URI + "answer-on-mobile"));
        problem.setTitle("Odbierz w aplikacji mobilnej");
        problem.setDetail("Twój kanał głosowy to telefon - odbierz połączenie w aplikacji mobilnej.");
        problem.setProperty("code", "ANSWER_ON_MOBILE");
        problem.setProperty("timestamp", Instant.now());

        log.info("[API][Telephony] Odbiór z przeglądarki odrzucony (kanał MOBILE): callId={}, agentId={}",
                ex.getCallId(), ex.getAgentId());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
    }

    /**
     * BE-356 (S-C): transfer to an agent on the MOBILE channel is not supported yet (BE-362/BE-417) - HTTP 409 with
     * {@code code=TRANSFER_TO_MOBILE_UNSUPPORTED}. Refused before the customer is moved; nothing changed.
     */
    @ExceptionHandler(TelephonyAdapter.TransferToMobileUnsupportedException.class)
    public ResponseEntity<ProblemDetail> handleTransferToMobile(
            TelephonyAdapter.TransferToMobileUnsupportedException ex) {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.CONFLICT);
        problem.setType(URI.create(ERROR_BASE_URI + "transfer-to-mobile-unsupported"));
        problem.setTitle("Transfer do agenta mobilnego niedostępny");
        problem.setDetail("Ten agent odbiera połączenia w aplikacji mobilnej - transfer do niego nie jest jeszcze "
                + "obsługiwany. Wybierz innego agenta lub kolejkę.");
        problem.setProperty("code", "TRANSFER_TO_MOBILE_UNSUPPORTED");
        problem.setProperty("timestamp", Instant.now());

        log.info("[API][Telephony] Transfer do agenta MOBILE odrzucony: callId={}, agentId={}",
                ex.getCallId(), ex.getAgentId());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
    }

    /** BE-373: MFA reset refused by the state of the account - HTTP 409 with {@code code} (MFA_RESET_SELF, MFA_NOT_ENABLED). */
    @ExceptionHandler(MfaResetConflictException.class)
    public ResponseEntity<ProblemDetail> handleMfaResetConflict(MfaResetConflictException ex) {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.CONFLICT);
        problem.setType(URI.create(ERROR_BASE_URI + "mfa-reset-conflict"));
        problem.setTitle("Reset MFA niemożliwy");
        problem.setDetail(ex.getMessage());
        problem.setProperty("code", ex.getCode().name());
        problem.setProperty("timestamp", Instant.now());

        log.info("[API] Reset MFA odrzucony: code={}", ex.getCode());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
    }

    /**
     * {@code Idempotency-Key} refused (BE-391) - HTTP 409 with a {@code code} the client can act on:
     * {@code KEY_REUSED_WITH_DIFFERENT_REQUEST}, {@code REQUEST_IN_PROGRESS} (retry later),
     * {@code OUTCOME_UNKNOWN} (do not resend blindly), {@code RESULT_UNAVAILABLE}.
     */
    @ExceptionHandler(IdempotencyConflictException.class)
    public ResponseEntity<ProblemDetail> handleIdempotencyConflict(IdempotencyConflictException ex) {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.CONFLICT);
        problem.setType(URI.create(ERROR_BASE_URI + "idempotency-conflict"));
        problem.setTitle("Konflikt klucza idempotentności");
        problem.setDetail(ex.getMessage());
        problem.setProperty("code", ex.getCode().name());
        problem.setProperty("timestamp", Instant.now());

        log.info("[API] Konflikt klucza idempotentności: code={}", ex.getCode());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
    }

    @ExceptionHandler(ConflictException.class)
    public ResponseEntity<ProblemDetail> handleConflictException(
            ConflictException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.CONFLICT);
        problem.setType(URI.create(ERROR_BASE_URI + "conflict"));
        problem.setTitle("Konflikt stanu zasobu");
        problem.setDetail(ex.getMessage());
        problem.setProperty("timestamp", Instant.now());

        log.warn("[API] Konflikt: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
    }

    /**
     * Niedozwolona operacja ze względu na stan domeny (np. MFA już aktywne) – HTTP 409.
     *
     * <p>Używaj {@link InvalidOperationException} zamiast {@link IllegalStateException}
     * dla domenowych naruszeń stanu (patrz klasa wyjątku po szczegóły).
     */
    @ExceptionHandler(InvalidOperationException.class)
    public ResponseEntity<ProblemDetail> handleInvalidOperationException(
            InvalidOperationException ex, WebRequest request) {

        log.warn("[API] Niedozwolona operacja domenowa: {}", ex.getMessage());
        return invalidOperationResponse(ex);
    }

    /** BE-313/315/316: the same HTTP 409, logged at DEBUG because the client asks without knowing who owns the contact. */
    @ExceptionHandler(ContactAccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleContactAccessDeniedException(
            ContactAccessDeniedException ex, WebRequest request) {

        log.debug("[API] Contact access refused: {}", ex.getMessage());
        return invalidOperationResponse(ex);
    }

    private ResponseEntity<ProblemDetail> invalidOperationResponse(InvalidOperationException ex) {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.CONFLICT);
        problem.setType(URI.create(ERROR_BASE_URI + "invalid-operation"));
        problem.setTitle("Niedozwolona operacja");
        problem.setDetail(ex.getMessage());
        problem.setProperty("timestamp", Instant.now());
        if (ex.getErrorCode() != null) {
            problem.setProperty("error", ex.getErrorCode());
        }

        return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
    }

    /**
     * BE-238: per-agent lock not obtained within the lock timeout - transient server-side contention, HTTP 503 with
     * {@code Retry-After} (seconds); {@code error=AGENT_LOCK_TIMEOUT} stays the machine-readable code. No stack trace.
     */
    @ExceptionHandler(AgentLockTimeoutException.class)
    public ResponseEntity<ProblemDetail> handleAgentLockTimeoutException(
            AgentLockTimeoutException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.SERVICE_UNAVAILABLE);
        problem.setType(URI.create(ERROR_BASE_URI + "agent-lock-timeout"));
        problem.setTitle("Agent chwilowo niedostępny dla operacji");
        problem.setDetail(ex.getMessage());
        problem.setProperty("timestamp", Instant.now());
        problem.setProperty("error", AgentLockTimeoutException.ERROR_CODE);

        log.warn("[API] Lock agenta niedostępny w limicie czasu (503, Retry-After={}s)", ex.getRetryAfterSeconds());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header("Retry-After", String.valueOf(ex.getRetryAfterSeconds()))
                .body(problem);
    }

    /**
     * Brakujące zmienne szablonu Mustache – HTTP 422 Unprocessable Entity.
     *
     * <p>Rzucany gdy szablon email zawiera placeholdery, które nie zostały dostarczone
     * w mapie kontekstu renderowania (BE-016).
     */
    @ExceptionHandler(TemplateRenderException.class)
    public ResponseEntity<ProblemDetail> handleTemplateRenderException(
            TemplateRenderException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.UNPROCESSABLE_ENTITY);
        problem.setType(URI.create(ERROR_BASE_URI + "template-missing-variables"));
        problem.setTitle("Brakujące zmienne szablonu");
        problem.setDetail(ex.getMessage());
        problem.setProperty("timestamp", Instant.now());
        problem.setProperty("missingVariables", ex.getMissingVariables());

        log.debug("[API] Brakujące zmienne szablonu: {}", ex.getMissingVariables());
        return ResponseEntity.unprocessableEntity().body(problem);
    }

    /**
     * BE-311: Twilio gave no answer to an operation on a live call (even after a retry) - HTTP 502. More specific
     * than the {@link TelephonyAdapter.TelephonyException} handler (404), which would hide that the call may be live.
     */
    @ExceptionHandler(TelephonyAdapter.CallStateUnknownException.class)
    public ResponseEntity<ProblemDetail> handleCallStateUnknownException(
            TelephonyAdapter.CallStateUnknownException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.BAD_GATEWAY);
        problem.setType(URI.create(ERROR_BASE_URI + "telephony-unavailable"));
        problem.setTitle("Telefonia chwilowo niedostępna");
        problem.setDetail("Operacja na połączeniu mogła nie zostać wykonana. Spróbuj ponownie.");
        problem.setProperty("code", "TELEPHONY_UNAVAILABLE");
        problem.setProperty("timestamp", Instant.now());

        log.warn("[API][Telephony] Stan połączenia nieznany: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(problem);
    }

    /**
     * BE-311: an outbound call was requested and its outcome is unknown (the call may exist) - HTTP 502
     * {@code CALL_OUTCOME_UNKNOWN}. Thrown by the outbound call sites only.
     */
    @ExceptionHandler(com.contactcenter.domain.exception.CallOutcomeUnknownException.class)
    public ResponseEntity<ProblemDetail> handleCallOutcomeUnknownException(
            com.contactcenter.domain.exception.CallOutcomeUnknownException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.BAD_GATEWAY);
        problem.setType(URI.create(ERROR_BASE_URI + "call-outcome-unknown"));
        problem.setTitle("Wynik połączenia nieznany");
        problem.setDetail("Twilio nie potwierdziło utworzenia połączenia. Połączenie mogło zostać zrealizowane.");
        problem.setProperty("code", "CALL_OUTCOME_UNKNOWN");
        problem.setProperty("timestamp", Instant.now());

        log.warn("[API][Twilio] Wynik połączenia nieznany: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(problem);
    }

    /**
     * BE-311: any other Twilio call that got no response (neutral: it says nothing about an outbound call) -
     * HTTP 502 {@code TWILIO_NO_RESPONSE}.
     */
    @ExceptionHandler(com.twilio.exception.ApiConnectionException.class)
    public ResponseEntity<ProblemDetail> handleTwilioConnectionException(
            com.twilio.exception.ApiConnectionException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.BAD_GATEWAY);
        problem.setType(URI.create(ERROR_BASE_URI + "twilio-no-response"));
        problem.setTitle("Brak odpowiedzi dostawcy telefonii");
        problem.setDetail("No response from the telephony provider");
        problem.setProperty("code", "TWILIO_NO_RESPONSE");
        problem.setProperty("timestamp", Instant.now());

        log.warn("[API][Twilio] Brak odpowiedzi Twilio: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(problem);
    }

    /**
     * Sesja połączenia telefonicznego nie istnieje lub operacja niedozwolona – HTTP 404.
     *
     * <p>Rzucany przez {@code TwilioTelephonyAdapter} i {@code MockTelephonyAdapter}
     * gdy callId nie odpowiada żadnej aktywnej sesji lub sesja jest w złym stanie.
     * Zwracamy 404 (nie 500) – to błąd po stronie klienta (nieistniejące/wygasłe callId).
     */
    @ExceptionHandler(TelephonyAdapter.TelephonyException.class)
    public ResponseEntity<ProblemDetail> handleTelephonyException(
            TelephonyAdapter.TelephonyException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.NOT_FOUND);
        problem.setType(URI.create(ERROR_BASE_URI + "telephony-session-not-found"));
        problem.setTitle("Sesja połączenia nie istnieje");
        problem.setDetail(ex.getMessage());
        problem.setProperty("timestamp", Instant.now());

        log.warn("[API][Telephony] Sesja połączenia nie znaleziona: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(problem);
    }

    /**
     * Operacja nieobsługiwana przez bieżącą implementację – HTTP 501 Not Implemented.
     *
     * <p>Rzucany np. przez {@code TwilioTelephonyAdapter.initiateTransfer()} gdy
     * adapter nie obsługuje danego {@code TransferTargetType} (np. QUEUE lub AGENT
     * wymagające osobnej integracji Twilio). Zwracamy 501, a nie 500, bo to informacja
     * dla klienta, że operacja jest planowana lecz jeszcze niezrealizowana.
     */
    @ExceptionHandler(UnsupportedOperationException.class)
    public ResponseEntity<ProblemDetail> handleUnsupportedOperationException(
            UnsupportedOperationException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.NOT_IMPLEMENTED);
        problem.setType(URI.create(ERROR_BASE_URI + "not-implemented"));
        problem.setTitle("Operacja niezaimplementowana");
        problem.setDetail(ex.getMessage() != null
                ? ex.getMessage()
                : "Ta operacja nie jest obsługiwana przez bieżącą implementację.");
        problem.setProperty("timestamp", Instant.now());

        log.warn("[API] Wywołanie niezaimplementowanej operacji: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).body(problem);
    }

    /**
     * Błąd zewnętrznego API Twilio – HTTP 502 Bad Gateway.
     *
     * <p>Rzucany gdy wywołanie Twilio REST API zakończy się niepowodzeniem
     * (niedostępność usługi, błąd autoryzacji, timeout).
     */
    @ExceptionHandler(TwilioApiException.class)
    public ResponseEntity<ProblemDetail> handleTwilioApiException(
            TwilioApiException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.BAD_GATEWAY);
        problem.setType(URI.create(ERROR_BASE_URI + "twilio-api-error"));
        problem.setTitle("Błąd zewnętrznego API Twilio");
        problem.setDetail(ex.getMessage());
        problem.setProperty("timestamp", Instant.now());

        log.warn("[API][Twilio] Błąd Twilio API: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(problem);
    }

    /**
     * BE-351: Push Credential of the mobile app unusable / not provisionable - HTTP 409 (502 when Twilio failed) with
     * the stable {@code code} (PUSH_NOT_CONFIGURED for the app path). The detail never contains a secret.
     */
    @ExceptionHandler(PushCredentialException.class)
    public ResponseEntity<ProblemDetail> handlePushCredentialException(PushCredentialException ex) {

        HttpStatus status = switch (ex.getCode()) {
            case PUSH_PROVISIONING_FAILED -> HttpStatus.BAD_GATEWAY;
            case TWILIO_APIKEY_MISSING -> HttpStatus.NOT_FOUND;
            default -> HttpStatus.CONFLICT;
        };
        ProblemDetail problem = ProblemDetail.forStatus(status);
        problem.setType(URI.create(ERROR_BASE_URI + "push-credential"));
        problem.setTitle("Poświadczenia push aplikacji mobilnej");
        problem.setDetail(ex.getMessage());
        problem.setProperty("code", ex.getCode().name());
        problem.setProperty("timestamp", Instant.now());

        log.warn("[API][PushCredential] code={}", ex.getCode());
        return ResponseEntity.status(status).body(problem);
    }

    /**
     * Błąd zewnętrznego API WhatsApp Business (Meta Graph API) – HTTP 502 Bad Gateway.
     *
     * <p>Rzucany przez {@code WhatsAppAdapter} gdy wysyłka wiadomości przez Cloud API
     * zakończy się niepowodzeniem (błąd HTTP, timeout, błąd sieciowy).
     */
    @ExceptionHandler(WhatsAppApiException.class)
    public ResponseEntity<ProblemDetail> handleWhatsAppApiException(
            WhatsAppApiException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.BAD_GATEWAY);
        problem.setType(URI.create(ERROR_BASE_URI + "whatsapp-api-error"));
        problem.setTitle("Błąd zewnętrznego API WhatsApp");
        problem.setDetail(ex.getMessage());
        problem.setProperty("timestamp", Instant.now());

        log.warn("[API][WhatsApp] Błąd WhatsApp Cloud API: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(problem);
    }

    /**
     * Brak konfiguracji AI dla tenanta – HTTP 422 Unprocessable Entity.
     *
     * <p>Rzucany przez {@code AiSummaryService} gdy tenant nie skonfigurował jeszcze
     * dostawcy AI (klucz API, wybór modelu). Zwracamy 422 – żądanie jest poprawne
     * składniowo, ale nie może być przetworzone z powodu braku konfiguracji po stronie tenanta.
     */
    @ExceptionHandler(AiConfigNotFoundException.class)
    public ResponseEntity<ProblemDetail> handleAiConfigNotFoundException(
            AiConfigNotFoundException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.UNPROCESSABLE_ENTITY);
        problem.setType(URI.create(ERROR_BASE_URI + "ai-config-not-found"));
        problem.setTitle("Brak konfiguracji AI");
        problem.setDetail(ex.getMessage());
        problem.setProperty("timestamp", Instant.now());

        log.warn("[API][AI] Brak konfiguracji AI: {}", ex.getMessage());
        return ResponseEntity.unprocessableEntity().body(problem);
    }

    /**
     * Błąd generowania podsumowania AI – HTTP 502 Bad Gateway.
     *
     * <p>Rzucany przez {@code AiSummaryClient} gdy zewnętrzny serwis AI jest niedostępny,
     * zwrócił błąd HTTP lub przekroczył timeout. Analogicznie do {@link TwilioApiException}.
     */
    @ExceptionHandler(AiSummaryGenerationException.class)
    public ResponseEntity<ProblemDetail> handleAiSummaryGenerationException(
            AiSummaryGenerationException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.BAD_GATEWAY);
        problem.setType(URI.create(ERROR_BASE_URI + "ai-summary-generation-error"));
        problem.setTitle("Błąd generowania podsumowania AI");
        problem.setDetail(ex.getMessage());
        problem.setProperty("timestamp", Instant.now());

        log.warn("[API][AI] Błąd serwisu AI: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(problem);
    }

    /**
     * Nieznana ścieżka (brak handlera i brak statycznego zasobu) – HTTP 404.
     *
     * <p>Spring 6.1+ rzuca {@link NoResourceFoundException} gdy żądanie trafi do
     * {@code ResourceHttpRequestHandler} bez dopasowanego zasobu. Bez tego handlera wyjątek trafiałby
     * do catch-all i dawał fałszywe 500 (BE-161). Nie loguje na ERROR i nie ujawnia szczegółów
     * wewnętrznych (ani ścieżki zasobu z komunikatu wyjątku). Nie dotyczy 405 – to inny wyjątek.
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ProblemDetail> handleNoResourceFoundException(
            NoResourceFoundException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.NOT_FOUND);
        problem.setType(URI.create(ERROR_BASE_URI + "resource-not-found"));
        problem.setTitle("Zasób nie istnieje");
        problem.setDetail("Żądana ścieżka nie istnieje.");
        problem.setProperty("message", "Żądana ścieżka nie istnieje.");
        problem.setProperty("timestamp", Instant.now());

        log.debug("[API] Nieznana ścieżka: {}", ex.getResourcePath());
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(problem);
    }

    /**
     * Niewłaściwa metoda HTTP na istniejącej ścieżce – HTTP 405 (z nagłówkiem {@code Allow}).
     *
     * <p>Bez tego handlera catch-all przechwytywał wyjątek i zwracał fałszywe 500 (wykryte przy BE-161,
     * kryterium „405 bez regresji” nie było spełnione już na stanie wyjściowym).
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ProblemDetail> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException ex, WebRequest request) {

        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.METHOD_NOT_ALLOWED);
        problem.setType(URI.create(ERROR_BASE_URI + "method-not-allowed"));
        problem.setTitle("Metoda HTTP nieobsługiwana");
        problem.setDetail("Metoda HTTP nie jest obsługiwana dla tej ścieżki.");
        problem.setProperty("message", "Metoda HTTP nie jest obsługiwana dla tej ścieżki.");
        problem.setProperty("timestamp", Instant.now());

        log.debug("[API] Niewłaściwa metoda HTTP: {}", ex.getMethod());
        // getHeaders() builds the Allow header from the supported methods (empty when none known)
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).headers(ex.getHeaders()).body(problem);
    }

    /**
     * {@link ResponseStatusException} rzucany przez serwisy domenowe (400/404/503...) - zwraca JEGO status,
     * a nie 500 z catch-all {@link #handleGenericException}. Bez tego handlera catch-all przechwytuje
     * wyjatek przed {@code ResponseStatusExceptionResolver} i np. 404 "brak nagrania/EML" konczylo sie 500.
     */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ProblemDetail> handleResponseStatusException(
            ResponseStatusException ex, WebRequest request) {

        HttpStatus status = HttpStatus.resolve(ex.getStatusCode().value());
        HttpStatus effective = status != null ? status : HttpStatus.INTERNAL_SERVER_ERROR;

        ProblemDetail problem = ProblemDetail.forStatus(effective);
        problem.setType(URI.create(ERROR_BASE_URI + "response-status"));
        problem.setTitle(effective.getReasonPhrase());
        String reason = ex.getReason() != null ? ex.getReason() : effective.getReasonPhrase();
        problem.setDetail(reason);
        // "message" mirrors "detail": the frontend error interceptor reads body.message / body.error.
        problem.setProperty("message", reason);
        problem.setProperty("timestamp", Instant.now());

        if (effective.is5xxServerError()) {
            log.error("[API] ResponseStatusException {}: {}", effective.value(), ex.getReason(), ex);
        } else {
            log.debug("[API] ResponseStatusException {}: {}", effective.value(), ex.getReason());
        }
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(effective);
        ex.getHeaders().forEach((name, values) -> builder.header(name, values.toArray(String[]::new)));
        return builder.body(problem);
    }

    /**
     * Pozostale wyjatki Spring MVC implementujace {@link ErrorResponse} (BE-163) - bez tego handlera
     * trafialy do catch-all i dawaly falszywe 500.
     *
     * <ul>
     *   <li>415 {@link HttpMediaTypeNotSupportedException}, 406 {@link HttpMediaTypeNotAcceptableException}</li>
     *   <li>400 {@link MissingServletRequestParameterException}, {@link MissingServletRequestPartException},
     *       {@link ServletRequestBindingException} (w tym {@link MissingRequestHeaderException})</li>
     *   <li>503 {@link AsyncRequestTimeoutException}</li>
     * </ul>
     *
     * <p>Status i naglowki (np. {@code Accept} dla 415) pochodza z {@link ErrorResponse}. Tresc jest
     * generyczna - nie ujawnia nazw klas, stack trace'ow ani komunikatow wyjatkow (poza nazwa brakujacego
     * parametru/naglowka/czesci, ktora klient sam zna). Content-Type jest ustawiony jawnie na
     * {@code application/problem+json}, wiec 406 nie konczy sie kolejnym 406/500 gdy klient odrzuca
     * ten format w {@code Accept}.
     */
    @ExceptionHandler({
            HttpMediaTypeNotSupportedException.class,
            HttpMediaTypeNotAcceptableException.class,
            MissingServletRequestParameterException.class,
            MissingServletRequestPartException.class,
            ServletRequestBindingException.class,
            AsyncRequestTimeoutException.class
    })
    public ResponseEntity<ProblemDetail> handleSpringMvcErrorResponse(Exception ex, WebRequest request) {
        // Every type bound above implements ErrorResponse (Spring 6); fall back to 500 defensively.
        HttpStatus status = ex instanceof ErrorResponse er ? HttpStatus.resolve(er.getStatusCode().value()) : null;
        HttpStatus effective = status != null ? status : HttpStatus.INTERNAL_SERVER_ERROR;

        // A 5xx coming from Spring MVC (e.g. MissingPathVariableException = server-side mapping bug) is not
        // the client's fault: answer with the generic 500 body, like the catch-all. Only the async
        // timeout keeps its own 503 semantics.
        boolean genericServerError = effective.is5xxServerError() && !(ex instanceof AsyncRequestTimeoutException);
        if (genericServerError) {
            effective = HttpStatus.INTERNAL_SERVER_ERROR;
        }

        String slug;
        String title;
        String detail;
        if (genericServerError) {
            slug = "internal-error";
            title = "Wewnętrzny błąd serwera";
            detail = "Wystąpił nieoczekiwany błąd. Spróbuj ponownie lub skontaktuj się z administratorem.";
        } else if (ex instanceof HttpMediaTypeNotSupportedException) {
            slug = "unsupported-media-type";
            title = "Nieobsługiwany typ treści";
            detail = "Typ treści żądania nie jest obsługiwany.";
        } else if (ex instanceof HttpMediaTypeNotAcceptableException) {
            slug = "not-acceptable";
            title = "Nieobsługiwany format odpowiedzi";
            detail = "Żądany format odpowiedzi nie jest obsługiwany.";
        } else if (ex instanceof MissingServletRequestParameterException e) {
            slug = "missing-parameter";
            title = "Brak wymaganego parametru";
            detail = "Brak wymaganego parametru '" + e.getParameterName() + "'.";
        } else if (ex instanceof MissingServletRequestPartException e) {
            slug = "missing-request-part";
            title = "Brak wymaganej części żądania";
            detail = "Brak wymaganej części żądania '" + e.getRequestPartName() + "'.";
        } else if (ex instanceof MissingRequestHeaderException e) {
            slug = "missing-header";
            title = "Brak wymaganego nagłówka";
            detail = "Brak wymaganego nagłówka '" + e.getHeaderName() + "'.";
        } else if (ex instanceof MissingRequestCookieException e) {
            slug = "missing-cookie";
            title = "Brak wymaganego ciasteczka";
            detail = "Brak wymaganego ciasteczka '" + e.getCookieName() + "'.";
        } else if (ex instanceof AsyncRequestTimeoutException) {
            slug = "request-timeout";
            title = "Przekroczono czas przetwarzania";
            detail = "Przetwarzanie żądania przekroczyło limit czasu. Spróbuj ponownie.";
        } else {
            slug = "invalid-request";
            title = "Nieprawidłowe żądanie";
            detail = "Żądanie jest nieprawidłowe.";
        }

        if (effective.is5xxServerError()) {
            log.error("[API] {} -> {} ({}): {}", ex.getClass().getSimpleName(), effective.value(),
                    request.getDescription(false), ex.getMessage());
        } else {
            log.debug("[API] {} -> {} ({}): {}", ex.getClass().getSimpleName(), effective.value(),
                    request.getDescription(false), ex.getMessage());
        }

        ResponseEntity.BodyBuilder builder = ResponseEntity.status(effective);
        if (!genericServerError && ex instanceof ErrorResponse er) {
            // e.g. Accept for 415, Retry-After if provided
            builder.headers(er.getHeaders());
        }
        ProblemDetail body = problem(effective, slug, title, detail);
        return builder.contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }

    /**
     * Nieczytelne cialo zadania (zly JSON, zly typ pola, brak body) - HTTP 400 (BE-163).
     *
     * <p>Nie ujawnia komunikatu Jacksona (nazwy klas, sciezki pol, fragmenty payloadu). Lokalny handler w
     * {@code CampaignArchiveSettingController} (HTTP 422) ma pierwszenstwo i pozostaje bez zmian.
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ProblemDetail> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex, WebRequest request) {

        log.debug("[API] Nieczytelne ciało żądania: {}", ex.getClass().getSimpleName());
        return ResponseEntity.badRequest()
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem(HttpStatus.BAD_REQUEST, "malformed-request-body", "Nieprawidłowa treść żądania",
                        "Treść żądania jest nieprawidłowa lub nie można jej odczytać."));
    }

    /**
     * Przekroczony limit rozmiaru uploadu (multipart) - HTTP 413 (BE-163). Nie podaje limitu ani
     * konfiguracji serwera.
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ProblemDetail> handleMaxUploadSizeExceeded(
            MaxUploadSizeExceededException ex, WebRequest request) {

        log.info("[API] Przekroczony maksymalny rozmiar uploadu ({})", request.getDescription(false));
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem(HttpStatus.PAYLOAD_TOO_LARGE, "payload-too-large", "Zbyt duży plik",
                        "Przesłany plik lub żądanie przekracza dopuszczalny rozmiar."));
    }

    /** Builds a project-format problem body; "message" mirrors "detail" for the frontend interceptor. */
    private static ProblemDetail problem(HttpStatus status, String slug, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatus(status);
        problem.setType(URI.create(ERROR_BASE_URI + slug));
        problem.setTitle(title);
        problem.setDetail(detail);
        problem.setProperty("message", detail);
        problem.setProperty("timestamp", Instant.now());
        return problem;
    }

    /**
     * Nieoczekiwane błędy serwera – HTTP 500.
     *
     * <p>Loguje stack trace, zwraca ogólny komunikat (bez ujawniania szczegółów).
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleGenericException(
            Exception ex, WebRequest request) {

        log.error("[API] Nieoczekiwany błąd serwera: {}", ex.getMessage(), ex);
        return internalErrorResponse();
    }

    private ResponseEntity<ProblemDetail> internalErrorResponse() {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.INTERNAL_SERVER_ERROR);
        problem.setType(URI.create(ERROR_BASE_URI + "internal-error"));
        problem.setTitle("Wewnętrzny błąd serwera");
        problem.setDetail("Wystąpił nieoczekiwany błąd. Spróbuj ponownie lub skontaktuj się z administratorem.");
        problem.setProperty("timestamp", Instant.now());

        return ResponseEntity.internalServerError().body(problem);
    }
}
