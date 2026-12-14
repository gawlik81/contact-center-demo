package com.contactcenter.api.voicebot;

import com.contactcenter.domain.voicebot.VoicebotWebhookAuthenticator;
import com.contactcenter.domain.voicebot.VoicebotWebhookAuthenticator.PostCallVerifier;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsPostCallService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.UUID;

/**
 * Per-tenant post-call webhook of ElevenLabs (BE-326). Public path ({@code /api/webhooks/**}) authenticated by the HMAC
 * signature over the raw body made with the WEBHOOK SECRET of the tenant named in the URL.
 *
 * <p>Answers: 503 only for an existing configuration whose webhook secret is not set yet; every other failure to
 * authenticate (unknown tenant, bad, old or missing signature) is the same bare 401, and a request whose header alone
 * rules it out is rejected without reading the body, and a declared Content-Length above the limit gets 413 before
 * anything else. The body is never logged. A disabled configuration still accepts
 * deliveries (calls in progress finish, OD-16); NOT behind {@code voicebot.platform.enabled} for the same reason.
 */
@Slf4j
@RestController
@Tag(name = "ElevenLabs post-call", description = "Post-call webhook of the per-tenant ElevenLabs voicebot")
public class ElevenLabsTenantPostCallController {

    public static final String PATH = "/api/webhooks/elevenlabs/post-call/{tenantId}";
    public static final String SIGNATURE_HEADER = ElevenLabsPostCallController.SIGNATURE_HEADER;
    static final int MAX_BODY_BYTES = ElevenLabsPostCallController.MAX_BODY_BYTES;

    private final VoicebotWebhookAuthenticator authenticator;
    private final ElevenLabsPostCallService postCallService;

    ElevenLabsTenantPostCallController(VoicebotWebhookAuthenticator authenticator,
                                       ElevenLabsPostCallService postCallService) {
        this.authenticator = authenticator;
        this.postCallService = postCallService;
    }

    @PostMapping(PATH)
    @Operation(summary = "Store the transcript of a finished bot conversation (tenant webhook secret)")
    public ResponseEntity<Void> postCall(@PathVariable("tenantId") String tenantId, HttpServletRequest request)
            throws IOException {
        // A declared length above the limit is answered at once, before the tenant is even looked up or a byte is read:
        // the same cheap 413 for every caller (chunked bodies have no declared length and are bounded by the read below).
        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            log.warn("[ElevenLabs] post-call rejected: declared body above {} bytes", MAX_BODY_BYTES);
            return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).build();
        }
        PostCallVerifier verifier = authenticator.postCallVerifier(tenantId);
        if (verifier.secretMissing()) {
            // 503, not 401: ElevenLabs redelivers it (if retries are on) once the secret is in place.
            log.warn("[ElevenLabs] post-call rejected: webhook secret of the tenant is not set");
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        String header = request.getHeader(SIGNATURE_HEADER);
        if (!verifier.headerAcceptable(header)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        // One byte above the limit is enough to know; the declared length is not trusted.
        byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            log.warn("[ElevenLabs] post-call rejected: body above {} bytes", MAX_BODY_BYTES);
            return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).build();
        }
        if (!verifier.verify(header, body)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        try {
            // Verified, so the path value is a well-formed UUID of an existing tenant.
            postCallService.process(UUID.fromString(tenantId), body);
        } catch (Exception e) {
            // Class name only: SQL errors may quote the transcript.
            log.error("[ElevenLabs] post-call not stored: error={}", e.getClass().getSimpleName());
            return ResponseEntity.internalServerError().build();
        }
        return ResponseEntity.ok().build();
    }
}
