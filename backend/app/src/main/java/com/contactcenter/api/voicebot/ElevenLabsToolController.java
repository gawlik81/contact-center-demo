package com.contactcenter.api.voicebot;

import com.contactcenter.domain.voicebot.elevenlabs.ConditionalOnElevenLabsPocBridge;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService;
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
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * LEGACY webhook tool called by the ElevenLabs agent (BE-306): one global secret, no tenant in the address. Public path
 * ({@code /api/webhooks/**}) authenticated by a shared secret header, which is checked before the body is read. Neither
 * the secret nor the body (it carries the session token) is ever logged.
 *
 * <p>Superseded by {@link ElevenLabsTenantToolController} (BE-325); kept until BE-333 for the local PoC.
 */
@Slf4j
@RestController
@RequestMapping("/api/webhooks/elevenlabs/tools")
@ConditionalOnElevenLabsPocBridge
@Tag(name = "ElevenLabs tools", description = "Webhook tools of the ElevenLabs voicebot PoC (legacy, global secret)")
public class ElevenLabsToolController {

    public static final String SECRET_HEADER = "X-CC-Tool-Secret";
    static final int MAX_BODY_BYTES = ElevenLabsToolRequestHandler.MAX_BODY_BYTES;

    private final ElevenLabsToolRequestHandler handler;
    private final byte[] secretDigest;

    ElevenLabsToolController(ElevenLabsPocProperties properties,
                             ElevenLabsEscalationService escalationService,
                             ObjectMapper objectMapper) {
        this.handler = new ElevenLabsToolRequestHandler(escalationService, objectMapper);
        // an unset secret rejects every request (the PoC is then inactive; no NPE, no startup failure)
        this.secretDigest = properties.getToolSecret() == null || properties.getToolSecret().isBlank()
                ? new byte[0] : sha256(properties.getToolSecret().strip());
    }

    @PostMapping("/escalate")
    @Operation(summary = "Move the caller from the bot to the human agent queue (legacy global secret)")
    public ResponseEntity<ElevenLabsToolRequestHandler.ToolResponse> escalate(HttpServletRequest request)
            throws IOException {
        String presented = request.getHeader(SECRET_HEADER);
        // Digests, so the comparison takes the same time whatever the length of the presented value.
        if (presented == null || !MessageDigest.isEqual(secretDigest, sha256(presented))) {
            log.warn("[ElevenLabs] escalate rejected: missing or wrong tool secret");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return handler.handle(request, null);
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
