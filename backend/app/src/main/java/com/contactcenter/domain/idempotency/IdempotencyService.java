package com.contactcenter.domain.idempotency;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Generic {@code Idempotency-Key} mechanism (BE-391; SMS, BE-368, reuses it with another operation name).
 *
 * <p>Flow of {@link #execute}: the key is reserved first (insert-or-conflict on the primary key, committed at once),
 * only the request that won the reservation performs the side effect. Everyone else, on this or another instance:
 * <ul>
 *   <li>same key, different request -> 409 {@code KEY_REUSED_WITH_DIFFERENT_REQUEST};</li>
 *   <li>first request completed -> its result is replayed, no second side effect;</li>
 *   <li>first request running -> waits up to {@code idempotency.in-progress-wait} for it, then 409
 *       {@code REQUEST_IN_PROGRESS};</li>
 *   <li>first request of unknown outcome (or an IN_PROGRESS row older than {@code idempotency.stale-after}, i.e. the
 *       instance died) -> 409 {@code OUTCOME_UNKNOWN}: never repeated silently.</li>
 * </ul>
 * When the side effect throws, the key is released only if the caller says the effect certainly did not happen
 * ({@code notExecuted}); every other failure leaves the key in OUTCOME_UNKNOWN.
 *
 * <p>The reservation, the completion mark and the release each commit in a transaction of their own
 * (REQUIRES_NEW), so other requests see the key before the side effect starts, even when the caller has a transaction.
 */
@Slf4j
@Service
public class IdempotencyService {

    private final IdempotencyKeyRepository repository;
    private final ObjectMapper fingerprintMapper;
    private final Duration ttl;
    private final Duration inProgressWait;
    private final Duration staleAfter;
    private final Duration pollInterval;

    public IdempotencyService(IdempotencyKeyRepository repository, ObjectMapper objectMapper,
                       @Value("${idempotency.ttl:PT24H}") Duration ttl,
                       @Value("${idempotency.in-progress-wait:PT5S}") Duration inProgressWait,
                       @Value("${idempotency.stale-after:PT5M}") Duration staleAfter,
                       @Value("${idempotency.poll-interval:PT0.1S}") Duration pollInterval) {
        this.repository = repository;
        this.fingerprintMapper = objectMapper;
        this.ttl = ttl;
        this.inProgressWait = inProgressWait;
        this.staleAfter = staleAfter;
        this.pollInterval = pollInterval;
    }

    /** Result of {@link #execute}: the value and whether it is a replay of an earlier request. */
    public record Outcome<T>(T value, boolean replayed) {}

    /**
     * SHA-256 (hex) of the JSON form of the request. Records serialise their components in a fixed order, so equal
     * requests give equal fingerprints. The hash is stored instead of the request (no PII in the table).
     */
    public String fingerprint(Object request) {
        try {
            byte[] json = fingerprintMapper.writeValueAsBytes(request);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * @param scope       identity of the request
     * @param action      the side effect
     * @param toRef       reference of the result (ids only, no PII), stored to replay it
     * @param fromRef     loads the result back from its reference; empty when it no longer exists
     * @param notExecuted true for a failure after which the side effect certainly did not happen (key is released)
     */
    public <T> Outcome<T> execute(IdempotencyScope scope, Supplier<T> action,
                                  Function<T, Map<String, String>> toRef,
                                  Function<Map<String, String>, Optional<T>> fromRef,
                                  Predicate<RuntimeException> notExecuted) {
        long deadline = System.nanoTime() + inProgressWait.toNanos();
        while (true) {
            if (repository.reserve(scope, ttl.toSeconds())) {
                return new Outcome<>(perform(scope, action, toRef, notExecuted), false);
            }
            Optional<IdempotencyRecord> existing = repository.find(scope);
            if (existing.isEmpty()) {
                continue; // released or expired between the two statements: try to reserve again
            }
            IdempotencyRecord record = existing.get();
            if (!record.requestHash().equals(scope.requestHash())) {
                log.warn("[Idempotency] Key reused with a different request: operation={}, tenant={}, user={}",
                        scope.operation(), scope.tenantId(), scope.userId());
                throw new IdempotencyConflictException(IdempotencyConflictException.Code.KEY_REUSED_WITH_DIFFERENT_REQUEST,
                        "Idempotency-Key był już użyty z inną treścią żądania. Użyj nowego klucza dla nowego żądania.");
            }
            switch (record.state()) {
                case COMPLETED -> {
                    T replayed = fromRef.apply(record.responseRef()).orElseThrow(() -> new IdempotencyConflictException(
                            IdempotencyConflictException.Code.RESULT_UNAVAILABLE,
                            "Pierwsze żądanie z tym kluczem zakończyło się powodzeniem, ale jego wynik nie jest już dostępny."));
                    log.info("[Idempotency] Replay of a completed request: operation={}, tenant={}", scope.operation(),
                            scope.tenantId());
                    return new Outcome<>(replayed, true);
                }
                case OUTCOME_UNKNOWN -> throw unknown();
                case IN_PROGRESS -> {
                    if (record.ageSeconds() > staleAfter.toSeconds()) {
                        // The first request is far older than any request lasts: its instance most likely died after
                        // the side effect may have started. Not repeated.
                        log.warn("[Idempotency] Stale IN_PROGRESS key treated as unknown outcome: operation={}, tenant={}, ageSeconds={}",
                                scope.operation(), scope.tenantId(), (long) record.ageSeconds());
                        throw unknown();
                    }
                    if (System.nanoTime() >= deadline) {
                        throw new IdempotencyConflictException(IdempotencyConflictException.Code.REQUEST_IN_PROGRESS,
                                "Pierwsze żądanie z tym kluczem jest jeszcze przetwarzane. Ponów za chwilę z tym samym kluczem.");
                    }
                    sleep();
                }
            }
        }
    }

    private <T> T perform(IdempotencyScope scope, Supplier<T> action, Function<T, Map<String, String>> toRef,
                          Predicate<RuntimeException> notExecuted) {
        T result;
        try {
            result = action.get();
        } catch (RuntimeException e) {
            if (notExecuted.test(e)) {
                release(scope);
            } else {
                markUnknown(scope);
            }
            throw e;
        }
        try {
            if (!repository.markCompleted(scope, toRef.apply(result))) {
                log.error("[Idempotency] Reservation lost before completion: operation={}, tenant={}", scope.operation(),
                        scope.tenantId());
            }
        } catch (RuntimeException e) {
            // The side effect happened; the row stays IN_PROGRESS and turns into "unknown outcome" for a retry.
            log.error("[Idempotency] Could not store the result of a completed request: operation={}, tenant={}",
                    scope.operation(), scope.tenantId(), e);
        }
        return result;
    }

    private void release(IdempotencyScope scope) {
        try {
            repository.release(scope);
        } catch (RuntimeException e) {
            log.error("[Idempotency] Could not release the key: operation={}, tenant={}", scope.operation(),
                    scope.tenantId(), e);
        }
    }

    private void markUnknown(IdempotencyScope scope) {
        try {
            repository.markOutcomeUnknown(scope);
        } catch (RuntimeException e) {
            log.error("[Idempotency] Could not mark the key as unknown outcome: operation={}, tenant={}",
                    scope.operation(), scope.tenantId(), e);
        }
    }

    private static IdempotencyConflictException unknown() {
        return new IdempotencyConflictException(IdempotencyConflictException.Code.OUTCOME_UNKNOWN,
                "Pierwsze żądanie z tym kluczem mogło zostać zrealizowane, ale jego wynik jest nieznany. "
                        + "Nie powtarzamy go automatycznie: sprawdź, czy wiadomość została wysłana, i dopiero wtedy użyj nowego klucza.");
    }

    private void sleep() {
        try {
            Thread.sleep(Math.max(10, pollInterval.toMillis()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IdempotencyConflictException(IdempotencyConflictException.Code.REQUEST_IN_PROGRESS,
                    "Przerwano oczekiwanie na pierwsze żądanie z tym kluczem.");
        }
    }
}
