package com.contactcenter.domain.telephony;

import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.exception.ContactAccessDeniedException;
import com.contactcenter.domain.exception.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * BE-316 / BE-361: role and ownership matrix of {@link CallAccessGuard}, including every legitimate way a call
 * reaches an agent (routing, direct transfer, consultation, bridge, queue transfer, outbound / campaign).
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("CallAccessGuard - role and ownership matrix (BE-316, BE-361)")
class CallAccessGuardTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_TENANT = UUID.fromString("99999999-9999-9999-9999-999999999999");
    private static final UUID CONTACT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID NEW_CONTACT = UUID.fromString("22222222-2222-2222-2222-222222222223");
    private static final UUID AGENT_A = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID AGENT_B = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final UUID INTRUDER = UUID.fromString("66666666-6666-6666-6666-666666666666");
    private static final String SID = "CA111";
    private static final String LEG2 = "CA222";

    @Mock private TelephonyAdapter adapter;
    @Mock private ContactService contactService;

    private CallAccessGuard guard;

    @BeforeEach
    void setUp() {
        guard = new CallAccessGuard(adapter, contactService);
    }

    private Contact contact(UUID id, UUID agentId, String status) {
        return Contact.builder().contactId(id).tenantId(TENANT).agentId(agentId).channel("PHONE")
                .status(status).direction("INBOUND").build();
    }

    private CallSession session(String sid, UUID agentId, UUID contactId, String direction) {
        return CallSession.builder().callId(sid).tenantId(TENANT).agentId(agentId).contactId(contactId)
                .direction(direction).status(CallSession.CallStatus.ACTIVE).build();
    }

    /** A call known by its contact UUID and by its SID. */
    private void givenCall(Contact c, CallSession s) {
        when(contactService.findContactEntity(c.getContactId(), TENANT)).thenReturn(Optional.of(c));
        when(contactService.findCallSidByContactId(c.getContactId(), TENANT)).thenReturn(Optional.of(s.getCallId()));
        when(contactService.findByChannelMetadataValue("sip_call_id", s.getCallId(), TENANT)).thenReturn(List.of(c));
        when(adapter.getSession(s.getCallId())).thenReturn(Optional.of(s));
    }

    // ---------------------------------------------------------------- BE-361: generic actions

    @Test
    @DisplayName("foreign agent: 403 for contact UUID and for SID; owner and SUPERVISOR/ADMIN pass")
    void roleAndOwnershipMatrix() {
        givenCall(contact(CONTACT, AGENT_A, "ACTIVE"), session(SID, AGENT_A, CONTACT, null));

        for (String id : List.of(CONTACT.toString(), SID)) {
            assertThatThrownBy(() -> guard.authorize(id, TENANT, INTRUDER, true))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatNoException().isThrownBy(() -> guard.authorize(id, TENANT, AGENT_A, true));
            assertThatNoException().isThrownBy(() -> guard.authorize(id, TENANT, INTRUDER, false));
        }
    }

    @Test
    @DisplayName("call of another tenant (session or contact) -> 404 for every role")
    void foreignTenantIsNotFound() {
        CallSession foreign = CallSession.builder().callId(SID).tenantId(OTHER_TENANT).agentId(INTRUDER)
                .status(CallSession.CallStatus.ACTIVE).build();
        when(adapter.getSession(SID)).thenReturn(Optional.of(foreign));
        // the contact of another tenant is invisible in this tenant
        when(contactService.findContactEntity(CONTACT, TENANT)).thenReturn(Optional.empty());

        for (boolean isAgent : new boolean[] {true, false}) {
            assertThatThrownBy(() -> guard.authorize(SID, TENANT, INTRUDER, isAgent))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> guard.authorize(CONTACT.toString(), TENANT, INTRUDER, isAgent))
                    .isInstanceOf(ResourceNotFoundException.class);
        }
    }

    @Test
    @DisplayName("unknown call -> 404")
    void unknownCallIsNotFound() {
        when(adapter.getSession("nope")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> guard.authorize("nope", TENANT, AGENT_A, true))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("blind transfer: the previous agent is refused for the live call, Agent 2 and the session contact pass")
    void previousOwnerAfterBlindTransferIsRefused() {
        Contact original = contact(CONTACT, AGENT_A, "TRANSFERRED");
        Contact transferred = contact(NEW_CONTACT, AGENT_B, "ASSIGNED");
        // customer session now points at the new contact and has no agent; both contacts carry the same sip_call_id
        CallSession customer = session(SID, null, NEW_CONTACT, null);
        when(contactService.findContactEntity(CONTACT, TENANT)).thenReturn(Optional.of(original));
        when(contactService.findContactEntity(NEW_CONTACT, TENANT)).thenReturn(Optional.of(transferred));
        when(contactService.findCallSidByContactId(CONTACT, TENANT)).thenReturn(Optional.of(SID));
        when(contactService.findCallSidByContactId(NEW_CONTACT, TENANT)).thenReturn(Optional.of(SID));
        when(contactService.findByChannelMetadataValue("sip_call_id", SID, TENANT))
                .thenReturn(List.of(transferred, original));
        when(adapter.getSession(SID)).thenReturn(Optional.of(customer));

        // Agent 1 - by SID and by the contact he used to own - may no longer hang up, hold or mute
        assertThatThrownBy(() -> guard.authorize(SID, TENANT, AGENT_A, true)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> guard.authorize(CONTACT.toString(), TENANT, AGENT_A, true))
                .isInstanceOf(AccessDeniedException.class);
        // Agent 2 (owner of the contact the session points at) keeps control
        assertThatNoException().isThrownBy(() -> guard.authorize(SID, TENANT, AGENT_B, true));
        assertThatNoException().isThrownBy(() -> guard.authorize(NEW_CONTACT.toString(), TENANT, AGENT_B, true));
        assertThatThrownBy(() -> guard.authorize(SID, TENANT, INTRUDER, true)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("session gone (ended / expired): the contact owner may still send a late hangup")
    void sessionGoneFallsBackToContactOwner() {
        Contact original = contact(CONTACT, AGENT_A, "COMPLETED");
        when(contactService.findContactEntity(CONTACT, TENANT)).thenReturn(Optional.of(original));
        when(contactService.findCallSidByContactId(CONTACT, TENANT)).thenReturn(Optional.of(SID));
        when(contactService.findByChannelMetadataValue("sip_call_id", SID, TENANT)).thenReturn(List.of(original));
        when(adapter.getSession(SID)).thenReturn(Optional.empty());

        assertThatNoException().isThrownBy(() -> guard.authorize(CONTACT.toString(), TENANT, AGENT_A, true));
        assertThatNoException().isThrownBy(() -> guard.authorize(SID, TENANT, AGENT_A, true));
        assertThatThrownBy(() -> guard.authorize(SID, TENANT, INTRUDER, true)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("recovered session without a contact: the owner of the contact found for the callId keeps access")
    void sessionWithoutContactFallsBackToResolvedContact() {
        Contact own = contact(CONTACT, AGENT_A, "ACTIVE");
        CallSession recovered = session(SID, null, null, "OUTBOUND");
        when(contactService.findContactEntity(CONTACT, TENANT)).thenReturn(Optional.of(own));
        when(contactService.findCallSidByContactId(CONTACT, TENANT)).thenReturn(Optional.of(SID));
        when(contactService.findByChannelMetadataValue("sip_call_id", SID, TENANT)).thenReturn(List.of(own));
        when(adapter.getSession(SID)).thenReturn(Optional.of(recovered));

        for (String id : List.of(SID, CONTACT.toString())) {
            assertThatNoException().isThrownBy(() -> guard.authorize(id, TENANT, AGENT_A, true));
            assertThatThrownBy(() -> guard.authorize(id, TENANT, INTRUDER, true))
                    .isInstanceOf(AccessDeniedException.class);
        }
        assertThatNoException().isThrownBy(() -> guard.authorizeAnswer(CONTACT.toString(), TENANT, AGENT_A, true));
    }

    @Test
    @DisplayName("injected sip_call_id: an own contact carrying a foreign SID gives no access to that live call")
    void injectedSipCallIdIsNotTrusted() {
        // the live call SID belongs to AGENT_B's contact; the intruder's own contact claims the same SID
        Contact victim = contact(NEW_CONTACT, AGENT_B, "ACTIVE");
        Contact forged = contact(CONTACT, INTRUDER, "ACTIVE");
        CallSession live = session(SID, null, NEW_CONTACT, null);
        when(contactService.findContactEntity(NEW_CONTACT, TENANT)).thenReturn(Optional.of(victim));
        when(contactService.findContactEntity(CONTACT, TENANT)).thenReturn(Optional.of(forged));
        when(contactService.findByChannelMetadataValue("sip_call_id", SID, TENANT)).thenReturn(List.of(forged, victim));
        when(contactService.findCallSidByContactId(CONTACT, TENANT)).thenReturn(Optional.of(SID));
        when(adapter.getSession(SID)).thenReturn(Optional.of(live));

        assertThatThrownBy(() -> guard.authorize(SID, TENANT, INTRUDER, true)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> guard.authorize(CONTACT.toString(), TENANT, INTRUDER, true))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> guard.authorizeAnswer(CONTACT.toString(), TENANT, INTRUDER, true))
                .isInstanceOf(ContactAccessDeniedException.class);
        assertThatNoException().isThrownBy(() -> guard.authorize(SID, TENANT, AGENT_B, true));
    }

    @Test
    @DisplayName("consultation: initiator (owner of the original contact) and target (session agent) may act on the leg")
    void consultationLegBothAgentsMayHangUp() {
        Contact original = contact(CONTACT, AGENT_A, "ACTIVE");
        CallSession leg = session(LEG2, AGENT_B, CONTACT, "CONSULTATION");
        when(adapter.getSession(LEG2)).thenReturn(Optional.of(leg));
        when(contactService.findContactEntity(CONTACT, TENANT)).thenReturn(Optional.of(original));
        when(contactService.findByChannelMetadataValue("sip_call_id", LEG2, TENANT)).thenReturn(List.of());

        assertThatNoException().isThrownBy(() -> guard.authorize(LEG2, TENANT, AGENT_A, true));
        assertThatNoException().isThrownBy(() -> guard.authorize(LEG2, TENANT, AGENT_B, true));
        assertThatThrownBy(() -> guard.authorize(LEG2, TENANT, INTRUDER, true))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("after bridge the target agent owns the new contact and may hang up with its SID")
    void bridgedAgentOwnsNewContact() {
        Contact newContact = contact(NEW_CONTACT, AGENT_B, "ACTIVE");
        CallSession leg2 = session(LEG2, AGENT_B, NEW_CONTACT, null);
        givenCall(newContact, leg2);

        assertThatNoException().isThrownBy(() -> guard.authorize(LEG2, TENANT, AGENT_B, true));
        assertThatNoException().isThrownBy(() -> guard.authorize(NEW_CONTACT.toString(), TENANT, AGENT_B, true));
        assertThatThrownBy(() -> guard.authorize(LEG2, TENANT, AGENT_A, true)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("outbound / campaign call: contact and session carry the dialing agent")
    void outboundCallBelongsToDialingAgent() {
        givenCall(contact(CONTACT, AGENT_A, "QUEUED"), session(SID, AGENT_A, CONTACT, "OUTBOUND"));

        assertThatNoException().isThrownBy(() -> guard.authorize(CONTACT.toString(), TENANT, AGENT_A, true));
        assertThatThrownBy(() -> guard.authorize(CONTACT.toString(), TENANT, INTRUDER, true))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("session endpoint data is available only to parties of the call")
    void sessionIsReturnedOnlyToParties() {
        CallSession s = session(SID, AGENT_A, CONTACT, null);
        givenCall(contact(CONTACT, AGENT_A, "ACTIVE"), s);

        assertThat(guard.authorize(SID, TENANT, AGENT_A, true).session()).isSameAs(s);
        assertThatThrownBy(() -> guard.authorize(SID, TENANT, INTRUDER, true)).isInstanceOf(AccessDeniedException.class);
    }

    // ---------------------------------------------------------------- BE-316: answer

    @Test
    @DisplayName("answer: routed call (contact ASSIGNED to the agent) works; another agent and unowned QUEUED are refused")
    void answerRoutedCall() {
        givenCall(contact(CONTACT, AGENT_A, "ASSIGNED"), session(SID, null, CONTACT, null));

        assertThat(guard.authorizeAnswer(CONTACT.toString(), TENANT, AGENT_A, true).contactId()).isEqualTo(CONTACT);
        assertThat(guard.authorizeAnswer(SID, TENANT, AGENT_A, true).contactId()).isEqualTo(CONTACT);
        assertThatThrownBy(() -> guard.authorizeAnswer(CONTACT.toString(), TENANT, INTRUDER, true))
                .isInstanceOf(ContactAccessDeniedException.class);
    }

    @Test
    @DisplayName("answer: a contact nobody was offered (no agent, session without agent) cannot be claimed by an AGENT")
    void answerUnofferedContactIsRefused() {
        givenCall(contact(CONTACT, null, "QUEUED"), session(SID, null, CONTACT, null));

        assertThatThrownBy(() -> guard.authorizeAnswer(CONTACT.toString(), TENANT, INTRUDER, true))
                .isInstanceOf(ContactAccessDeniedException.class);
        assertThatThrownBy(() -> guard.authorizeAnswer(SID, TENANT, INTRUDER, true))
                .isInstanceOf(ContactAccessDeniedException.class);
        // SUPERVISOR / ADMIN keep today's behaviour
        assertThatNoException().isThrownBy(() -> guard.authorizeAnswer(SID, TENANT, INTRUDER, false));
    }

    @Test
    @DisplayName("answer: session naming the agent (dev mock / outbound) is accepted for a contact without an agent")
    void answerSessionNamedAgentOnUnownedContact() {
        givenCall(contact(CONTACT, null, "QUEUED"), session(SID, AGENT_A, CONTACT, null));

        assertThat(guard.authorizeAnswer(CONTACT.toString(), TENANT, AGENT_A, true).contactId()).isEqualTo(CONTACT);
        assertThatThrownBy(() -> guard.authorizeAnswer(CONTACT.toString(), TENANT, INTRUDER, true))
                .isInstanceOf(ContactAccessDeniedException.class);
    }

    @Test
    @DisplayName("answer: direct transfer to an agent (contact inserted ASSIGNED to the target) works for the target only")
    void answerDirectTransfer() {
        givenCall(contact(NEW_CONTACT, AGENT_B, "ASSIGNED"), session(SID, null, NEW_CONTACT, null));

        assertThatNoException().isThrownBy(() -> guard.authorizeAnswer(NEW_CONTACT.toString(), TENANT, AGENT_B, true));
        assertThatThrownBy(() -> guard.authorizeAnswer(NEW_CONTACT.toString(), TENANT, AGENT_A, true))
                .isInstanceOf(ContactAccessDeniedException.class);
    }

    @Test
    @DisplayName("answer: consultation target answers the leg; the initiator's contact does not make others eligible")
    void answerConsultationLeg() {
        Contact original = contact(CONTACT, AGENT_A, "ACTIVE");
        CallSession leg = session(LEG2, AGENT_B, CONTACT, "CONSULTATION");
        when(adapter.getSession(LEG2)).thenReturn(Optional.of(leg));
        when(contactService.findContactEntity(CONTACT, TENANT)).thenReturn(Optional.of(original));
        when(contactService.findByChannelMetadataValue("sip_call_id", LEG2, TENANT)).thenReturn(List.of());

        CallAccessGuard.AuthorizedCall call = guard.authorizeAnswer(LEG2, TENANT, AGENT_B, true);
        assertThat(call.consultationLeg()).isTrue();
        assertThat(call.contactId()).isEqualTo(CONTACT);
        // the initiator must not "answer" his own consultation leg, a stranger neither
        assertThatThrownBy(() -> guard.authorizeAnswer(LEG2, TENANT, AGENT_A, true))
                .isInstanceOf(ContactAccessDeniedException.class);
        assertThatThrownBy(() -> guard.authorizeAnswer(LEG2, TENANT, INTRUDER, true))
                .isInstanceOf(ContactAccessDeniedException.class);
    }

    @Test
    @DisplayName("answer: an old contact of the agent sharing the SID cannot hijack a call now handled under another contact")
    void answerSharedSidDoesNotHijack() {
        Contact original = contact(CONTACT, AGENT_A, "TRANSFERRED");
        Contact transferred = contact(NEW_CONTACT, AGENT_B, "ASSIGNED");
        CallSession customer = session(SID, null, NEW_CONTACT, null);
        when(contactService.findContactEntity(NEW_CONTACT, TENANT)).thenReturn(Optional.of(transferred));
        when(contactService.findByChannelMetadataValue("sip_call_id", SID, TENANT))
                .thenReturn(List.of(transferred, original));
        when(adapter.getSession(SID)).thenReturn(Optional.of(customer));

        assertThatThrownBy(() -> guard.authorizeAnswer(SID, TENANT, AGENT_A, true))
                .isInstanceOf(ContactAccessDeniedException.class);
        assertThatNoException().isThrownBy(() -> guard.authorizeAnswer(SID, TENANT, AGENT_B, true));
    }
}
