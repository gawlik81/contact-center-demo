package com.contactcenter.domain.contact;

import com.contactcenter.domain.exception.ContactAccessDeniedException;

import java.util.UUID;

/**
 * The single place that decides what an {@code AGENT} may read or change on a contact (BE-313, BE-315, BE-316).
 * SUPERVISOR and ADMIN are never restricted by these rules (tenant isolation is enforced elsewhere).
 *
 * <p>Two strengths of the read rule exist on purpose:
 * <ul>
 *   <li>{@link #requireOwner} - strict: the contact must be assigned to the user; a contact without an agent is
 *       refused too. Used for content (transcripts, AI summary) and for acting on a contact.</li>
 *   <li>{@link #requireNotOwnedByOther} - lenient: only a contact assigned to somebody else is refused; a
 *       contact still waiting without an agent is allowed (the pre-existing rule of {@code getContact}).</li>
 * </ul>
 */
public final class ContactAccessPolicy {

    private ContactAccessPolicy() {
    }

    /**
     * The one place that tells whether a role string from {@code TenantContext} is the AGENT role (it appears
     * both as {@code AGENT} and as {@code ROLE_AGENT}); SUPERVISOR and ADMIN are not restricted by this policy.
     */
    public static boolean isAgentRole(String role) {
        return "AGENT".equals(role) || "ROLE_AGENT".equals(role);
    }

    /** {@code true} when the contact is assigned to the user (a missing agent is never owned by anybody). */
    public static boolean isOwner(Contact contact, UUID userId) {
        return userId != null && userId.equals(contact.getAgentId());
    }

    /** Strict rule: an agent may only touch contacts assigned to them. No-op for other roles. */
    public static void requireOwner(Contact contact, UUID userId, boolean isAgent, String action) {
        if (isAgent && !isOwner(contact, userId)) {
            throw new ContactAccessDeniedException(
                    "Agent może " + action + " tylko własnych kontaktów: " + contact.getContactId());
        }
    }

    /** Lenient rule: an agent may not touch a contact assigned to somebody else. No-op for other roles. */
    public static void requireNotOwnedByOther(Contact contact, UUID userId, boolean isAgent, String action) {
        if (isAgent && contact.getAgentId() != null && !userId.equals(contact.getAgentId())) {
            throw new ContactAccessDeniedException(
                    "Agent może " + action + " tylko kontakty przypisane do siebie: " + contact.getContactId());
        }
    }

    /**
     * BE-316: an agent never changes the agent of a contact (no claiming an unowned contact, no handing an own one
     * to somebody else). Re-sending the current value is accepted. No-op for other roles.
     *
     * @param currentAgentId agent of the contact now ({@code null} when none); on create pass the caller's own id,
     *                       so that creating a contact for oneself (or without an agent) is accepted
     * @param requestedAgentId agent from the request ({@code null} = no change)
     */
    public static void requireNoAgentChange(UUID currentAgentId, UUID requestedAgentId, boolean isAgent) {
        if (isAgent && requestedAgentId != null && !requestedAgentId.equals(currentAgentId)) {
            throw new ContactAccessDeniedException("Agent nie może zmieniać przypisanego agenta kontaktu");
        }
    }

    /**
     * BE-361: {@code channel_metadata} carries keys that identify telephony calls ({@code sip_call_id},
     * {@code conference_sid}), so an agent must never write it (create or PATCH). No-op for other roles.
     */
    public static void requireNoChannelMetadataWrite(Object channelMetadata, boolean isAgent) {
        if (isAgent && channelMetadata != null) {
            throw new ContactAccessDeniedException("Agent nie może zapisywać metadanych kanału kontaktu");
        }
    }
}
