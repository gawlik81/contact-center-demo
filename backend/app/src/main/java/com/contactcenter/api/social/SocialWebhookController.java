package com.contactcenter.api.social;

import com.contactcenter.domain.social.SocialPlatform;
import com.contactcenter.domain.social.IncomingSocialMessage;
import com.contactcenter.domain.social.SocialMessagePublisher;
import com.contactcenter.domain.social.SocialWebhookAuthService;
import com.contactcenter.domain.social.MetaSignatureVerifier;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Kontroler obsługujący webhooki od platform social media.
 *
 * <p>Endpointy PUBLICZNE (bez JWT) – platformy wywołują je bezpośrednio:
 * <ul>
 *   <li>{@code POST /api/webhooks/facebook} – nowa wiadomość Messenger</li>
 *   <li>{@code POST /api/webhooks/instagram} – nowa wiadomość Instagram Direct</li>
 *   <li>{@code POST /api/webhooks/whatsapp} – nowa wiadomość WhatsApp</li>
 *   <li>{@code GET /api/webhooks/facebook} – weryfikacja webhooka przez Meta</li>
 *   <li>{@code GET /api/webhooks/instagram} – weryfikacja webhooka przez Meta</li>
 *   <li>{@code GET /api/webhooks/whatsapp} – weryfikacja webhooka</li>
 * </ul>
 *
 * <p><strong>Wzorzec async:</strong> Każdy webhook zwraca HTTP 200 natychmiast (< 3s).
 * Payload jest parsowany defensywnie (try-catch), po czym zdarzenie jest publikowane
 * do kolejki RabbitMQ przez {@link SocialMessagePublisher}. Właściwe przetwarzanie
 * odbywa się asynchronicznie w {@link com.contactcenter.domain.social.SocialMessageConsumer}.
 *
 * <p><strong>Bezpieczeństwo (BE-299):</strong> każdy POST musi nieść poprawny nagłówek
 * {@code X-Hub-Signature-256} (HMAC SHA-256 z app secret Meta liczony na SUROWYCH bajtach body),
 * a GET verify musi przedstawić {@code hub.verify_token} skonfigurowany dla integracji danej
 * platformy. Weryfikacja odbywa się w {@link SocialWebhookAuthService} (semantyka batcha: wystarczy, że podpis
 * pasuje do sekretu któregoś wpisu; przetwarzane są tylko wpisy z tym samym sekretem). Za duże body → <b>HTTP 413</b>;
 * brak/zły podpis lub format nagłówka, zły JSON, nieznane integracje/brak sekretu lub zły token → jednolite <b>HTTP 403</b> (bez ujawniania powodu; powód
 * trafia tylko do logu WARN, bez sekretów i bez body), nic nie trafia do RabbitMQ. Flaga
 * {@code social.webhook.signature-validation-enabled=false} (tylko dev) przywraca stare zachowanie
 * (akceptuj wszystko).
 *
 * <p>Po POPRAWNYM podpisie zachowanie jest jak dawniej: HTTP 200 natychmiast, także przy błędzie
 * parsowania (platformy retryują przy 5xx) – błędy są logowane.
 */
@Slf4j
@RestController
@RequestMapping("/api/webhooks")
@RequiredArgsConstructor
public class SocialWebhookController {

    private final SocialMessagePublisher socialMessagePublisher;
    private final ObjectMapper objectMapper;
    private final SocialWebhookAuthService webhookAuthService;

    // =========================================================================
    // Weryfikacja webhooka (GET) – wymagane przez Meta przy rejestracji
    // =========================================================================

