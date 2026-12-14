package com.contactcenter.api.voicebot;

import com.contactcenter.domain.voicebot.elevenlabs.ConditionalOnElevenLabsPocBridge;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsPostCallService;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsWebhookSignature;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/**
 * Post-call webhook of ElevenLabs (BE-307). Public path ({@code /api/webhooks/**}) authenticated by the HMAC
 * signature over the raw body, checked before anything is parsed. A request whose header alone rules it out is
 * rejected without reading the body. The body is never logged.
 */
@Slf4j
@RestController
@ConditionalOnElevenLabsPocBridge
@Tag(name = "ElevenLabs post-call", description = "Post-call webhook of the ElevenLabs voicebot PoC")
public class ElevenLabsPostCallController {

    public static final String PATH = "/api/webhooks/elevenlabs/post-call";
    public static final String SIGNATURE_HEADER = "ElevenLabs-Signature";
    /** Keep equal to client_max_body_size of the ElevenLabs location in nginx. */
    static final int MAX_BODY_BYTES = 2 * 1024 * 1024;

    private final ElevenLabsWebhookSignature signature;
    private final ElevenLabsPostCallService postCallService;

    ElevenLabsPostCallController(ElevenLabsWebhookSignature signature, ElevenLabsPostCallService postCallService) {
        this.signature = signature;
        this.postCallService = postCallService;
    }

    @PostMapping(PATH)
    @Operation(summary = "Store the transcript of a finished bot conversation")
    public ResponseEntity<Void> postCall(HttpServletRequest request) throws IOException {
        if (!signature.isConfigured()) {
            // 503, not 401: ElevenLabs redelivers it (if retries are on) once the secret is in place.
            log.warn("[ElevenLabs] post-call rejected: ELEVENLABS_WEBHOOK_SECRET is not set");
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        String header = request.getHeader(SIGNATURE_HEADER);
        if (!signature.hasAcceptableHeader(header)) {
            return unauthorized();
        }
        // One byte above the limit is enough to know; the declared length is not trusted.
        byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            log.warn("[ElevenLabs] post-call rejected: body above {} bytes", MAX_BODY_BYTES);
            return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).build();
        }
        if (!signature.isValid(header, body)) {
            return unauthorized();
        }
        try {
            postCallService.process(body);
        } catch (Exception e) {
            // Class name only: SQL errors may quote the transcript.
            log.error("[ElevenLabs] post-call not stored: error={}", e.getClass().getSimpleName());
            return ResponseEntity.internalServerError().build();
        }
        return ResponseEntity.ok().build();
    }

    private static ResponseEntity<Void> unauthorized() {
        log.warn("[ElevenLabs] post-call rejected: missing, expired or wrong signature");
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
    }
}
