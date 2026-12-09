package com.contactcenter.api.voicebot;

import com.contactcenter.domain.voicebot.elevenlabs.ConditionalOnElevenLabsPocBridge;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsHandoffContext;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsPocProperties;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Webhook tools called by the ElevenLabs agent (BE-306). Public path ({@code /api/webhooks/**}) authenticated by a
 * shared secret header, which is checked before the body is read. Neither the secret nor the body (it carries the
 * session token) is ever logged.
 */
@Slf4j
@RestController
@RequestMapping("/api/webhooks/elevenlabs/tools")
@ConditionalOnElevenLabsPocBridge
@Tag(name = "ElevenLabs tools", description = "Webhook tools of the ElevenLabs voicebot PoC")
public class ElevenLabsToolController {

    public static final String SECRET_HEADER = "X-CC-Tool-Secret";
    /** Comfortably above the largest legitimate request (all fields at their limits). */
    static final int MAX_BODY_BYTES = 32 * 1024;

    /**
     * Answer read by the agent's LLM. Business failures are HTTP 200 on purpose: with ElevenLabs' default error
     * handling a webhook error response is hidden from the agent, which then could not tell the caller anything.
     */
    public record ToolResponse(String status, boolean retryAllowed, String message) {}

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
    private final byte[] secretDigest;

    ElevenLabsToolController(ElevenLabsPocProperties properties,
                             ElevenLabsEscalationService escalationService,
                             ObjectMapper objectMapper) {
        this.escalationService = escalationService;
        this.objectMapper = objectMapper;
        // an unset secret rejects every request (the PoC is then inactive; no NPE, no startup failure)
        this.secretDigest = properties.getToolSecret() == null || properties.getToolSecret().isBlank()
                ? new byte[0] : sha256(properties.getToolSecret().strip());
    }

    @PostMapping("/escalate")
    @Operation(summary = "Move the caller from the bot to the human agent queue")
    public ResponseEntity<ToolResponse> escalate(HttpServletRequest request) throws IOException {
        String presented = request.getHeader(SECRET_HEADER);
        // Digests, so the comparison takes the same time whatever the length of the presented value.
        if (presented == null || !MessageDigest.isEqual(secretDigest, sha256(presented))) {
            log.warn("[ElevenLabs] escalate rejected: missing or wrong tool secret");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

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

        ElevenLabsHandoffContext context = new ElevenLabsHandoffContext(
                text(json.get("reason")), text(json.get("summary")), collectedData(json.get("collected_data")));

        return switch (escalationService.escalate(token, context)) {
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
     */
    private Map<String, String> collectedData(JsonNode node) {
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
            node.properties().forEach(entry -> data.put(entry.getKey(), text(entry.getValue())));
        }
        return data;
    }

    private static String text(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        return node.isString() ? node.stringValue() : node.toString();
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