    /**
     * Weryfikacja webhooka Facebook przez Meta.
     *
     * <p>Meta wysyła GET z parametrami {@code hub.mode=subscribe}, {@code hub.verify_token}
     * i {@code hub.challenge}. Challenge jest zwracany (text/plain) WYŁĄCZNIE gdy
     * {@code hub.verify_token} zgadza się (porównanie stałoczasowe) z tokenem skonfigurowanym dla
     * integracji danej platformy lub z tokenem platformowym; w przeciwnym razie 403.
     */
    @GetMapping("/facebook")
    public ResponseEntity<String> verifyFacebookWebhook(
            @RequestParam(value = "hub.mode", required = false) String mode,
            @RequestParam(value = "hub.verify_token", required = false) String verifyToken,
            @RequestParam(value = "hub.challenge", required = false) String challenge) {
        return verifySubscription(SocialPlatform.FACEBOOK, "WebhookFB", mode, verifyToken, challenge);
    }

    /**
     * Weryfikacja webhooka Instagram przez Meta (identyczny format jak Facebook).
     */
    @GetMapping("/instagram")
    public ResponseEntity<String> verifyInstagramWebhook(
            @RequestParam(value = "hub.mode", required = false) String mode,
            @RequestParam(value = "hub.verify_token", required = false) String verifyToken,
            @RequestParam(value = "hub.challenge", required = false) String challenge) {
        return verifySubscription(SocialPlatform.INSTAGRAM, "WebhookIG", mode, verifyToken, challenge);
    }

    /**
     * Weryfikacja webhooka WhatsApp Business.
     */
    @GetMapping("/whatsapp")
    public ResponseEntity<String> verifyWhatsAppWebhook(
            @RequestParam(value = "hub.mode", required = false) String mode,
            @RequestParam(value = "hub.verify_token", required = false) String verifyToken,
            @RequestParam(value = "hub.challenge", required = false) String challenge) {
        return verifySubscription(SocialPlatform.WHATSAPP, "WebhookWA", mode, verifyToken, challenge);
    }

    private ResponseEntity<String> verifySubscription(SocialPlatform platform, String logPrefix,
                                                      String mode, String verifyToken, String challenge) {
        // The challenge and the token are intentionally NOT logged.
        log.info("[{}] Weryfikacja webhooka: mode={}", logPrefix, mode);

        if (challenge != null && webhookAuthService.verifySubscription(platform, mode, verifyToken)) {
            log.info("[{}] Webhook zweryfikowany pomyślnie", logPrefix);
            return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body(challenge);
        }

        log.warn("[{}] Weryfikacja webhooka odrzucona", logPrefix);
        return ResponseEntity.status(403).contentType(MediaType.TEXT_PLAIN).body("Verification failed");
    }

    // =========================================================================
    // Odbiór wiadomości (POST)
    // =========================================================================

    /** Hard cap of distinct integration ids per request is enforced in {@link SocialWebhookAuthService}. */
    @FunctionalInterface
    private interface PayloadProcessor {
        /** @param allowedIds integration ids whose entries are authentic; {@code null} = validation disabled (all) */
        void process(JsonNode root, Set<String> allowedIds);
    }

    /**
     * Odbiera zdarzenia z Facebook Messenger webhook.
     *
     * <p>Payload format:
     * <pre>{@code
     * {
     *   "object": "page",
     *   "entry": [{
     *     "id": "PAGE_ID",
     *     "messaging": [{
     *       "sender": {"id": "USER_ID"},
     *       "message": {"mid": "MSG_ID", "text": "Hello"}
     *     }]
     *   }]
     * }
     * }</pre>
     *
     * <p>Po poprawnym podpisie webhook ZAWSZE zwraca 200 – błędy parsowania są logowane bez przerywania.
     */
    @PostMapping("/facebook")
    public ResponseEntity<Void> handleFacebookWebhook(
            @RequestBody byte[] rawBody,
            @RequestHeader(value = MetaSignatureVerifier.HEADER_NAME, required = false) String signature) {
        return handlePost(SocialPlatform.FACEBOOK, "WebhookFB", rawBody, signature, this::processFacebook);
    }

    /**
     * Odbiera zdarzenia z Instagram Direct webhook (analogiczny format do Facebook).
     */
    @PostMapping("/instagram")
    public ResponseEntity<Void> handleInstagramWebhook(
            @RequestBody byte[] rawBody,
            @RequestHeader(value = MetaSignatureVerifier.HEADER_NAME, required = false) String signature) {
        return handlePost(SocialPlatform.INSTAGRAM, "WebhookIG", rawBody, signature, this::processInstagram);
    }

