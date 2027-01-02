package com.contactcenter.api.telephony;

import com.contactcenter.domain.telephony.ringfirst.AgentLeg;
import com.contactcenter.domain.telephony.ringfirst.AgentLegStatus;
import com.contactcenter.domain.telephony.ringfirst.RingFirstService;
import com.contactcenter.api.contact.dto.ContactResponse;
import com.contactcenter.api.telephony.dto.AnswerCallResponse;
import com.contactcenter.api.telephony.dto.OutboundCallRequest;
import com.contactcenter.api.telephony.dto.OutboundCallResponse;
import com.contactcenter.api.telephony.dto.TransferCallRequest;
import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactAccessPolicy;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.exception.BusinessValidationException;
import com.contactcenter.domain.exception.InvalidOperationException;
import com.contactcenter.domain.idempotency.IdempotencyScope;
import com.contactcenter.domain.idempotency.IdempotencyService;
import com.contactcenter.domain.idempotency.RequestFingerprint;
import com.contactcenter.domain.telephony.outbound.OutboundCallService;
import com.contactcenter.domain.tenant.TenantTwilioConfigService;
import com.contactcenter.domain.telephony.AgentAnswerClaims;
import com.contactcenter.domain.telephony.CallAccessGuard;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.infrastructure.config.TwilioProperties;
import com.contactcenter.security.PhoneMasking;
import com.contactcenter.security.TenantContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import com.contactcenter.domain.exception.ResourceNotFoundException;
import com.contactcenter.domain.exception.ConflictException;
import org.springframework.security.access.AccessDeniedException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Agent-facing telephony actions – answer, hold, mute, transfer.
 *
 * <p>All endpoints require a valid JWT with role AGENT (or SUPERVISOR/ADMIN).
 * They are NOT public – unlike webhook endpoints they go through TenantFilter
 * and TenantContext is populated before the handler is invoked.
 *
 * <p>Key endpoint: {@code POST /api/telephony/calls/{callId}/answer}
 * This replaces the previously used {@code POST /api/dev/telephony/simulate action=ANSWER}
 * which is only available when {@code telephony.provider=mock}. The new endpoint works
 * with any active {@link TelephonyAdapter} implementation (Mock or Twilio).
 *
 * <p>Side effect of answer: the contact record ({@code agent_id = null}) is updated
 * with the answering agent's UUID and status is changed to ACTIVE.
 * This ensures {@code ContactService.setDisposition} can validate agent ownership.
 */
@Slf4j
@Validated
@RestController
@RequestMapping("/api/telephony/calls")
@RequiredArgsConstructor
@SecurityRequirement(name = "Bearer Authentication")
@Tag(name = "Agent Call Actions",
        description = "Agent-facing telephony actions (answer, hangup, hold, mute, transfer). " +
                "Works with any active telephony provider (Mock or Twilio).")
public class AgentCallController {

    private final TelephonyAdapter telephonyAdapter;
    private final ContactService contactService;
    private final TenantTwilioConfigService tenantTwilioConfigService;
    private final TwilioProperties twilioProperties;
    private final CallAccessGuard callAccessGuard;
    private final OutboundCallService outboundCallService;
    private final IdempotencyService idempotencyService;
    private final AgentAnswerClaims answerClaims;
    private final RingFirstService ringFirst;

    static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    /** BE-471: client's id of one call's answer, the same on every retry. */
    public static final String ANSWER_ATTEMPT_ID_HEADER = "X-Answer-Attempt-Id";
    private static final String UUID_REGEX =
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";
    static final String IDEMPOTENT_REPLAYED_HEADER = "Idempotent-Replayed";
    private static final String OPERATION_CALL_OUTBOUND = "CALL_OUTBOUND";

    // =========================================================================
    // Initiate outbound call (ad hoc – without campaign)
    // =========================================================================

