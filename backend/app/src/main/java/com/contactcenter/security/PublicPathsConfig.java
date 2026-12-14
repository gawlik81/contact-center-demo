package com.contactcenter.security;

import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Centralna lista publicznych ścieżek HTTP (bez wymaganego JWT).
 *
 * <p>Jedno źródło prawdy dla {@link TenantFilter} i {@link JwtAuthFilter} (pominięcie weryfikacji tokenu).
 * Prefiksy dopasowywane są przez {@code startsWith}; te bez końcowego slasha ({@code /ws}, {@code /api/logs})
 * łapią też look-alike ({@code /wsfoo}) – dziś brak takich mapowań, prefiksów celowo nie zmieniamy (BE-263, P4).
 * Lista w {@link SecurityConfig} używa wzorców Spring Security (z {@code /**}) i jest
 * utrzymywana ręcznie – zgodność z tą listą pilnuje {@code PublicPathsSecurityConsistencyMvcTest} (BE-264).
 *
 * <p>Dodając nowy publiczny endpoint: zaktualizuj obie listy. Zdecyduj też, czy
 * {@code CrossTenantAspect} ma wyciszać ERROR dla tego prefiksu (BE-261: test spójności to wymusi).
 */
@Component
public class PublicPathsConfig {

    public static final List<String> PUBLIC_PREFIXES = List.of(
            "/actuator/health",
            "/api-docs",
            "/swagger-ui",
            "/api/auth/login",
            "/api/auth/refresh",
            "/api/public/",
            "/webhooks/",
            // Webhook VoIP – weryfikacja przez X-Webhook-Secret (nie przez JWT)
            "/api/telephony/webhook",
            // Hold music TwiML – wywoływany przez Twilio jako waitUrl w Conference (bez JWT)
            "/api/telephony/hold-music",
            // WebSocket/SockJS endpoint – autentykacja JWT dzieje się w STOMP CONNECT frame
            "/ws",
            // WebSocket plain endpoint (bez SockJS) – używany przez Angular Agent Desktop
            "/ws-native",
            // Endpoint przyjmowania logów z frontendu – publiczny (FE wysyła logi przed zalogowaniem)
            "/api/logs",
            // OAuth callback social media – wywoływany przez serwer OAuth bez JWT
            "/api/oauth/",
            // Webhooks social media (Facebook/Instagram/WhatsApp) – weryfikacja przez HMAC X-Hub-Signature.
            // Obejmuje tez trasy voicebota ElevenLabs per tenant (BE-325/BE-326): .../elevenlabs/tools/{tenantId}/escalate
            // (sekret narzedzia w X-CC-Tool-Secret) i .../elevenlabs/post-call/{tenantId} (HMAC sekretem webhooka tenanta)
            // - uwierzytelnia je kontroler, nie JWT; nowy prefiks NIE byl potrzebny.
            "/api/webhooks/",
            // Zasoby UI pluginu (plugin-ui/) – wczytywane przez sandboxowany <iframe> bez JWT
            // agenta; autoryzacja dzieje się na poziomie strony hosta Angular, nie tego endpointu
            // (ARCHITECTURE.md §11.10, EPIC-28 BE-107). Pliki statyczne, niesekretne.
            "/plugin-assets/",
            // PluginUiSdk (plugin-ui-sdk.js) – plik statyczny serwowany z resources/static/,
            // wstrzykiwany przez deweloperów pluginów w ich plugin-ui/index.html (<script src=...>).
            // Wczytywany przez ten sam sandboxowany <iframe> co plugin-assets, bez JWT agenta
            // (EPIC-28, ticket uzupełniający kontrakt FE-099 nieprzewidziany w BE-107).
            "/plugin-ui-sdk.js"
    );

    /**
     * Czy ścieżka jest publiczna (dopasowanie {@code startsWith} do {@link #PUBLIC_PREFIXES}).
     * Wspólna logika {@link TenantFilter} i {@link JwtAuthFilter}; {@code null} -> {@code false}.
     */
    public static boolean isPublic(String path) {
        return path != null && PUBLIC_PREFIXES.stream().anyMatch(path::startsWith);
    }
}
