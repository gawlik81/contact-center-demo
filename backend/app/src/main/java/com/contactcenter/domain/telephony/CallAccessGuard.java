package com.contactcenter.domain.telephony;

import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.exception.ContactAccessDeniedException;
import com.contactcenter.domain.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Decides whether a caller may act on a call (BE-316, BE-361). The single place for the call-level rules of
 * {@code AgentCallController}; contact-level rules live in {@code ContactAccessPolicy}.
 *
 * <p>A {@code callId} is either a Twilio Call SID / mock id or the UUID of a contact. Whatever it is, it is
 * resolved inside the caller's tenant: a call or contact of another tenant (or an unknown one) is a
 * {@link ResourceNotFoundException} (HTTP 404) for every role.
 *
 * <p>SUPERVISOR and ADMIN may act on any call of their tenant. An AGENT may act on a call when it belongs to them.
 * Who counts as "belongs" depends on whether the adapter still has the call session:
 * <ul>
 *   <li>session with a contact: ONLY the contact whose id equals {@code session.contactId} counts (routed call,
 *       direct transfer, outbound / campaign call, the consultation initiator - the leg carries the initiator's
 *       contact, Agent 2 after a bridge), plus {@code session.agentId} (outbound call, consultation target). The
 *       previous agent after a blind transfer is therefore refused: the session now points at the new contact.
 *       Contacts found by {@code sip_call_id} are never trusted here, that field is not a proof of ownership.</li>
 *   <li>session without a contact (recovered outbound session): {@code session.agentId}, or else the contact
 *       resolved from the callId - there is nothing better.</li>
 *   <li>no session (ended / expired): the contact resolved from the callId (UUID) or found by {@code sip_call_id}
 *       (SID) - only a late, harmless hangup can depend on this.</li>
 * </ul>
 *
 * <p>{@link #authorizeAnswer} is stricter, because answering is the one action that can take a call over: the
 * call must have been OFFERED to the agent. The proof of an offer is the contact assignment written by routing
 * ({@code assignIfQueued}, status ASSIGNED) or by the transfer / outbound code that inserts the contact already
 * assigned; for a consultation leg it is the session agent (the consultation target). A contact without an agent
 * is claimed only when the session itself names the caller.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CallAccessGuard {

    private static final String SIP_CALL_ID = "sip_call_id";
    private static final String CONSULTATION = "CONSULTATION";

    private final TelephonyAdapter telephonyAdapter;
    private final ContactService contactService;

    /**
     * What the guard learned while resolving a call.
     *
     * @param resolvedCallSid SID/mock id under which the adapter knows the call (the callId itself when unknown)
     * @param contactId       the contact the call is handled under; {@code null} when none could be determined
     * @param session         the telephony session, {@code null} when it is gone (ended / expired)
     */
    public record AuthorizedCall(String resolvedCallSid, UUID contactId, CallSession session) {
        public boolean consultationLeg() {
            return session != null && CONSULTATION.equals(session.getDirection());
        }
    }

    /** Authorizes any action except answering (hangup, hold, mute, session). AGENT without a link -> 403. */
    public AuthorizedCall authorize(String callId, UUID tenantId, UUID userId, boolean isAgent) {
        Resolved resolved = resolve(callId, tenantId);
        if (isAgent && !ownsAny(resolved, userId)) {
            log.debug("[CallAccess] Agent {} is not a party of call {} (tenant {})", userId, callId, tenantId);
            throw new AccessDeniedException("Agent nie jest uczestnikiem tego połączenia: " + callId);
        }
        return resolved.toResult();
    }

    /** Authorizes answering. AGENT without an offer -> {@link ContactAccessDeniedException} (HTTP 409). */
    public AuthorizedCall authorizeAnswer(String callId, UUID tenantId, UUID userId, boolean isAgent) {
        Resolved resolved = resolve(callId, tenantId);
        if (isAgent && !wasOfferedTo(resolved, userId)) {
            // DEBUG on purpose: every tenant agent can try to answer a call announced to all of them
            log.debug("[CallAccess] Answer refused - call {} was not offered to agent {} (tenant {})",
                    callId, userId, tenantId);
            throw new ContactAccessDeniedException("Połączenie nie zostało zaoferowane temu agentowi: " + callId);
        }
        return resolved.toResult();
    }

    // -------------------------------------------------------------------------

    /**
     * @param sid        SID/mock id under which the adapter knows the call
     * @param session    the adapter session, {@code null} when gone
     * @param primary    the contact the call is handled under (answer / reporting); may be {@code null}
     * @param counting   contacts whose assignment counts as ownership (see the class Javadoc)
     */
    private record Resolved(String sid, CallSession session, Contact primary, List<Contact> counting) {
        AuthorizedCall toResult() {
            return new AuthorizedCall(sid, primary != null ? primary.getContactId() : null, session);
        }
    }

    private Resolved resolve(String callId, UUID tenantId) {
        UUID asContactId = parseUuid(callId);
        Contact primary;
        String sid;
        CallSession session;
        List<Contact> sipMatches = List.of();

        if (asContactId != null) {
            primary = contactService.findContactEntity(asContactId, tenantId)
                    .orElseThrow(() -> new ResourceNotFoundException("Połączenie nie istnieje: " + callId));
            sid = contactService.findCallSidByContactId(asContactId, tenantId).orElse(callId);
            session = findSession(sid, tenantId);
        } else {
            sid = callId;
            session = findSession(callId, tenantId);
            sipMatches = contactService.findByChannelMetadataValue(SIP_CALL_ID, callId, tenantId);
            primary = null;
            if (session != null && session.getContactId() != null) {
                primary = contactService.findContactEntity(session.getContactId(), tenantId).orElse(null);
            }
            if (primary == null && !sipMatches.isEmpty()) {
                primary = sipMatches.get(0);
            }
            if (session == null && primary == null) {
                throw new ResourceNotFoundException("Połączenie nie istnieje: " + callId);
            }
        }

        List<Contact> counting = new ArrayList<>();
        if (session == null) {
            // ended / expired: the only evidence left is the contact (UUID) or contacts carrying the SID
            if (asContactId != null) {
                counting.add(primary);
            } else {
                counting.addAll(sipMatches);
            }
        } else if (session.getContactId() == null) {
            // a session recovered without its contact (e.g. an outbound call rebuilt from a webhook): nothing
            // names a contact, so the contact found for the callId is the only evidence of who the call belongs to
            if (asContactId != null) {
                counting.add(primary);
            } else {
                counting.addAll(sipMatches);
            }
        } else {
            UUID sessionContactId = session.getContactId();
            if (primary != null && sessionContactId.equals(primary.getContactId())) {
                counting.add(primary);
            } else {
                contactService.findContactEntity(sessionContactId, tenantId).ifPresent(counting::add);
            }
        }
        return new Resolved(sid, session, primary, counting);
    }

    /** The session of the tenant, or {@code null} when none; a session of another tenant is "not found". */
    private CallSession findSession(String sid, UUID tenantId) {
        CallSession session = telephonyAdapter.getSession(sid).orElse(null);
        if (session != null && !tenantId.equals(session.getTenantId())) {
            throw new ResourceNotFoundException("Połączenie nie istnieje: " + sid);
        }
        return session;
    }

    private static boolean ownsAny(Resolved r, UUID userId) {
        if (r.session() != null && userId.equals(r.session().getAgentId())) {
            return true;
        }
        return r.counting().stream().anyMatch(c -> userId.equals(c.getAgentId()));
    }

    private static boolean wasOfferedTo(Resolved r, UUID userId) {
        CallSession session = r.session();
        boolean sessionNamesCaller = session != null && userId.equals(session.getAgentId());
        if (session != null && CONSULTATION.equals(session.getDirection())) {
            // the consultation leg belongs to its target; the contact on it is the INITIATOR's original contact
            return sessionNamesCaller;
        }
        Contact contact = r.primary();
        // the contact must be the one the live call is handled under (a stale contact of a transferred call is not)
        if (contact == null || r.counting().stream().noneMatch(c -> c.getContactId().equals(contact.getContactId()))) {
            return false;
        }
        if (contact.getAgentId() != null) {
            return userId.equals(contact.getAgentId());
        }
        return sessionNamesCaller;
    }

    private static UUID parseUuid(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
