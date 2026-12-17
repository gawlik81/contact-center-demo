package com.contactcenter.security;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpServletRequest;

/**
 * BE-257: licznik odmów 401 ({@code security.unauthorized{reason}}). Zastępuje wpisy DEBUG - front odpytuje API co
 * kilka sekund, więc po unieważnieniu tokenu logi były zbyt głośne, a nie dawały agregatu do alertu.
 *
 * <p>Tag {@code reason} pochodzi WYŁĄCZNIE ze stałego {@link Reason} (nigdy z komunikatu parsera, ścieżki ani
 * identyfikatora tenanta/użytkownika), więc kardynalność jest ograniczona do liczby wartości enum.
 */
@Component
public class UnauthorizedMetrics {

    public static final String METER_NAME = "security.unauthorized";

    /** Atrybut żądania: {@link JwtAuthFilter} zapisuje tu przyczynę, gdy przepuszcza żądanie bez uwierzytelnienia. */
    static final String REASON_ATTRIBUTE = UnauthorizedMetrics.class.getName() + ".REASON";

    /** Zamknięty zbiór przyczyn 401 (wartość tagu = {@link #tag()}). */
    public enum Reason {
        /** Brak nagłówka {@code Authorization: Bearer}. */
        NO_CREDENTIALS,
        /** Token poprawny, ale wygasły ({@code JwtValidationException#isExpired}) - normalne odświeżanie sesji. */
        EXPIRED,
        /** Token niepoprawny: podpis/issuer/format/claims ({@code JwtValidationException}, nie wygaśnięcie). */
        INVALID_TOKEN,
        /** Token bez {@code tenant_id} dla roli innej niż SUPER_ADMIN. */
        MISSING_TENANT,
        /** Token na blackliście lub unieważniony znacznikiem revoked-since (per user / per sid). */
        REVOKED,
        /** Tenant nieaktywny lub zawieszony ({@code TenantStatusGate}). */
        TENANT_BLOCKED,
        /** Użytkownik z poprawnego tokenu nie istnieje / jest nieaktywny ({@code UsernameNotFoundException}). */
        USER_NOT_FOUND,
        /** Awaria infrastruktury w {@link JwtAuthFilter} (np. Redis niedostępny) - fail-closed. Alertowalne. */
        AUTH_UNAVAILABLE,
        /** Żądanie dotarło do entry pointu bez przyczyny zapisanej przez filtry. */
        UNAUTHENTICATED;

        String tag() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** Reason dla błędu parsera JWT: wygaśnięcie odróżnione od reszty (podpis/issuer/format). */
    public static Reason reasonOf(JwtParser.JwtValidationException e) {
        return e.isExpired() ? Reason.EXPIRED : Reason.INVALID_TOKEN;
    }

    /** BE-347: counter of requests refused because the token belongs to an unfinished login (tag {@code code}). */
    public static final String PENDING_DENIED_METER = "security.pending_auth.denied";

    private final MeterRegistry meters;

    public UnauthorizedMetrics(MeterRegistry meters) {
        this.meters = meters;
    }

    public void record(Reason reason) {
        meters.counter(METER_NAME, "reason", reason.tag()).increment();
    }

    /** BE-347: a pending token hit an endpoint it may not use (403, not 401). Tag = fixed {@link PendingAuth} code. */
    public void recordPendingDenied(PendingAuth pending) {
        meters.counter(PENDING_DENIED_METER, "code", pending.errorCode()).increment();
    }

    /** Zapamiętuje przyczynę na żądaniu; odczytuje ją {@link UnauthorizedEntryPoint}. */
    static void markReason(HttpServletRequest request, Reason reason) {
        request.setAttribute(REASON_ATTRIBUTE, reason);
    }

    static Reason reasonOf(HttpServletRequest request) {
        return request.getAttribute(REASON_ATTRIBUTE) instanceof Reason r ? r : Reason.UNAUTHENTICATED;
    }
}
