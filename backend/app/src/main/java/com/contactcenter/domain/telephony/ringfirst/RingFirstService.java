package com.contactcenter.domain.telephony.ringfirst;

import java.util.Optional;
import java.util.UUID;

/**
 * Ring-first for agents on the MOBILE voice channel (EPIC-36, ADR-17, BE-356).
 *
 * <p>Applies ONLY to an agent whose {@code voice_endpoint} is {@code MOBILE} in a tenant with
 * {@code mobile_app_enabled}; for every other agent and tenant {@link #onContactAssigned} answers
 * {@link Decision#NOT_APPLICABLE} and the caller continues exactly as before (CONTACT_ASSIGNED over WebSocket, the
 * agent answers in the browser).
 *
 * <p>BE-357 (no answer / rejection): when an attempt ends unanswered ({@code NO_ANSWER}, {@code REJECTED},
 * {@code UNREGISTERED}, {@code FAILED}) the contact goes back to {@code QUEUED} for ANOTHER agent (the agent is
 * excluded for it) and the agent goes to {@code BREAK} with a reason; the ring time is the tenant's; a leg whose
 * callbacks never settle it is RECONCILED by {@link #reconcileExpiredLeg} before the monitor releases the contact.
 * Dialer / transfer / outbound assignment of MOBILE agents is not ring-first yet (separate ticket, BE-433).
 *
 * <p>Multi-tenancy: callers run with {@code TenantContext} of the tenant (routing thread, webhook controller); the
 * service takes explicit tenant ids and never sets or clears the context itself.
 */
public interface RingFirstService {

    /** What {@link #onContactAssigned} did. */
    enum Decision {
        /** WEB agent, tenant without the flag, non-phone contact: nothing done. */
        NOT_APPLICABLE,
        /** The leg was created; the callbacks drive the rest. */
        DIALING,
        /** MOBILE agent without a live device: nothing dialled, the contact stays ASSIGNED (BE-355 handling). */
        NO_DIAL_TARGET,
        /** The tenant is suspended / inactive (BE-256): no leg. */
        TENANT_BLOCKED,
        /** The create request got no answer: the leg may exist, nothing is released or re-dialled. */
        OUTCOME_UNKNOWN,
        /** The provider certainly did not create the leg (or there is no customer call to attach it to). */
        NOT_CREATED
    }

    /** What {@link #onAgentLegStatus} did with a callback; the webhook maps it to the HTTP status. */
    enum CallbackResult {
        APPLIED,
        /** Repeated, late (sequence not above the last applied) or after the end: state unchanged. */
        IGNORED,
        /** No such attempt (expired): nothing to do, answered 204 so that the provider does not retry. */
        UNKNOWN_ATTEMPT,
        /** The attempt belongs to another tenant, or the call SID is not the leg of the attempt: 403. */
        FORBIDDEN
    }

    /**
     * A phone contact was just assigned ({@code ASSIGNED}) to the agent by routing: rings the agent's phone when the
     * agent is on the MOBILE channel. Never throws (a failure here must not undo the assignment): it is logged and
     * reported as the {@link Decision}.
     *
     * @param queueName name of the queue (the only queue data shown on the phone)
     * @param customerNumber the customer's number, ONLY to be masked by {@link CallerLabel}
     */
    Decision onContactAssigned(UUID tenantId, UUID contactId, UUID agentId, String channel, String queueName,
                               String customerNumber);

    /**
     * BE-360 (ADR-20): the agent placed an outbound call and the customer is being dialled; for an agent on the MOBILE
     * channel rings the phone in parallel with an {@code intent=outbound} leg. An unanswered leg ends the customer's
     * call ({@code TelephonyAdapter#abortOutboundCall}); the contact is never re-queued. Never throws.
     *
     * @return {@link Decision#NOT_APPLICABLE} for a WEB agent; {@code NOT_CREATED} / {@code NO_DIAL_TARGET} /
     *         {@code TENANT_BLOCKED} mean no leg exists and the caller must give the call up
     */
    Decision onOutboundCall(UUID tenantId, UUID contactId, UUID agentId, String customerNumber);

