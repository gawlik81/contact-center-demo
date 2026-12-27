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
 * <p>Conditions for BE-357 (NOT done here, do not enable BE-356 for live agents without them): after no-answer /
 * busy / unregistered the contact stays ASSIGNED and the monitor re-queues it after ~45 s, so routing can pick the same
 * agent again (no exclusion, no BREAK); a state-changing callback lost despite the webhook's 5xx retry (above all
 * {@code in-progress}) leaves the attempt RINGING while the agent talks, so BE-357 must RECONCILE: fetch the leg by SID
 * over REST once the monitor shield (ring timeout + grace) expires and apply the real status before the contact is
 * released ({@link #onContactReleased} already asks for {@code completed} for a leg older than the ring timeout).
 * Likewise an agent who answered while assigning the contact failed on an INFRASTRUCTURE error stays on the live call
 * with {@code assignPending}: a later applied callback retries, and BE-357 must finish it (attempt ANSWERED +
 * {@code assignPending} + contact still ASSIGNED) before the monitor releases the contact.
 * Dialer / transfer / outbound assignment of MOBILE agents is not ring-first yet (separate ticket).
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
     * {@code ContactAssignmentMonitor}. Bounded by {@code ringTimeout + monitorSkipGrace}: a leg whose callbacks never
     * come cannot hold the contact forever.
     */
    boolean isLegInFlight(UUID tenantId, UUID contactId);

    /** The latest attempt of the contact (for BE-357 / diagnostics). */
    Optional<AgentLeg> findCurrentAttempt(UUID tenantId, UUID contactId);
}
