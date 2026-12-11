package com.contactcenter.api.voicebot;

import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsHandoffContext;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Everything the {@code escalate} routes do AFTER the caller has been authenticated: bounded body read, parsing and the
 * answer for the agent's LLM. Shared by the legacy route and the per-tenant one (BE-325); authentication is the
 * business of each controller. Neither the body (it carries the session token) nor any secret is logged.
 */
@Slf4j
class ElevenLabsToolRequestHandler {

    /** Comfortably above the largest legitimate request (all fields at their limits). */
    static final int MAX_BODY_BYTES = 32 * 1024;

    /**
     * Answer read by the agent's LLM. Business failures are HTTP 200 on purpose: with ElevenLabs' default error
     * handling a webhook error response is hidden from the agent, which then could not tell the caller anything.
     */
    record ToolResponse(String status, boolean retryAllowed, String message) {}

    private static final ToolResponse TRANSFERRED = new ToolResponse("transferred", false,
            "Połączenie jest przekazywane do konsultanta. Nie mów nic więcej i nie wywołuj narzędzia ponownie.");
    private static final ToolResponse UNCONFIRMED = new ToolResponse("unconfirmed", true,
            "Przekazanie nie zostało potwierdzone. Poproś klienta jednym zdaniem o chwilę cierpliwości, a potem "
            + "wywołaj escalate ponownie. Po dwóch ponowieniach bez potwierdzenia przeproś i poproś o telefon później.");
    private static final ToolResponse IN_PROGRESS = new ToolResponse("in_progress", true,
            "Przekazanie trwa. Poproś klienta o chwilę cierpliwości. Jeśli po tym zdaniu nadal rozmawiacie, "
            + "wywołaj escalate ponownie.");
    private static final ToolResponse FAILED_RETRYABLE = new ToolResponse("failed", true,
            "Nie udało się połączyć z konsultantem. Powiedz klientowi, że próbujesz jeszcze raz, i wywołaj escalate "
            + "ponownie tylko raz. Jeśli znów się nie uda, przeproś i poproś o telefon później.");
    private static final ToolResponse FAILED = new ToolResponse("failed", false,
            "Nie można teraz połączyć z konsultantem. Przeproś klienta i poproś o telefon później. "
            + "Nie wywołuj narzędzia ponownie.");

    private final ElevenLabsEscalationService escalationService;
    private final ObjectMapper objectMapper;

    ElevenLabsToolRequestHandler(ElevenLabsEscalationService escalationService, ObjectMapper objectMapper) {
        this.escalationService = escalationService;
        this.objectMapper = objectMapper;
    }

    /**
     * @param expectedTenantId the tenant whose secret was verified (the session must belong to it); null only for the
     *                         legacy global route
     */
    ResponseEntity<ToolResponse> handle(HttpServletRequest request, UUID expectedTenantId) throws IOException {
        byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            log.warn("[ElevenLabs] escalate rejected: body above {} bytes", MAX_BODY_BYTES);
            return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).build();
        }
        JsonNode json;
        try {
            json = objectMapper.readTree(body);
        } catch (JacksonException e) {
            json = null;
        }
        String token = json == null ? null : text(json.get("session_token"));
        if (token == null || token.isBlank()) {
            log.warn("[ElevenLabs] escalate rejected: not a JSON object with session_token");
            return ResponseEntity.badRequest().build();
        }

        Set<String> structuredKeys = new HashSet<>();
        Map<String, String> collected = collectedData(json.get("collected_data"), structuredKeys);
        ElevenLabsHandoffContext context = new ElevenLabsHandoffContext(
                text(json.get("reason")), text(json.get("summary")), collected, without(collected, structuredKeys));

        ElevenLabsEscalationService.Outcome outcome = expectedTenantId == null
                ? escalationService.escalate(token, context)
                : escalationService.escalate(expectedTenantId, token, context);
        return switch (outcome) {
            case TRANSFERRED -> ResponseEntity.ok(TRANSFERRED);
            case UNCONFIRMED -> ResponseEntity.ok(UNCONFIRMED);
            case IN_PROGRESS -> ResponseEntity.ok(IN_PROGRESS);
            case FAILED_RETRYABLE -> ResponseEntity.ok(FAILED_RETRYABLE);
            case FAILED -> ResponseEntity.ok(FAILED);
            case UNKNOWN_SESSION -> ResponseEntity.notFound().build();
        };
    }

    /**
     * An LLM does not keep to the declared type: besides an object, a JSON object in a string or free text is
     * accepted (stored under {@code notatka}).
     *
     * @param structuredKeys filled with the keys whose value is an object or an array
     */
    private Map<String, String> collectedData(JsonNode node, Set<String> structuredKeys) {
        Map<String, String> data = new LinkedHashMap<>();
        if (node != null && node.isString()) {
            String value = node.stringValue();
            try {
                JsonNode parsed = objectMapper.readTree(value);
                if (parsed.isObject()) {
                    node = parsed;
                }
            } catch (JacksonException e) {
                // free text, handled below
            }
            if (node.isString() && !value.isBlank()) {
                data.put("notatka", value);
            }
        }
        if (node != null && node.isObject()) {
            node.properties().forEach(entry -> {
                data.put(entry.getKey(), text(entry.getValue()));
                if (entry.getValue().isContainer()) {
                    structuredKeys.add(entry.getKey());
                }
            });
        }
        return data;
    }

    private static Map<String, String> without(Map<String, String> data, Set<String> keys) {
        Map<String, String> result = new LinkedHashMap<>(data);
        result.keySet().removeAll(keys);
        return result;
    }

    private static String text(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        return node.isString() ? node.stringValue() : node.toString();
    }
}