    /**
     * BE-433: the progressive dialer or a scheduled callback is calling a customer for this agent; for a MOBILE agent
     * rings the phone like an incoming call (tenant ring time, no {@code intent=outbound}). An unanswered end puts the
     * agent on BREAK and passes the call on ({@link DialerLegTakeover}). Never throws; decisions as for
     * {@link #onOutboundCall}.
     */
    Decision onDialerCall(UUID tenantId, UUID contactId, UUID agentId, String queueName, String customerNumber);

    /**
     * BE-433: passes an unanswered dialer / callback call to this agent, on the phone (MOBILE) or in the browser (WEB,
     * a server-dialled leg with the same callbacks and ring time). Decisions as for {@link #onDialerCall}.
     */
    Decision onDialerTakeover(UUID tenantId, UUID contactId, UUID agentId, String queueName, String customerNumber);

    /**
     * BE-433: the agent declined the browser leg of a dialer / callback call: it ends as {@code REJECTED} (BREAK, next
     * agent), the customer stays on the line.
     *
     * @return {@code false} when there is no unanswered browser leg of this agent
     */
    boolean declineWebOffer(UUID tenantId, UUID contactId, UUID agentId);

    /** Applies a status callback of an agent leg. Idempotent: a repeated or late callback changes nothing. */
    CallbackResult onAgentLegStatus(AgentLegCallback callback);

    /**
     * The customer's call ended: ends the agent leg of the contact, {@code canceled} while it still rings and
     * {@code completed} once answered (a race of both ends in ONE state).
     *
     * @return {@code true} when the contact has a ring-first leg (the caller must NOT end the leg the old way)
     */
    boolean onCustomerHangup(UUID tenantId, UUID contactId);

    /**
     * The contact leaves the agent (the assignment monitor re-queued it): ends a leg that is still in flight so a late
     * answer cannot connect the agent to a contact that has moved on. No-op when there is no such leg.
     */
    void onContactReleased(UUID tenantId, UUID contactId);

    /**
     * Whether a ring-first leg of the contact is still in flight and recent enough to shield the contact from
     * {@code ContactAssignmentMonitor}. Bounded by the attempt's ring time (the tenant's) {@code + monitorSkipGrace}: a leg whose callbacks never
     * come cannot hold the contact forever.
     */
    boolean isLegInFlight(UUID tenantId, UUID contactId);

    /** What {@link #reconcileExpiredLeg} did. */
    enum ReconcileResult {
        /** No attempt, or nothing to settle: the caller goes on (releases the contact) as before. */
        NOTHING_TO_DO,
        /** The attempt was settled (answered / ended / closed as lost / a failed step finished): the caller leaves the
         * contact alone in this pass, its state has been decided by the attempt. */
        SETTLED,
        /** The provider could not be reached; the state is unknown: the caller waits for the next pass (bounded). */
        RETRY_LATER
    }

    /**
     * Reconciliation (BE-357), called by {@code ContactAssignmentMonitor} when a contact is still {@code ASSIGNED}
     * and its leg no longer shields it (ring time + margin passed): fetches the leg from the provider by SID and
     * applies the REAL state through the same transitions as the callbacks (in-progress = the answer path, ended =
     * its outcome, not found / never bound = closed as {@link AgentLegOutcome#LOST}, still ringing = cancelled and
     * closed as no answer). Also finishes an answered attempt left with {@code assignPending}, and the contact / agent
     * step of an unanswered end that failed. The caller runs with the tenant's {@code TenantContext}.
     */
    ReconcileResult reconcileExpiredLeg(UUID tenantId, UUID contactId);

    /**
     * BE-360: settles the legs of outbound calls whose ring time (plus the monitor grace) is over without a final
     * callback. Their contacts are never {@code ASSIGNED}, so the assignment monitor's scan does not see them. An
     * unanswered leg gives the customer's call up ({@code CALL_HANGUP agent-leg-failed}). Sets and clears the tenant
     * context per attempt; never throws.
     */
    void reconcileOutboundLegs();

    /** BE-360: giving an outbound call up failed outside a leg's own disposition - retry it from the reconciliation. */
    void watchAbortRetry(UUID tenantId, UUID contactId);

    /** The latest attempt of the contact (for BE-357 / diagnostics). */
    Optional<AgentLeg> findCurrentAttempt(UUID tenantId, UUID contactId);
}
