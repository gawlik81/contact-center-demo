package com.contactcenter.api.voicebot;

import com.contactcenter.api.telephony.TwilioWebhookSignatureVerifier;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsStreamEndService;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsVoicebot;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Twilio request made when the ElevenLabs stream closes and the call goes on (BE-308). Public path
 * ({@code /api/telephony/webhook/**}) authenticated by {@code X-Twilio-Signature}.
 *
 * <p>Deliberately NOT behind the platform kill switch (BE-324): calls already handed to the bot carry a
 * {@code <Redirect>} to this route and must finish after a restart with the switch on. The tenant is the signed
 * {@code ?tenantId=}; the service serves only a session of that tenant. {@code ?session=N} (BE-339) is the number of the
 * bot session of the call whose stream ended; none means a session started before BE-339.
 */
@RestController
@Tag(name = "Twilio Webhook")
public class ElevenLabsStreamEndController {

    private static final Pattern CALL_SID = Pattern.compile("CA[0-9a-fA-F]{32}");

    private final TwilioWebhookSignatureVerifier signatureVerifier;
    private final ElevenLabsStreamEndService service;

    ElevenLabsStreamEndController(TwilioWebhookSignatureVerifier signatureVerifier,
                                  ElevenLabsStreamEndService service) {
        this.signatureVerifier = signatureVerifier;
        this.service = service;
    }

    @PostMapping(value = ElevenLabsVoicebot.STREAM_END_PATH, produces = MediaType.APPLICATION_XML_VALUE)
    @Operation(summary = "TwiML for a caller whose bot stream has ended")
    public ResponseEntity<String> streamEnded(
            HttpServletRequest request,
            @RequestParam("tenantId") UUID tenantId,
            @RequestParam("CallSid") String callSid,
            @RequestParam(value = "session", defaultValue = "0") int session,
            @RequestParam(value = "attempt", defaultValue = "0") int attempt,
            @RequestParam(value = "since", defaultValue = "0") long since,
            @RequestParam(value = "retried", defaultValue = "false") boolean retried) {
        if (signatureVerifier.verify(request) == TwilioWebhookSignatureVerifier.SignedBy.NONE
                || !CALL_SID.matcher(callSid).matches()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .contentType(MediaType.APPLICATION_XML)
                    .body("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response><Reject/></Response>");
        }
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_XML)
                .body(service.twimlAfterStream(tenantId, callSid, Math.max(0, session), attempt, since, retried));
    }
}