    /**
     * Agent initiates an outbound call to an arbitrary phone number.
     *
     * <p>The call is ad hoc – not linked to any campaign or scheduled callback.
     * The contact (direction=OUTBOUND) is created under the agent's exclusivity gate, see {@code OutboundCallService}.
     *
     * <p>Resolves the "from" number in the following priority:
     * <ol>
     *   <li>Per-tenant {@code TenantTwilioConfig.phoneNumber}</li>
     *   <li>Global {@code TwilioProperties.phoneNumber} (fallback)</li>
     *   <li>Empty string (mock / dev environment)</li>
     * </ol>
     *
     * @param request body containing {@code phoneNumber} (E.164) and optional {@code customerId}
     * @return {@link OutboundCallResponse} with {@code contactId} and {@code callId}
     */
    @PostMapping("/outbound")
    @PreAuthorize("hasAnyRole('AGENT', 'SUPERVISOR', 'ADMIN')")
    @Operation(
            summary = "Initiate an outbound call (ad hoc)",
            description = """
                    Agent initiates an outbound call to the given phone number.
                    The call is not tied to any campaign or scheduled callback.
                    A MOBILE agent's phone is rung in parallel (intent=outbound).
                    Optional header Idempotency-Key (1-255 printable ASCII): repeating the same request returns the
                    first result without a second call (response header Idempotent-Replayed: true).

                    The response contains:
                    - contactId: UUID of the newly created contact record in the database.
                    - callId: telephony session identifier (Twilio CallSid or mock UUID).
                    """,
            responses = {
                    @ApiResponse(responseCode = "200", description = "Call initiated, contactId and callId returned"),
                    @ApiResponse(responseCode = "400", description = "Invalid phone number format (not E.164)"),
                    @ApiResponse(responseCode = "401", description = "Missing or invalid JWT token"),
                    @ApiResponse(responseCode = "403", description = "Insufficient role"),
                    @ApiResponse(responseCode = "404", description = "customerId unknown in the tenant"),
                    @ApiResponse(responseCode = "409", description = "error=AGENT_BUSY / AGENT_LEG_FAILED, code=NO_DIAL_TARGET, "
                            + "or an Idempotency-Key conflict"),
                    @ApiResponse(responseCode = "503", description = "AGENT_LOCK_TIMEOUT, retry"),
                    @ApiResponse(responseCode = "500", description = "Telephony adapter error"),
                    @ApiResponse(responseCode = "502", description = "Twilio did not answer (code CALL_OUTCOME_UNKNOWN): the call may exist, do not redial blindly")
            }
    )
    public ResponseEntity<OutboundCallResponse> initiateOutboundCall(
            @RequestHeader(value = IDEMPOTENCY_KEY_HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody OutboundCallRequest request
    ) {
        UUID tenantId = TenantContext.getTenantId();
        UUID agentId  = TenantContext.getUserId();

        if (idempotencyKey == null) {
            return ResponseEntity.ok(placeOutbound(tenantId, agentId, request));
        }

        IdempotencyService.Outcome<OutboundCallResponse> outcome = idempotencyService.execute(
                idempotencyScope(tenantId, agentId, idempotencyKey, request),
                () -> placeOutbound(tenantId, agentId, request),
                placed -> Map.of("contactId", placed.contactId().toString(), "callId", placed.callId()),
                ref -> Optional.of(new OutboundCallResponse(UUID.fromString(ref.get("contactId")), ref.get("callId"))),
                OutboundCallService::certainlyNoCall);

        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (outcome.replayed()) {
            response.header(IDEMPOTENT_REPLAYED_HEADER, "true");
        }
        return response.body(outcome.value());
    }

    private OutboundCallResponse placeOutbound(UUID tenantId, UUID agentId, OutboundCallRequest request) {
        String resolvedFromNumber = resolveFromNumber(tenantId);

        log.info("[AgentCallController] OUTBOUND: to={}, agentId={}, tenant={}, from={}",
                PhoneMasking.mask(request.phoneNumber()), agentId, tenantId, PhoneMasking.mask(resolvedFromNumber));

        CallSession session = outboundCallService.placeAdHocCall(
                tenantId, agentId, resolvedFromNumber, request.phoneNumber(), request.customerId());

        log.info("[AgentCallController] Połączenie wychodzące zainicjowane: callId={}, contactId={}, agentId={}",
                session.getCallId(), session.getContactId(), agentId);

        return new OutboundCallResponse(session.getContactId(), session.getCallId());
    }

    private IdempotencyScope idempotencyScope(UUID tenantId, UUID agentId, String key, OutboundCallRequest request) {
        try {
            return new IdempotencyScope(tenantId, agentId, OPERATION_CALL_OUTBOUND, key,
                    RequestFingerprint.of("call-outbound/1")
                            .add(request.phoneNumber()).add(request.customerId()).hex());
        } catch (IllegalArgumentException e) {
            throw new BusinessValidationException("Nagłówek Idempotency-Key musi mieć od 1 do "
                    + IdempotencyScope.MAX_KEY_LENGTH + " drukowalnych znaków ASCII bez spacji");
        }
    }

    // =========================================================================
    // Answer call
    // =========================================================================

    /**
     * Agent answers an inbound call.
     *
     * <p>Two things happen in this call:
     * <ol>
     *   <li>The telephony adapter transitions the call session to ACTIVE
     *       (for Twilio this updates the local session state and publishes CALL_ANSWERED;
     *       for Mock it does the same inside MockTelephonyAdapter).</li>
     *   <li>The contact record in the DB has its {@code agent_id} set to the calling agent,
     *       {@code assigned_at} set to now, and {@code status} changed to ACTIVE.
     *       This is necessary because inbound Twilio calls create the contact with
     *       {@code agent_id = null} (the webhook fires before the agent answers).</li>
     * </ol>
     *
     * <p>Returns the updated contact so the frontend can refresh the contact tab.
     *
     * @param callId    Twilio Call SID (e.g. CA8de745...) or mock callId
     * @param attemptId BE-471: optional UUID; the one of the first confirmed answer is kept and returned
     * @return updated contact DTO with {@code answeredByAttemptId}
     */
    @PostMapping("/{callId}/answer")
    @PreAuthorize("hasAnyRole('AGENT', 'SUPERVISOR', 'ADMIN')")
    @Operation(
            summary = "Answer an inbound call",
            description = """
                    Agent answers an inbound call identified by callId (Twilio SID or mock UUID).

                    Side effects:
                    - Telephony session status transitions to ACTIVE.
                    - Contact record agent_id and assigned_at are updated in the database.
                    - Contact status changes to ACTIVE.

                    The returned contact DTO can be used to refresh the agent desktop tab.

                    Optional header X-Answer-Attempt-Id (UUID, the same on every retry of one call). The id of the
                    first confirmed answer is returned as answeredByAttemptId (also by later calls); absent when
                    that answer had none.
                    """,
            responses = {
                    @ApiResponse(responseCode = "200", description = "Call answered, contact updated"),
                    @ApiResponse(responseCode = "400", description = "X-Answer-Attempt-Id is not a UUID, nothing done"),
                    @ApiResponse(responseCode = "404", description = "Call session or contact not found"),
                    @ApiResponse(responseCode = "409", description = "Contact already assigned to a different agent, or "
                            + "(code NO_DIAL_TARGET) the agent is on the mobile channel without a live device, or "
                            + "(code ANSWER_ON_MOBILE) the agent is on the mobile channel and answers in the app, or "
                            + "(error CALL_BEING_REJECTED) the agent is rejecting this call elsewhere"),
                    @ApiResponse(responseCode = "403", description = "JWT missing or insufficient role")
            }
    )
    public ResponseEntity<AnswerCallResponse> answerCall(
            @Parameter(description = "Twilio Call SID or mock callId", required = true)
            @PathVariable String callId,
            @RequestHeader(value = ANSWER_ATTEMPT_ID_HEADER, required = false)
            @Pattern(regexp = UUID_REGEX, message = "X-Answer-Attempt-Id must be a UUID") String attemptId
    ) {
        UUID tenantId = TenantContext.getTenantId();
        UUID agentId  = TenantContext.getUserId();

        // BE-316: the call must have been offered to this agent - checked before the adapter is touched
        CallAccessGuard.AuthorizedCall call =
                callAccessGuard.authorizeAnswer(callId, tenantId, agentId, currentUserIsAgent());
        String resolvedCallSid = call.resolvedCallSid();
        log.info("[AgentCallController] ANSWER: callId={}, resolvedCallSid={}, agentId={}, tenant={}",
                callId, resolvedCallSid, agentId, tenantId);

        // BE-433: a dialer / callback call offered by a server-dialled leg
        Optional<AgentLeg> offer = serverOffer(tenantId, agentId, call);
        if (offer.isPresent()) {
            return answerServerOffer(callId, offer.get(), call, tenantId, agentId, attemptId);
        }

        // FE-226: claimed BEFORE the call is connected, so that a concurrent /reject cannot hang it up
        AgentAnswerClaims.Claim claim = answerClaims.claimAnswer(tenantId, agentId, claimRef(call))
                .orElseThrow(() -> new InvalidOperationException("CALL_BEING_REJECTED",
                        "Połączenie jest właśnie odrzucane: " + callId));
        answerClaims.clearOfferMissed(tenantId, agentId);
        boolean accepted = false;
        boolean refused = false;
        boolean clientError = false;
        boolean answered = false;
        try {
            accepted = connectAgent(callId, resolvedCallSid, agentId) && call.contactId() != null;
            ResponseEntity<ContactResponse> taken = takeContact(callId, call, tenantId, agentId);
            String firstAttemptId = null;
            if (taken.getStatusCode().is2xxSuccessful()) {
                answered = true;
                firstAttemptId = claim.confirm(attemptId);
                answerClaims.notifyAnswered(tenantId, agentId, callId,
                        call.consultationLeg() ? null : call.contactId(), firstAttemptId);
            }
            clientError = taken.getStatusCode().is4xxClientError();
            return answerResponse(taken, firstAttemptId);
        } catch (InvalidOperationException | EntityNotFoundException e) {
            refused = true; // 4xx: the client drops the call
            clientError = true;
            throw e;
        } catch (RuntimeException e) {
            clientError = isClientError(e);
            throw e;
        } finally {
            if (!answered) {
                if (accepted && (dialledByAnswer(call) || !refused)) {
                    // the agent's leg is up, or (server error) the client stays on the call: still not rejectable
                    if (clientError) {
                        claim.confirmRefused();
                    } else {
                        claim.confirm(attemptId); // BE-471: on a 5xx the client keeps the card and asks whose answer
                    }
                } else {
                    claim.release();
                }
            }
        }
    }

    /** Failures {@code GlobalExceptionHandler} maps to a 4xx, besides the ones caught as "refused". */
    private static boolean isClientError(RuntimeException e) {
        return e instanceof DataIntegrityViolationException
                || e instanceof OptimisticLockingFailureException
                || e instanceof ResourceNotFoundException
                || e instanceof BusinessValidationException
                || e instanceof ConflictException
                || e instanceof AccessDeniedException;
    }

    private static ResponseEntity<AnswerCallResponse> answerResponse(ResponseEntity<ContactResponse> taken,
                                                                     String firstAttemptId) {
        ContactResponse contact = taken.getBody();
        return contact == null
                ? ResponseEntity.status(taken.getStatusCode()).build()
                : ResponseEntity.status(taken.getStatusCode())
                        .body(new AnswerCallResponse(contact, firstAttemptId));
    }

    /**
     * Whether {@code answerCall} itself connects the agent, judged on the session as it was before. Not so when the
     * adapter ignores an already active session, or for outbound (the agent is dialled when the customer picks up).
     */
    private static boolean dialledByAnswer(CallAccessGuard.AuthorizedCall call) {
        CallSession session = call.session();
        if (session == null) {
            return false;
        }
        if (call.consultationLeg()) {
            return true; // the agent's own leg, joined through its TwiML
        }
        if (session.getStatus() == CallSession.CallStatus.ACTIVE) {
            return false;
        }
        return !"OUTBOUND".equals(session.getDirection())
                || session.getStatus() == CallSession.CallStatus.TRANSFERRED;
    }

    /** @return {@code true} when the adapter accepted the answer */
    private boolean connectAgent(String callId, String resolvedCallSid, UUID agentId) {
        // Step 1 – notify the telephony adapter (updates session state, publishes CALL_ANSWERED event)
        try {
            telephonyAdapter.answerCall(resolvedCallSid, agentId);
        } catch (TelephonyAdapter.NoDialTargetException e) {
            // BE-355: MOBILE agent without a live device. Must NOT be swallowed: assignAgent would make the contact
            // ACTIVE and the agent BUSY for a call nobody can connect. The adapter changed nothing, the contact
            // stays ASSIGNED and ContactAssignmentMonitor returns it to routing. Mapped to 409 NO_DIAL_TARGET.
            throw e;
        } catch (TelephonyAdapter.AnswerOnMobileException e) {
            // BE-356: MOBILE agent answers in the app (ring-first leg). Must NOT be swallowed: assignAgent would make
            // the contact ACTIVE and the agent BUSY while the leg is still ringing. Mapped to 409 ANSWER_ON_MOBILE.
            throw e;
        } catch (TelephonyAdapter.TelephonyException e) {
            log.warn("[AgentCallController] Adapter answerCall failed for callId={}: {}", callId, e.getMessage());
            // Do not abort – the call may already be ACTIVE (idempotent scenario).
            // We still want to update agent_id in the DB if the session exists.
            return false;
        }
        return true;
    }

    private ResponseEntity<ContactResponse> takeContact(String callId, CallAccessGuard.AuthorizedCall call,
                                                        UUID tenantId, UUID agentId) {
        // Step 2 – the contact the call is handled under (resolved and authorized by the guard)
        UUID contactId = call.contactId();
        if (contactId == null) {
            log.warn("[AgentCallController] Brak contactId w sesji dla callId={} – pomijam aktualizację agenta w DB",
                    callId);
            return ResponseEntity.notFound().build();
        }

        // BUG #1 fix: consultation leg (direction=CONSULTATION) shares contactId with Agent1's
        // original contact. Calling assignAgent() on it would overwrite Agent1's ownership
        // with Agent2's agentId. For CONSULTATION legs Agent2 joins the Twilio conference
        // automatically via TwiML – no DB assignment needed here.
        boolean isConsultationLeg = call.consultationLeg();

        if (isConsultationLeg) {
            log.info("[AgentCallController] Consultation leg answered – skipping assignAgent to avoid overwriting Agent1 ownership: " +
                     "callId={}, contactId={}, agentId={}", callId, contactId, agentId);
            // Return the existing contact without modifying agent ownership
            Contact existingContact = contactService.findContactEntity(contactId, tenantId)
                    .orElse(null);
            if (existingContact == null) {
                return ResponseEntity.notFound().build();
            }
            return ResponseEntity.ok(ContactResponse.from(existingContact));
        }

        ContactResponse response = contactService.assignAgent(contactId, tenantId, agentId);

        log.info("[AgentCallController] Połączenie odebrane: callId={}, contactId={}, agentId={}",
                callId, contactId, agentId);

        return ResponseEntity.ok(response);
    }

    // =========================================================================
    // Hangup call
    // =========================================================================

    /**
     * Agent hangs up a call.
     *
     * @param callId Twilio Call SID or mock callId
     * @return 204 No Content
     */
    @PostMapping("/{callId}/hangup")
    @PreAuthorize("hasAnyRole('AGENT', 'SUPERVISOR', 'ADMIN')")
    @Operation(
            summary = "Hang up a call",
            description = "Terminates the call. Idempotent – calling on an already-ended call is safe.",
            responses = {
                    @ApiResponse(responseCode = "204", description = "Call terminated"),
                    @ApiResponse(responseCode = "404", description = "Call session not found"),
                    @ApiResponse(responseCode = "409", description = "Consultation leg is being bridged right now"),
                    @ApiResponse(responseCode = "502", description = "Twilio did not answer (code TELEPHONY_UNAVAILABLE): the call may still be live")
            }
    )
    public ResponseEntity<Void> hangupCall(
            @Parameter(description = "Twilio Call SID or mock callId", required = true)
            @PathVariable String callId
    ) {
        UUID agentId = TenantContext.getUserId();
        UUID tenantId = TenantContext.getTenantId();
        CallAccessGuard.AuthorizedCall call =
                callAccessGuard.authorize(callId, tenantId, agentId, currentUserIsAgent());
        log.info("[AgentCallController] HANGUP: callId={}, resolvedCallSid={}, agentId={}",
                callId, call.resolvedCallSid(), agentId);

        // BE-433: a tab holding an offer the agent has not been connected to must not hang the customer up
        Optional<AgentLeg> offer = serverOffer(tenantId, agentId, call);
        if (offer.isPresent()) {
            throw notConnected(callId, offer.get(), agentId);
        }
        terminate(callId, call, tenantId, agentId);
        return ResponseEntity.noContent().build();
    }

    // =========================================================================
    // Reject a ringing call (FE-226)
    // =========================================================================

    /**
     * Rejects a ringing call: the same as hangup, but refused once this agent has answered it (in any tab or
     * device), so a stale ringing copy cannot disconnect the customer.
     */
    @PostMapping("/{callId}/reject")
    @PreAuthorize("hasAnyRole('AGENT', 'SUPERVISOR', 'ADMIN')")
    @Operation(
            summary = "Reject a ringing call",
            description = "Terminates a call the agent has not answered.",
            responses = {
                    @ApiResponse(responseCode = "204", description = "Call rejected"),
                    @ApiResponse(responseCode = "403", description = "Agent is not a party of the call"),
                    @ApiResponse(responseCode = "404", description = "Call session not found"),
                    @ApiResponse(responseCode = "409", description = "error=ALREADY_ANSWERED: this agent answered the "
                            + "call; error=ANSWER_IN_PROGRESS: an answer is still running (retry later). Nothing was "
                            + "done in either case. Also: the consultation leg is being bridged right now"),
                    @ApiResponse(responseCode = "502", description = "Twilio did not answer (code TELEPHONY_UNAVAILABLE): the call may still be live")
            }
    )
    public ResponseEntity<Void> rejectCall(@PathVariable String callId) {
        UUID agentId = TenantContext.getUserId();
        UUID tenantId = TenantContext.getTenantId();
        // before the ownership check: after a transfer the agent no longer owns the call, but still answered it
        requireNotAnswered(tenantId, agentId, callId, callId);
        CallAccessGuard.AuthorizedCall call =
                callAccessGuard.authorize(callId, tenantId, agentId, currentUserIsAgent());
        // a consultation is claimed under its leg id, which is also the id of the session after the bridge
        requireNotAnswered(tenantId, agentId, callId, call.resolvedCallSid());

        // BE-433: rejecting a server-dialled offer never touches the customer's call
        Optional<AgentLeg> offer = serverOffer(tenantId, agentId, call);
        if (offer.isPresent()) {
            return rejectServerOffer(callId, offer.get(), call, tenantId, agentId);
        }

        AgentAnswerClaims.Claim claim = answerClaims.claimReject(tenantId, agentId, claimRef(call))
                .orElseThrow(() -> answerClaims.isAnswered(tenantId, agentId, claimRef(call))
                        ? alreadyAnswered(callId)
                        : new InvalidOperationException("ANSWER_IN_PROGRESS",
                                "Połączenie jest właśnie odbierane: " + callId));
        try {
            log.info("[AgentCallController] REJECT: callId={}, resolvedCallSid={}, agentId={}",
                    callId, call.resolvedCallSid(), agentId);
            terminate(callId, call, tenantId, agentId);
        } finally {
            claim.release();
        }
        return ResponseEntity.noContent().build();
    }

    /**
     * The current dialer / callback leg of the call when it matters for this agent's browser: nobody is connected yet,
     * or it is this agent's own leg answered on the phone. Empty for supervisors acting on someone else's call.
     */
    private Optional<AgentLeg> serverOffer(UUID tenantId, UUID agentId, CallAccessGuard.AuthorizedCall call) {
        if (call.consultationLeg() || call.contactId() == null || !currentUserIsAgent()) {
            return Optional.empty();
        }
        return ringFirst.findCurrentAttempt(tenantId, call.contactId())
                .filter(leg -> leg.takeover() && leg.answeredAt() == null);
    }

    private ResponseEntity<AnswerCallResponse> answerServerOffer(String callId, AgentLeg offer,
                                                                 CallAccessGuard.AuthorizedCall call, UUID tenantId,
                                                                 UUID agentId, String attemptId) {
        if (!offer.web() || !agentId.equals(offer.agentId()) || offer.status() == AgentLegStatus.ENDED) {
            throw notConnected(callId, offer, agentId);
        }
        // only the claim: the browser accepts the leg that is already ringing it
        AgentAnswerClaims.Claim claim = answerClaims.claimAnswer(tenantId, agentId, claimRef(call))
                .orElseThrow(() -> new InvalidOperationException("CALL_BEING_REJECTED",
                        "Połączenie jest właśnie odrzucane: " + callId));
        String firstAttemptId = claim.confirm(attemptId);
        answerClaims.clearOfferMissed(tenantId, agentId);
        answerClaims.notifyAnswered(tenantId, agentId, callId, call.contactId(), firstAttemptId);
        return contactService.findContactEntity(call.contactId(), tenantId)
                .map(c -> ResponseEntity.ok(new AnswerCallResponse(ContactResponse.from(c), firstAttemptId)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    private ResponseEntity<Void> rejectServerOffer(String callId, AgentLeg offer, CallAccessGuard.AuthorizedCall call,
                                                   UUID tenantId, UUID agentId) {
        if (!offer.web() || !agentId.equals(offer.agentId())) {
            throw notConnected(callId, offer, agentId);
        }
        if (offer.status() == AgentLegStatus.ENDED) {
            return ResponseEntity.noContent().build(); // already declined or timed out
        }
        AgentAnswerClaims.Claim claim = answerClaims.claimReject(tenantId, agentId, claimRef(call))
                .orElseThrow(() -> answerClaims.isAnswered(tenantId, agentId, claimRef(call))
                        ? alreadyAnswered(callId)
                        : new InvalidOperationException("ANSWER_IN_PROGRESS",
                                "Połączenie jest właśnie odbierane: " + callId));
        boolean declined;
        try {
            declined = ringFirst.declineWebOffer(tenantId, call.contactId(), agentId);
        } finally {
            claim.release();
        }
        if (!declined) {
            // nothing was declined: the leg connected, ended or was passed on between the read and the write
            AgentLeg now = ringFirst.findCurrentAttempt(tenantId, call.contactId()).orElse(null);
            if (now != null && agentId.equals(now.agentId()) && now.answeredAt() != null) {
                throw alreadyAnswered(callId);
            }
            throw new InvalidOperationException("OFFER_GONE", "To połączenie nie jest już oferowane: " + callId);
        }
        return ResponseEntity.noContent().build();
    }

    private static InvalidOperationException notConnected(String callId, AgentLeg offer, UUID agentId) {
        if (!agentId.equals(offer.agentId()) || offer.status() == AgentLegStatus.ENDED) {
            return new InvalidOperationException("OFFER_GONE", "To połączenie nie jest już oferowane: " + callId);
        }
        return offer.web()
                ? new InvalidOperationException("CALL_NOT_CONNECTED", "Połączenie jeszcze się zestawia: " + callId)
                : new InvalidOperationException("OFFERED_ON_PHONE", "Połączenie dzwoni na telefonie: " + callId);
    }

    private void requireNotAnswered(UUID tenantId, UUID agentId, String callId, String ref) {
        if (answerClaims.isAnswered(tenantId, agentId, ref)) {
            throw alreadyAnswered(callId);
        }
    }

    private static InvalidOperationException alreadyAnswered(String callId) {
        return new InvalidOperationException("ALREADY_ANSWERED", "Połączenie zostało już odebrane: " + callId);
    }

    /** What an answer / reject claim is about: see {@link AgentAnswerClaims}. */
    private static String claimRef(CallAccessGuard.AuthorizedCall call) {
        return call.consultationLeg() || call.contactId() == null
                ? call.resolvedCallSid()
                : call.contactId().toString();
    }

    private void terminate(String callId, CallAccessGuard.AuthorizedCall call, UUID tenantId, UUID agentId) {
        String resolvedCallSid = call.resolvedCallSid();
        if (call.consultationLeg()) {
            // BE-466: never cut a leg that is being bridged; a bridge finished meanwhile makes the initiator a 403
            contactService.runUnlessBridging(tenantId, resolvedCallSid, () -> {
                CallSession leg = callAccessGuard.authorize(callId, tenantId, agentId, currentUserIsAgent()).session();
                // the consulted agent ending their own leg is a normal hangup
                if (leg == null || !agentId.equals(leg.getAgentId())) {
                    telephonyAdapter.requireCustomerNotHandedOver(resolvedCallSid);
                }
                hangup(callId, resolvedCallSid);
            });
        } else {
            telephonyAdapter.requireCustomerNotHandedOver(resolvedCallSid);
            hangup(callId, resolvedCallSid);
        }
    }

    private void hangup(String callId, String resolvedCallSid) {
        try {
            telephonyAdapter.hangupCall(resolvedCallSid);
        } catch (TelephonyAdapter.CallStateUnknownException e) {
            // BE-311: Twilio did not answer (even after a retry) - the call may still be live. Do NOT report
            // success; GlobalExceptionHandler maps this to 502 TELEPHONY_UNAVAILABLE.
            log.error("[AgentCallController] hangupCall: state unknown for callId={}: {}", callId, e.getMessage());
            throw e;
        } catch (TelephonyAdapter.TelephonyException e) {
            // Idempotent – session may already be gone (call already ended)
            log.warn("[AgentCallController] hangupCall failed for callId={}: {}", callId, e.getMessage());
        }
    }

    // =========================================================================
    // Hold / Unhold
    // =========================================================================

    /**
     * Puts a call on hold or resumes it.
     *
     * @param callId Twilio Call SID or mock callId
     * @param hold   {@code true} = hold, {@code false} = resume
     * @return 204 No Content
     */
    @PostMapping("/{callId}/hold")
    @PreAuthorize("hasAnyRole('AGENT', 'SUPERVISOR', 'ADMIN')")
    @Operation(
            summary = "Hold or resume a call",
            description = "Puts the call on hold (hold=true) or resumes it (hold=false).",
            responses = {
                    @ApiResponse(responseCode = "204", description = "Hold state changed"),
                    @ApiResponse(responseCode = "409", description = "Call is in wrong state for this operation")
            }
    )
    public ResponseEntity<Void> holdCall(
            @PathVariable String callId,
            @RequestParam(defaultValue = "true") boolean hold
    ) {
        UUID agentId = TenantContext.getUserId();
        UUID tenantId = TenantContext.getTenantId();
        String resolvedCallSid = callAccessGuard.authorize(callId, tenantId, agentId, currentUserIsAgent())
                .resolvedCallSid();
        log.info("[AgentCallController] HOLD: callId={}, resolvedCallSid={}, hold={}, agentId={}", callId, resolvedCallSid, hold, agentId);

        telephonyAdapter.holdCall(resolvedCallSid, hold);
        return ResponseEntity.noContent().build();
    }

    // =========================================================================
    // Mute / Unmute
    // =========================================================================

    /**
     * Mutes or unmutes the agent's microphone for a call.
     *
     * @param callId Twilio Call SID or mock callId
     * @param mute   {@code true} = mute, {@code false} = unmute
     * @return 204 No Content
     */
    @PostMapping("/{callId}/mute")
    @PreAuthorize("hasAnyRole('AGENT', 'SUPERVISOR', 'ADMIN')")
    @Operation(
            summary = "Mute or unmute the agent microphone",
            responses = {
                    @ApiResponse(responseCode = "204", description = "Mute state changed")
            }
    )
    public ResponseEntity<Void> muteCall(
            @PathVariable String callId,
            @RequestParam(defaultValue = "true") boolean mute
    ) {
        UUID agentId = TenantContext.getUserId();
        UUID tenantId = TenantContext.getTenantId();
        String resolvedCallSid = callAccessGuard.authorize(callId, tenantId, agentId, currentUserIsAgent())
                .resolvedCallSid();
        log.info("[AgentCallController] MUTE: callId={}, resolvedCallSid={}, mute={}, agentId={}", callId, resolvedCallSid, mute, agentId);

        telephonyAdapter.muteCall(resolvedCallSid, mute);
        return ResponseEntity.noContent().build();
    }

    // =========================================================================
    // Transfer call (BE-077)
    // =========================================================================

    /**
     * Inicjuje transfer aktywnego połączenia do numeru telefonu, agenta lub kolejki.
     *
     * <p>Obsługiwane typy celu ({@code targetType}):
     * <ul>
     *   <li>{@code PHONE} – przekazanie na numer E.164; wymaga {@code phoneNumber}</li>
     *   <li>{@code AGENT} – przekazanie do innego agenta; wymaga {@code agentId}</li>
     *   <li>{@code QUEUE} – przekazanie do kolejki; wymaga {@code queueId}; tylko BLIND</li>
     * </ul>
     *
     * <p>Obsługiwane typy transferu ({@code transferType}):
     * <ul>
     *   <li>{@code BLIND} – natychmiastowe przekazanie bez konsultacji (dostępne dla wszystkich celów)</li>
     *   <li>{@code ATTENDED} – z konsultacją, druga noga tworzona przed przekazaniem (PHONE i AGENT)</li>
     * </ul>
     *
     * @param callId identyfikator sesji (contactId jako UUID lub Twilio SID CA...)
     * @param req    ciało żądania z typem transferu i danymi celu
     * @return sesja połączenia zwrócona przez adapter (HTTP 200)
     */
    @PostMapping("/{callId}/transfer")
    @PreAuthorize("hasAnyRole('AGENT', 'SUPERVISOR', 'ADMIN')")
    @Operation(
            summary = "Initiate call transfer (BE-077)",
            description = """
                    Transfers an active call to a phone number, another agent, or a queue.

                    Target types:
                    - PHONE: transfers to an E.164 phone number (requires phoneNumber)
                    - AGENT: transfers to another agent (requires agentId)
                    - QUEUE: transfers to a queue (requires queueId; BLIND only)

                    Transfer types:
                    - BLIND: immediate transfer without consultation
                    - ATTENDED: consultation leg first; bridge calls after confirmation

                    Validation:
                    - QUEUE + ATTENDED combination is rejected (400)
                    - Contact must be ACTIVE (409)
                    - Caller must be the assigned agent (403)
                    - Contact must exist and belong to the same tenant (404)
                    """,
            responses = {
                    @ApiResponse(responseCode = "200", description = "Transfer initiated, session returned"),
                    @ApiResponse(responseCode = "400", description = "Invalid targetType/transferType combination or missing required field"),
                    @ApiResponse(responseCode = "403", description = "Agent is not the owner of this contact or cross-tenant access"),
                    @ApiResponse(responseCode = "404", description = "Contact not found for this callId"),
                    @ApiResponse(responseCode = "409", description = "Contact is not in ACTIVE state")
            }
    )
    public ResponseEntity<Map<String, String>> transferCall(
            @Parameter(description = "Contact UUID or Twilio Call SID", required = true)
            @PathVariable @Size(max = 64) String callId,
            @Valid @RequestBody TransferCallRequest req
    ) {
        UUID tenantId = TenantContext.getTenantId();
        UUID agentId  = TenantContext.getUserId();

        log.info("[AgentCallController] TRANSFER: callId={}, targetType={}, transferType={}, agentId={}, tenant={}",
                callId, req.targetType(), req.transferType(), agentId, tenantId);

        CallSession session = contactService.initiateTransfer(callId, req, tenantId, agentId);

        // Dla ATTENDED zwracamy secondLegCallId żeby frontend mógł wywołać bridge.
        // CallSession.callId to SID nowo utworzonej drugiej nogi.
        Map<String, String> body = (TelephonyAdapter.TransferType.ATTENDED.equals(req.transferType())
                && session != null
                && session.getCallId() != null)
                ? Map.of("secondLegCallId", session.getCallId())
                : Map.of();

        return ResponseEntity.ok(body);
    }

    // =========================================================================
    // Bridge calls – finalizacja attended transfer (BE-078)
    // =========================================================================

    /**
     * Finalizuje attended transfer łącząc dwie nogi połączenia (bridge).
     *
     * <p>Wywołać po tym jak agent skonsultował się z drugą stroną i chce przekazać klienta.
     * {@code callId} to oryginalne połączenie z klientem (ON_HOLD),
     * {@code secondCallId} to noga konsultacyjna (druga sesja).
     *
     * @param callId       identyfikator pierwotnej sesji (UUID lub Twilio SID)
     * @param secondCallId identyfikator drugiej nogi transferu
     * @param auth         kontekst uwierzytelnienia (JWT)
     * @return 204 No Content
     */
    @PostMapping("/{callId}/bridge/{secondCallId}")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('AGENT', 'SUPERVISOR', 'ADMIN')")
    @Operation(
            summary = "Bridge two call legs (finalize attended transfer)",
            description = """
                    Connects two call legs after an attended transfer consultation.

                    callId is the original call (customer leg, typically ON_HOLD).
                    secondCallId is the consultation leg (to the target agent or number).

                    After a successful bridge:
                    - First leg (callId) transitions to TRANSFERRED.
                    - Second leg (secondCallId) transitions to ACTIVE.
                    - CONSULTING and ON_HOLD stages are closed in contact history.
                    - A TRANSFER event is recorded.
                    - The caller receives the CALL_CONSULT_TRANSFERRED WebSocket event.

                    Repeating a successful bridge returns 204 again (and re-sends the event) without any side effect.
                    A failed bridge leaves the call with the caller; it may be repeated.

                    Validation:
                    - Caller must be the assigned agent of callId (403).
                    - Both sessions must exist and belong to the same tenant (404).
                    - Sessions must be in ACTIVE or ON_HOLD state (409).
                    """,
            responses = {
                    @ApiResponse(responseCode = "204", description = "Bridge executed, calls connected"),
                    @ApiResponse(responseCode = "403", description = "Agent is not the owner of callId or cross-tenant access"),
                    @ApiResponse(responseCode = "404", description = "Contact or call session not found for this callId"),
                    @ApiResponse(responseCode = "409", description = "Second leg is not the consultation of this call, or a bridge of it is already in progress"),
                    @ApiResponse(responseCode = "502", description = "No answer from the telephony provider; the request may be repeated")
            }
    )
    public void bridgeCalls(
            @Parameter(description = "Original call leg (customer) – UUID or Twilio SID", required = true)
            @PathVariable @Size(max = 64) String callId,
            @Parameter(description = "Second call leg (consultation target) – UUID or Twilio SID", required = true)
            @PathVariable @Size(max = 64) String secondCallId,
            org.springframework.security.core.Authentication auth
    ) {
        UUID tenantId = TenantContext.getTenantId();
        UUID agentId  = TenantContext.getUserId();

        log.info("[AgentCallController] BRIDGE: callId={}, secondCallId={}, agentId={}, tenant={}",
                callId, secondCallId, agentId, tenantId);

        contactService.bridgeCalls(callId, secondCallId, tenantId, agentId);

        log.info("[AgentCallController] Bridge wykonany: callId={}, secondCallId={}, agentId={}",
                callId, secondCallId, agentId);
    }

    // =========================================================================
    // Session info
    // =========================================================================

    /**
     * Returns the current session state for a call (for debugging / status polling).
     *
     * @param callId Twilio Call SID or mock callId
     * @return session map with status, contactId, etc.
     */
    @GetMapping("/{callId}/session")
    @PreAuthorize("hasAnyRole('AGENT', 'SUPERVISOR', 'ADMIN')")
    @Operation(
            summary = "Get call session state",
            description = "Returns current session state for a given callId. " +
                    "Useful for debugging or status reconciliation. answeredByAgent: the requesting agent has " +
                    "answered this call, in any tab or device. answeredByAttemptId: X-Answer-Attempt-Id of the " +
                    "first confirmed answer, absent when there was none.",
            responses = {
                    @ApiResponse(responseCode = "200", description = "Session found"),
                    @ApiResponse(responseCode = "404", description = "No session for this callId")
            }
    )
    public ResponseEntity<Map<String, Object>> getSession(
            @PathVariable String callId
    ) {
        UUID tenantId = TenantContext.getTenantId();
        UUID agentId = TenantContext.getUserId();
        CallAccessGuard.AuthorizedCall call =
                callAccessGuard.authorize(callId, tenantId, agentId, currentUserIsAgent());
        if (call.session() == null) {
            return ResponseEntity.notFound().build();
        }
        Map<String, Object> body = sessionToMap(call.session());
        boolean answered =
                answerClaims.isAnsweredForRead(tenantId, agentId, claimRef(call), call.resolvedCallSid());
        body.put("answeredByAgent", answered);
        String attemptId = answered
                ? answerClaims.attemptIdForRead(tenantId, agentId, claimRef(call), call.resolvedCallSid())
                : null;
        if (attemptId != null) {
            body.put("answeredByAttemptId", attemptId);
        }
        return ResponseEntity.ok(body);
    }

    // =========================================================================
    // Private helpers
    // =========================================================================

    /**
     * Resolves the "from" phone number for outbound calls.
     *
     * <p>Priority:
     * <ol>
     *   <li>Per-tenant phone number from {@link TenantTwilioConfigService}</li>
     *   <li>Global {@link TwilioProperties#getPhoneNumber()} (fallback for Twilio)</li>
     *   <li>Empty string (mock / dev environment – adapter ignores the value)</li>
     * </ol>
     *
     * @param tenantId tenant scope
     * @return resolved "from" number, never null
     */
    private String resolveFromNumber(UUID tenantId) {
        try {
            String perTenantNumber = tenantTwilioConfigService.getDecryptedConfig(tenantId)
                    .map(cfg -> cfg.phoneNumber())
                    .filter(StringUtils::hasText)
                    .orElse(null);
            if (perTenantNumber != null) {
                log.debug("[AgentCallController] Używam numeru per-tenant: {}, tenant={}",
                        PhoneMasking.mask(perTenantNumber), tenantId);
                return perTenantNumber;
            }
        } catch (Exception e) {
            log.warn("[AgentCallController] Błąd odczytu per-tenant phone_number, tenant={}: {} – fallback",
                    tenantId, e.getMessage());
        }

        String globalNumber = twilioProperties.getPhoneNumber();
        if (StringUtils.hasText(globalNumber)) {
            log.debug("[AgentCallController] Używam globalnego numeru Twilio: {}, tenant={}",
                    PhoneMasking.mask(globalNumber), tenantId);
            return globalNumber;
        }

        log.debug("[AgentCallController] Brak skonfigurowanego numeru from – używam pustego (mock), tenant={}", tenantId);
        return "";
    }

    /** AGENT is restricted to their own calls; SUPERVISOR/ADMIN keep tenant-wide access (BE-361). */
    private boolean currentUserIsAgent() {
        return ContactAccessPolicy.isAgentRole(TenantContext.getUserRole());
    }

    private Map<String, Object> sessionToMap(CallSession session) {
        java.util.LinkedHashMap<String, Object> map = new java.util.LinkedHashMap<>();
        map.put("callId", session.getCallId());
        map.put("contactId", session.getContactId() != null ? session.getContactId().toString() : null);
        map.put("tenantId", session.getTenantId().toString());
        map.put("agentId", session.getAgentId() != null ? session.getAgentId().toString() : null);
        map.put("from", session.getFrom() != null ? session.getFrom() : "");
        map.put("to", session.getTo() != null ? session.getTo() : "");
        map.put("status", session.getStatus().name());
        return map;
    }
}
