package com.contactcenter.domain.user;

/**
 * Why the SYSTEM put an agent on {@code BREAK} after an unanswered mobile call (EPIC-36, BE-357). Stored in
 * {@code app_user.status_reason} (V174); {@code null} there means "no system reason". Cleared by any later status
 * change (see {@link AppUser#changeStatus}). Names must match the DB CHECK exactly.
 */
public enum AgentStatusReason {
    /** The phone rang (or may have rung, e.g. Do-Not-Disturb) and nobody answered within the tenant ring timeout. */
    NO_ANSWER,
    /** The agent declined the call on the phone (SIP 600 / busy). */
    REJECTED,
    /** The phone could not be reached: no device registration, provider failure, no network, app force-stopped. */
    UNREACHABLE
}
