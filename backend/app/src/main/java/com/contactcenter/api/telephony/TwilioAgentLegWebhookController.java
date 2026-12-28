package com.contactcenter.api.telephony;

import com.contactcenter.api.telephony.TwilioWebhookSignatureVerifier.SignedBy;
import com.contactcenter.domain.telephony.TwilioTelephonyAdapter;
import com.contactcenter.domain.telephony.ringfirst.AgentLegCallback;
import com.contactcenter.domain.telephony.ringfirst.RingFirstMetrics;
import com.contactcenter.domain.telephony.ringfirst.RingFirstService;
import com.contactcenter.security.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Status callbacks of the agent legs created for ring-first (BE-356, ADR-17).
 *
 * <p>Public (no JWT) like the rest of {@code /api/telephony/webhook/**} (the prefix is already in
 * {@code SecurityConfig} and {@code PublicPathsConfig.PUBLIC_PREFIXES}, so no new public path): the request is
 * authenticated by {@link TwilioWebhookSignatureVerifier} (HMAC over the full URL including the query string, so the
 * {@code tenantId} and {@code attemptId} in the URL are covered); a bad signature is 403. The tenant of the URL must be
 * the tenant of the attempt (the service answers FORBIDDEN otherwise).
 *
 * <p>{@link TenantContext} is set to the tenant of the URL for the time of the call and ALWAYS cleared in
 * {@code finally} (the callback thread is a pooled HTTP thread; services behind it need the context for RLS).
 *
 * <p>Answers 204 for a processed, repeated, late or unknown callback (no-ops, the provider must not retry), 403 for a
 * bad signature / foreign attempt, 400 for a malformed request, and 500 when the service FAILS on a state-changing
 * status (in-progress, completed, no-answer, busy, canceled, failed) so that the provider can retry (progress-only
 * statuses still answer 204 on failure).
 *
 * <p>Signature note: {@code SignedBy.TENANT} (the tenant's own token) is deliberately treated like {@code GLOBAL}: the
 * service rejects an attempt of another tenant (FORBIDDEN), so a tenant with its own token can forge callbacks only
 * for its own attempts.
 *
 * <p>BE-357: whether the provider retries a status callback after a 5xx is NOT verified, so a failed callback is an
 * ALARM (counter {@code ringfirst.callback.failed} + ERROR log), never a guarantee: the attempt is settled by the
 * reconciliation of {@code ContactAssignmentMonitor} ({@code RingFirstService#reconcileExpiredLeg}).
 */
@Slf4j
@RestController
@RequestMapping("/api/telephony/webhook/twilio/agent-leg")
@ConditionalOnBean(TwilioTelephonyAdapter.class)
@Tag(name = "Twilio Webhook", description = "Webhook do odbioru zdarzeń połączeń od Twilio Programmable Voice")
public class TwilioAgentLegWebhookController {

    private static final Pattern CALL_SID = Pattern.compile("CA[0-9a-fA-F]{32}");

    private final RingFirstService ringFirst;
    private final TwilioWebhookSignatureVerifier signatureVerifier;
    private final RingFirstMetrics metrics;

    public TwilioAgentLegWebhookController(RingFirstService ringFirst,
                                           TwilioWebhookSignatureVerifier signatureVerifier,
                                           RingFirstMetrics metrics) {
        this.ringFirst = ringFirst;
        this.signatureVerifier = signatureVerifier;
        this.metrics = metrics;
    }

    @PostMapping(consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    @Operation(
        summary = "Odbierz zdarzenie statusu nogi agenta (ring-first)",
        description = "Publiczny endpoint StatusCallback nogi agenta mobilnego. Podpis X-Twilio-Signature jest "
            + "wymagany; tenantId i attemptId pochodzą z (podpisanego) URL. Powtórzony lub spóźniony callback nie "
            + "zmienia stanu.",
        responses = {
            @ApiResponse(responseCode = "204", description = "Zdarzenie przetworzone lub zignorowane"),
            @ApiResponse(responseCode = "400", description = "Brakujące lub nieprawidłowe parametry"),
            @ApiResponse(responseCode = "403", description = "Zły podpis lub próba innego tenanta"),
            @ApiResponse(responseCode = "500", description = "Błąd przy statusie zmieniającym stan - do ponowienia")
        })
    public ResponseEntity<Void> handleAgentLegStatus(
        HttpServletRequest httpRequest,
        @RequestParam(value = "CallSid", required = false) String callSid,
        @RequestParam(value = "CallStatus", required = false) String callStatus,
        @RequestParam(value = "SequenceNumber", required = false) String sequenceNumber,
        @RequestParam(value = "SipResponseCode", required = false) String sipResponseCode,
        @RequestParam(value = "tenantId", required = false) String tenantIdParam,
        @RequestParam(value = "attemptId", required = false) String attemptIdParam) {
        if (signatureVerifier.verify(httpRequest) == SignedBy.NONE) {
            return ResponseEntity.status(403).build();
        }
        UUID tenantId = parseUuid(tenantIdParam);
        UUID attemptId = parseUuid(attemptIdParam);
        Long sequence = parseLong(sequenceNumber);
        Integer sipCode = sipCodeOrNull(sipResponseCode);
        if (tenantId == null || attemptId == null || !StringUtils.hasText(callStatus)
            || !StringUtils.hasText(callSid)) {
            log.warn("[AgentLegWebhook] Odrzucono żądanie - brak lub błędne parametry");
            return ResponseEntity.badRequest().build();
        }
        if (!CALL_SID.matcher(callSid).matches()) {
            log.warn("[AgentLegWebhook] Odrzucam żądanie z nieprawidłowym CallSid");
            return ResponseEntity.status(403).build();
        }
        RingFirstService.CallbackResult result;
        try {
            TenantContext.setTenantId(tenantId);
            result = ringFirst.onAgentLegStatus(
                new AgentLegCallback(tenantId, attemptId, callSid, callStatus, sequence, sipCode));
        } catch (Exception e) {
            log.error("[AgentLegWebhook] Błąd przetwarzania statusu nogi agenta: attemptId={}, status={}, error={}",
                attemptId, callStatus, e.getMessage(), e);
            // S2: a lost state-changing callback (in-progress above all) means an answered call nobody recorded, so
            // those answer 5xx and the provider may retry (it retries on connection errors / 5xx, at most once). The
            // transitions are idempotent, so a retry is safe. Progress-only statuses (initiated, ringing) are not worth it.
            boolean stateChanging = isStateChanging(callStatus);
            metrics.callbackFailed(stateChanging ? "state-changing" : "progress");
            if (stateChanging) {
                log.error("[AgentLegWebhook][ALARM] Callback zmieniający stan nie został zastosowany; ponowienie przez "
                    + "dostawcę nie jest gwarantowane - próbę rozstrzygnie rekoncyliacja monitora: attemptId={}",
                    attemptId);
                return ResponseEntity.status(500).build();
            }
            return ResponseEntity.noContent().build();
        } finally {
            TenantContext.clear();
        }
        if (result == RingFirstService.CallbackResult.FORBIDDEN) {
            return ResponseEntity.status(403).build();
        }
        return ResponseEntity.noContent().build();
    }

    /** Statuses that move the attempt (answer or end); losing one has lasting consequences. */
    private static boolean isStateChanging(String callStatus) {
        return switch (callStatus.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "in-progress", "completed", "no-answer", "busy", "canceled", "failed" -> true;
            default -> false;
        };
    }

    private static UUID parseUuid(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Long parseLong(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer sipCodeOrNull(String value) {
        Long parsed = parseLong(value);
        return parsed == null || parsed < 0 || parsed > 999 ? null : parsed.intValue();
    }
}