    /**
     * Odbiera zdarzenia z WhatsApp Business API webhook.
     *
     * <p>Payload format:
     * <pre>{@code
     * {
     *   "object": "whatsapp_business_account",
     *   "entry": [{
     *     "changes": [{
     *       "value": {
     *         "metadata": {"phone_number_id": "PHONE_ID"},
     *         "messages": [{
     *           "from": "PHONE", "id": "MSG_ID",
     *           "text": {"body": "Hello"}, "type": "text"
     *         }]
     *       }
     *     }]
     *   }]
     * }
     * }</pre>
     */
    @PostMapping("/whatsapp")
    public ResponseEntity<Void> handleWhatsAppWebhook(
            @RequestBody byte[] rawBody,
            @RequestHeader(value = MetaSignatureVerifier.HEADER_NAME, required = false) String signature) {
        return handlePost(SocialPlatform.WHATSAPP, "WebhookWA", rawBody, signature, this::processWhatsApp);
    }

    // =========================================================================
    // Uwierzytelnianie POST (BE-299)
    // =========================================================================

    /**
     * Common POST flow. With validation enabled, in this order (cheapest first, nothing touches the DB
     * until the cheap checks pass): body size cap (413), header format (403), single JSON parse (403 when
     * malformed), id extraction, authentication ({@link SocialWebhookAuthService#authenticatePost}, 403 when
     * no entry verifies). Only entries of authentic integrations are then processed.
     * With validation disabled (dev only) the old behaviour applies: always 200.
     */
    private ResponseEntity<Void> handlePost(SocialPlatform platform, String tag, byte[] rawBody,
                                            String signature, PayloadProcessor processor) {
        JsonNode root;
        Set<String> allowedIds;

        if (webhookAuthService.isValidationEnabled()) {
            if (rawBody.length > webhookAuthService.maxBodyBytes()) {
                log.warn("[{}] Rejected: body of {} bytes exceeds the limit of {} bytes",
                        tag, rawBody.length, webhookAuthService.maxBodyBytes());
                return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).build();
            }
            if (!MetaSignatureVerifier.hasValidFormat(signature)) {
                log.warn("[{}] Rejected: missing or malformed {} header", tag, MetaSignatureVerifier.HEADER_NAME);
                return ResponseEntity.status(403).build();
            }
            try {
                root = objectMapper.readTree(rawBody);
            } catch (Exception e) {
                log.warn("[{}] Rejected: body is not parseable JSON", tag);
                return ResponseEntity.status(403).build();
            }
            allowedIds = webhookAuthService.authenticatePost(
                    platform, rawBody, signature, extractIntegrationIds(platform, root));
            if (allowedIds.isEmpty()) {
                return ResponseEntity.status(403).build();
            }
        } else {
            allowedIds = null;
            try {
                root = objectMapper.readTree(rawBody);
            } catch (Exception e) {
                log.error("[{}] Błąd parsowania payload: {}", tag, e.getMessage());
                return ResponseEntity.ok().build();
            }
        }

