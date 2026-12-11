package com.contactcenter.api.voicebot;

import com.contactcenter.domain.voicebot.VoicebotWebhookAuthenticator;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.UUID;

/**
 * Per-tenant tools of the ElevenLabs agent: {@code escalate} (BE-325) and {@code save_data} (BE-338). Public path ({@code /api/webhooks/**}),
 * authenticated by the tenant's own tool secret in {@code X-CC-Tool-Secret}.
 *
 * <p>Order (it is the security of this route): (1) the secret is verified against the tenant named in the URL (that
 * tenant is used for reading the configuration and for nothing else), (2) only then is the body read (32 KB), (3) the
 * session found by the token must belong to the same tenant. An unknown, disabled or secret-less tenant and a wrong
 * secret all get the same bare 401. No secret and no body is ever logged.
 *
 * <p>Deliberately NOT behind {@code voicebot.platform.enabled}: calls in progress finish after a restart with the
 * kill switch off (BE-324, OD-16); the switch only stops NEW calls.
 */
@RestController
@Tag(name = "ElevenLabs tools", description = "Webhook tools of the per-tenant ElevenLabs voicebot")
public class ElevenLabsTenantToolController {

    public static final String PATH = "/api/webhooks/elevenlabs/tools/{tenantId}/escalate";
    public static final String SAVE_DATA_PATH = "/api/webhooks/elevenlabs/tools/{tenantId}/save-data";
    public static final String SECRET_HEADER = ElevenLabsToolController.SECRET_HEADER;

    private final VoicebotWebhookAuthenticator authenticator;
    private final ElevenLabsToolRequestHandler handler;

    ElevenLabsTenantToolController(VoicebotWebhookAuthenticator authenticator,
                                   ElevenLabsEscalationService escalationService,
                                   ObjectMapper objectMapper) {
        this.authenticator = authenticator;
        this.handler = new ElevenLabsToolRequestHandler(escalationService, objectMapper);
    }

    @PostMapping(PATH)
    @Operation(summary = "Move the caller from the bot to the human agent queue (tenant secret)")
    public ResponseEntity<ElevenLabsToolRequestHandler.ToolResponse> escalate(
            @PathVariable("tenantId") String tenantId, HttpServletRequest request) throws IOException {
        if (!authenticator.authenticateTool(tenantId, request.getHeader(SECRET_HEADER))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        // Authenticated, so the path value is a well-formed UUID of an existing tenant.
        return handler.handle(request, UUID.fromString(tenantId));
    }

    @PostMapping(SAVE_DATA_PATH)
    @Operation(summary = "Store the data collected by the bot for the IVR that follows it (tenant secret)")
    public ResponseEntity<ElevenLabsToolRequestHandler.ToolResponse> saveData(
            @PathVariable("tenantId") String tenantId, HttpServletRequest request) throws IOException {
        if (!authenticator.authenticateTool(tenantId, request.getHeader(SECRET_HEADER), "save-data")) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return handler.handleSaveData(request, UUID.fromString(tenantId));
    }
}