        if (log.isDebugEnabled()) {
            log.debug("[{}] Odebrany payload: {}", tag, new String(rawBody, StandardCharsets.UTF_8));
        }
        try {
            processor.process(root, allowedIds);
        } catch (Exception e) {
            // Defensywne parsowanie – błąd NIE zwraca 5xx (platformy retryują)
            log.error("[{}] Błąd parsowania payload: {}", tag, e.getMessage(), e);
        }
        return ResponseEntity.ok().build();
    }

    private void processFacebook(JsonNode root, Set<String> allowedIds) {
        // Walidacja – upewnij się że to zdarzenie od strony Facebook
        if (!"page".equals(root.path("object").asString())) {
            log.warn("[WebhookFB] Nieoczekiwany object type: {}",
                    MetaSignatureVerifier.sanitizeForLog(root.path("object").asString()));
            return;
        }
        JsonNode entries = root.path("entry");
        if (!entries.isArray() || entries.isEmpty()) {
            log.debug("[WebhookFB] Brak wpisów w payload – ignoruję");
            return;
        }
        for (JsonNode entry : entries) {
            String pageId = entry.path("id").asString();
            if (allowedIds != null && !allowedIds.contains(pageId)) {
                continue; // not authenticated (reason already logged by the auth service)
            }
            JsonNode messagingList = entry.path("messaging");
            if (!messagingList.isArray() || messagingList.isEmpty()) {
                log.debug("[WebhookFB] Wpis bez messaging: pageId={}", pageId);
                continue;
            }
            for (JsonNode messagingEvent : messagingList) {
                parseFacebookEvent(pageId, messagingEvent);
            }
        }
    }

    private void processInstagram(JsonNode root, Set<String> allowedIds) {
        // Instagram używa object="instagram"
        JsonNode entries = root.path("entry");
        if (!entries.isArray() || entries.isEmpty()) {
            log.debug("[WebhookIG] Brak wpisów w payload – ignoruję");
            return;
        }
        for (JsonNode entry : entries) {
            String pageId = entry.path("id").asString();
            if (allowedIds != null && !allowedIds.contains(pageId)) {
                continue;
            }
            JsonNode messagingList = entry.path("messaging");
            if (!messagingList.isArray() || messagingList.isEmpty()) {
                continue;
            }
            for (JsonNode messagingEvent : messagingList) {
                parseInstagramEvent(pageId, messagingEvent);
            }
        }
    }

    private void processWhatsApp(JsonNode root, Set<String> allowedIds) {
        if (!"whatsapp_business_account".equals(root.path("object").asString())) {
            log.warn("[WebhookWA] Nieoczekiwany object type: {}",
                    MetaSignatureVerifier.sanitizeForLog(root.path("object").asString()));
            return;
        }
        JsonNode entries = root.path("entry");
        if (!entries.isArray() || entries.isEmpty()) {
            log.debug("[WebhookWA] Brak wpisów w payload – ignoruję");
            return;
        }
        for (JsonNode entry : entries) {
            JsonNode changes = entry.path("changes");
            if (!changes.isArray()) continue;
            for (JsonNode change : changes) {
                String phoneNumberId = change.path("value").path("metadata").path("phone_number_id").asString("");
                if (allowedIds != null && !allowedIds.contains(phoneNumberId)) {
                    continue;
                }
                parseWhatsAppChange(change);
            }
        }
    }

    /**
     * Ids that map to {@code social_integration.page_id}: Facebook/Instagram {@code entry[].id}
     * (page / IG business account id), WhatsApp {@code entry[].changes[].value.metadata.phone_number_id}
     * (NOT {@code entry[].id}, which is the WABA id - the stored page_id is the phone number id).
     * Entries without an id contribute an empty string, which never resolves. The values are
     * UNVERIFIED input - never log them without {@link MetaSignatureVerifier#sanitizeForLog}.
     */
    static Set<String> extractIntegrationIds(SocialPlatform platform, JsonNode root) {
        Set<String> ids = new LinkedHashSet<>();
        JsonNode entries = root.path("entry");
        if (!entries.isArray()) {
            return ids;
        }
        for (JsonNode entry : entries) {
            if (platform == SocialPlatform.WHATSAPP) {
                JsonNode changes = entry.path("changes");
                if (!changes.isArray() || changes.isEmpty()) {
                    ids.add("");
                    continue;
                }
                for (JsonNode change : changes) {
                    ids.add(change.path("value").path("metadata").path("phone_number_id").asString(""));
                }
            } else {
                ids.add(entry.path("id").asString(""));
            }
        }
        return ids;
    }

    // =========================================================================
    // Metody parsowania (defensywne – każda otoczona try-catch)
    // =========================================================================

    /**
     * Parsuje zdarzenie messaging z payloadu Facebook.
     *
     * <p><strong>BE-132 (EPIC-30) – źródło {@code sentAt}:</strong> Messenger Platform (Meta Graph
     * API) umieszcza w KAŻDYM elemencie {@code entry[].messaging[]} pole {@code timestamp} – czas
     * zdarzenia w Unix epoch MILISEKUNDACH (w odróżnieniu od WhatsApp Cloud API, gdzie
     * {@code messages[].timestamp} jest w SEKUNDACH – patrz {@link #parseWhatsAppMessage}), SIBLING
     * węzła {@code message}, nie pole wewnątrz niego. Jest to ten sam, ustalony w chwili powstania
     * zdarzenia czas, który Meta wysyła PONOWNIE przy redelivery tego samego {@code mid} – więc
     * ekstrakcja go tutaj (zamiast {@code Instant.now()} w chwili przetworzenia webhooka) czyni
     * {@code sentAt} deterministycznym, naprawiając ostrzeżenie z migracji V100 (DB-065): unikalność
     * złożona {@code (tenant_id, external_message_id, sent_at)} wymagana na tabeli partycjonowanej
     * łapie teraz redelivery Facebooka tak samo, jak już łapała WhatsApp. Fallback na
     * {@code Instant.now()} TYLKO gdy pole jest nieobecne/nieprawidłowe (≤ 0) – udokumentowane
     * ograniczenie: taki przypadek (nietypowy, nie zaobserwowany w standardowym payloadzie Meta)
     * nadal nie jest chroniony przez unikalność złożoną, jedyną obroną pozostaje dedup aplikacyjny.
     */
    private void parseFacebookEvent(String pageId, JsonNode messagingEvent) {
        try {
            String senderExternalId = messagingEvent.path("sender").path("id").asString();
            JsonNode messageNode = messagingEvent.path("message");

            if (messageNode.isMissingNode()) {
                log.debug("[WebhookFB] Zdarzenie bez message (np. delivery/read receipt) – pomijam");
                return;
            }

            String externalMessageId = messageNode.path("mid").asString();
            String text = messageNode.path("text").asString(null);

            if (externalMessageId.isBlank()) {
                log.warn("[WebhookFB] Brak mid w zdarzeniu – pomijam");
                return;
            }

            Instant sentAt = extractMetaEventTimestamp(messagingEvent, "WebhookFB");

            IncomingSocialMessage incoming = new IncomingSocialMessage(
                    SocialPlatform.FACEBOOK,
                    pageId,
                    senderExternalId,
                    externalMessageId,
                    text,
                    null, // załączniki – uproszczenie dla stubu
                    sentAt
            );

            socialMessagePublisher.publish(incoming);

        } catch (Exception e) {
            log.error("[WebhookFB] Błąd parsowania zdarzenia messaging: {}", e.getMessage(), e);
        }
    }

    /**
     * Parsuje zdarzenie messaging z payloadu Instagram (analogiczny format do Facebook).
     *
     * <p><strong>BE-132:</strong> Instagram Messaging API jest zbudowane na tej samej infrastrukturze
     * webhooków co Messenger Platform – identyczne pole {@code entry[].messaging[].timestamp}
     * (Unix epoch milisekund). Patrz pełne uzasadnienie w {@link #parseFacebookEvent}.
     */
    private void parseInstagramEvent(String pageId, JsonNode messagingEvent) {
        try {
            String senderExternalId = messagingEvent.path("sender").path("id").asString();
            JsonNode messageNode = messagingEvent.path("message");

            if (messageNode.isMissingNode()) {
                log.debug("[WebhookIG] Zdarzenie bez message – pomijam");
                return;
            }

            String externalMessageId = messageNode.path("mid").asString();
            String text = messageNode.path("text").asString(null);

            if (externalMessageId.isBlank()) {
                log.warn("[WebhookIG] Brak mid w zdarzeniu – pomijam");
                return;
            }

            Instant sentAt = extractMetaEventTimestamp(messagingEvent, "WebhookIG");

            IncomingSocialMessage incoming = new IncomingSocialMessage(
                    SocialPlatform.INSTAGRAM,
                    pageId,
                    senderExternalId,
                    externalMessageId,
                    text,
                    null,
                    sentAt
            );

            socialMessagePublisher.publish(incoming);

        } catch (Exception e) {
            log.error("[WebhookIG] Błąd parsowania zdarzenia messaging: {}", e.getMessage(), e);
        }
    }

    /**
     * Wyciąga deterministyczny czas zdarzenia z pola {@code timestamp} węzła {@code messaging[]}
     * payloadu Meta Graph API (Messenger Platform / Instagram Messaging API) – Unix epoch
     * MILISEKUND (w odróżnieniu od WhatsApp Cloud API, które używa sekund – {@link #parseWhatsAppMessage}).
     * Fallback na {@code Instant.now()} tylko gdy pole nieobecne/nieprawidłowe (BE-132).
     *
     * @param messagingEvent węzeł {@code entry[].messaging[]} (zawiera {@code timestamp} jako
     *                        element SIBLING względem {@code sender}/{@code message})
     * @param logPrefix       prefiks loggera wywołującej metody (do czytelnego WARN)
     * @return deterministyczny czas zdarzenia, albo {@code Instant.now()} przy braku/nieprawidłowej wartości
     */
    private Instant extractMetaEventTimestamp(JsonNode messagingEvent, String logPrefix) {
        long timestampMillis = messagingEvent.path("timestamp").asLong(0);
        if (timestampMillis > 0) {
            return Instant.ofEpochMilli(timestampMillis);
        }
        log.warn("[{}] Brak/nieprawidłowy timestamp w zdarzeniu messaging – używam Instant.now() "
                + "(UWAGA: redelivery tego zdarzenia NIE będzie wykryte przez unikalność złożoną "
                + "(tenant_id, external_message_id, sent_at), jedyną obroną pozostaje dedup aplikacyjny)",
                logPrefix);
        return Instant.now();
    }

    /**
     * Parsuje zmianę z payloadu WhatsApp Business API.
     */
    private void parseWhatsAppChange(JsonNode change) {
        try {
            JsonNode value = change.path("value");
            String phoneNumberId = value.path("metadata").path("phone_number_id").asString();

            JsonNode messages = value.path("messages");
            if (!messages.isArray() || messages.isEmpty()) {
                log.debug("[WebhookWA] Brak messages w change (np. status update) – pomijam");
                return;
            }

            for (JsonNode msg : messages) {
                parseWhatsAppMessage(phoneNumberId, msg);
            }

        } catch (Exception e) {
            log.error("[WebhookWA] Błąd parsowania change: {}", e.getMessage(), e);
        }
    }

    /**
     * Parsuje pojedynczą wiadomość WhatsApp.
     */
    private void parseWhatsAppMessage(String phoneNumberId, JsonNode msg) {
        try {
            String from = msg.path("from").asString();
            String externalMessageId = msg.path("id").asString();
            String type = msg.path("type").asString("text");

            if (externalMessageId.isBlank()) {
                log.warn("[WebhookWA] Brak id wiadomości – pomijam");
                return;
            }

            // Wyciągnij treść w zależności od typu wiadomości
            String text = null;
            if ("text".equals(type)) {
                text = msg.path("text").path("body").asString(null);
            } else {
                log.info("[WebhookWA] Typ wiadomości '{}' – zapisuję bez treści (stub)", type);
            }

            // Timestamp z WhatsApp (Unix timestamp w sekundach)
            long timestampSec = msg.path("timestamp").asLong(0);
            Instant sentAt = timestampSec > 0
                    ? Instant.ofEpochSecond(timestampSec)
                    : Instant.now();

            IncomingSocialMessage incoming = new IncomingSocialMessage(
                    SocialPlatform.WHATSAPP,
                    phoneNumberId,
                    from,
                    externalMessageId,
                    text,
                    null,
                    sentAt
            );

            socialMessagePublisher.publish(incoming);

        } catch (Exception e) {
            log.error("[WebhookWA] Błąd parsowania wiadomości WhatsApp: {}", e.getMessage(), e);
        }
    }
}
