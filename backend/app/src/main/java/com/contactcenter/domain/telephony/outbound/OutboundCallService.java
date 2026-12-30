package com.contactcenter.domain.telephony.outbound;

import com.contactcenter.domain.aftercontact.MobileAfterContactService;
import com.contactcenter.domain.campaign.AgentGate;
import com.contactcenter.domain.campaign.ProgressiveDialerService;
import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.contact.OccupiedSlot;
import com.contactcenter.domain.customer.Customer;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.exception.AgentLockTimeoutException;
import com.contactcenter.domain.exception.CallOutcomeUnknownException;
import com.contactcenter.domain.exception.InvalidOperationException;
import com.contactcenter.domain.exception.ResourceNotFoundException;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddress;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddressResolver;
import com.contactcenter.domain.mobiledevice.AgentVoiceEndpointService;
import com.contactcenter.domain.mobiledevice.VoiceEndpoint;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.telephony.ringfirst.AgentLeg;
import com.contactcenter.domain.telephony.ringfirst.RingFirstService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * BE-360: a call an agent places (ad hoc and manual dialer).
 *
 * <p>Exclusivity of an ad hoc call: the per-agent advisory lock, the voice-load check and the INSERT of the
 * {@code QUEUED} contact happen in ONE transaction, so the contact is the reservation that routing, the dialer and a
 * concurrent request of the same agent see before the provider is called. The manual dialer has its own reservation
 * (the {@code DIALING} record).
 *
 * <p>For an agent on the MOBILE channel the phone is rung in parallel (ADR-20) by {@link RingFirstService}.
 *
 * <p>Multi-tenancy: called on the request thread ({@code TenantContext} set); tenant ids are explicit.
 */
@Slf4j
@Service
public class OutboundCallService {

    private final TelephonyAdapter telephony;
    private final RingFirstService ringFirst;
    private final AgentVoiceAddressResolver addressResolver;
    private final AgentVoiceEndpointService voiceEndpoints;
    private final MobileAfterContactService afterContact;
    private final ProgressiveDialerService dialer;
    private final CustomerService customers;
    private final ContactService contacts;
    private final TransactionTemplate transaction;

    public OutboundCallService(TelephonyAdapter telephony, RingFirstService ringFirst,
                               AgentVoiceAddressResolver addressResolver, AgentVoiceEndpointService voiceEndpoints,
                               MobileAfterContactService afterContact, ProgressiveDialerService dialer,
                               CustomerService customers, ContactService contacts,
                               PlatformTransactionManager transactionManager) {
        this.telephony = telephony;
        this.ringFirst = ringFirst;
        this.addressResolver = addressResolver;
        this.voiceEndpoints = voiceEndpoints;
        this.afterContact = afterContact;
        this.dialer = dialer;
        this.customers = customers;
        this.contacts = contacts;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * Places an ad hoc call.
     *
     * @param customerId optional; must be a live customer of the tenant (404 otherwise); without it the customer is
     *                   looked up by the number, as before
     * @throws InvalidOperationException       {@code AGENT_BUSY}: the agent already has a voice call
     * @throws TelephonyAdapter.NoDialTargetException MOBILE agent without a reachable device
     * @throws AgentLegFailedException         the phone could not be rung; the customer's call was given up
     */
    public CallSession placeAdHocCall(UUID tenantId, UUID agentId, String from, String to, UUID customerId) {
        boolean mobile = requireDialTarget(tenantId, agentId);
        UUID contactId = reserveContact(tenantId, agentId, to, customerId);

        CallSession session;
        try {
            session = telephony.initiateCallForContact(tenantId, from, to, agentId, contactId);
        } catch (RuntimeException e) {
            closeFailedContact(tenantId, contactId);
            if (e instanceof com.twilio.exception.ApiConnectionException) {
                // BE-311: no answer from Twilio and the call was not found - it may exist (502 CALL_OUTCOME_UNKNOWN)
                throw new CallOutcomeUnknownException("Wynik inicjowania połączenia nieznany", e);
            }
            throw e;
        }
        if (mobile) {
            ringAgentPhone(tenantId, agentId, contactId, session.getCallId(), to);
        }
        return session;
    }

    /**
     * Refuses the call before anything is written or dialled when the agent cannot be reached.
     *
     * @return whether the agent is on the MOBILE channel
     * @throws TelephonyAdapter.NoDialTargetException MOBILE agent without a live device (BE-358)
     */
    public boolean requireDialTarget(UUID tenantId, UUID agentId) {
        AgentVoiceAddress address = addressResolver.resolve(tenantId, agentId).orElse(null);
        if (address == null) {
            try {
                voiceEndpoints.get(tenantId, agentId); // repairs the stale MOBILE column (BE-355)
            } catch (RuntimeException e) {
                log.warn("[OutboundCall] Naprawa kanału głosowego nie powiodła się: agentId={}, error={}", agentId,
                        e.getMessage());
            }
            throw new TelephonyAdapter.NoDialTargetException(null, agentId);
        }
        return address.channel() == VoiceEndpoint.MOBILE;
    }

    /**
     * Rings the phone of a MOBILE agent for a call that has just been placed to the customer.
     *
     * @throws AgentLegFailedException no leg exists; the customer's call has been given up
     */
    public void ringAgentPhone(UUID tenantId, UUID agentId, UUID contactId, String callId, String customerNumber) {
        if (contactId == null) {
            try {
                telephony.hangupCall(callId); // no contact, no conference for the agent to join
            } catch (RuntimeException e) {
                // the call exists: the failure must not look like "no call" (its Idempotency-Key is kept)
                log.error("[OutboundCall] Nie udało się rozłączyć połączenia bez kontaktu: callId={}, error={}",
                        callId, e.getMessage(), e);
            }
            throw new AgentLegFailedException();
        }
        if (customerCallOver(callId)) {
            return; // the customer has already hung up: an ordinary call end, nobody to ring the agent for
        }
        // BE-359: lets a campaign handler that moves the agent to AFTER_CONTACT first schedule the return
        afterContact.recordCallLeg(tenantId, agentId, callId, true);
        RingFirstService.Decision decision = ringFirst.onOutboundCall(tenantId, contactId, agentId, customerNumber);
        switch (decision) {
            case DIALING, OUTCOME_UNKNOWN, NOT_APPLICABLE -> {
                if (customerCallOver(callId)) {
                    ringFirst.onCustomerHangup(tenantId, contactId); // hung up while the leg was being created
                }
            }
            case NO_DIAL_TARGET, NOT_CREATED, TENANT_BLOCKED -> {
                // NOT_CREATED: the coordinator has already given the call up itself, so only the attempt tells whether
                // the customer hung up first; the other two decisions touch nothing
                if (decision == RingFirstService.Decision.NOT_CREATED
                        ? customerHungUpDuringDial(tenantId, contactId) : customerCallOver(callId)) {
                    return;
                }
                try {
                    telephony.abortOutboundCall(tenantId, contactId, true);
                } catch (RuntimeException e) {
                    log.error("[OutboundCall] Nie udało się przerwać połączenia: contactId={}, error={}", contactId,
                            e.getMessage(), e);
                    ringFirst.watchAbortRetry(tenantId, contactId);
                }
                throw new AgentLegFailedException();
            }
        }
    }

    private boolean customerHungUpDuringDial(UUID tenantId, UUID contactId) {
        try {
            return ringFirst.findCurrentAttempt(tenantId, contactId).filter(AgentLeg::endRequested).isPresent();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** An unreadable session counts as "still going on". */
    private boolean customerCallOver(String callId) {
        try {
            CallSession session = telephony.getCallSession(callId);
            return session != null
                    && (session.getStatus() == CallSession.CallStatus.ENDED || session.getEndedAt() != null);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Whether a failure of a call request certainly left no call behind, so that its {@code Idempotency-Key} may be
     * released. Everything else keeps the key (BE-391: never repeat an unknown outcome).
     */
    public static boolean certainlyNoCall(RuntimeException e) {
        if (e instanceof AgentLegFailedException || e instanceof TelephonyAdapter.CallStateUnknownException) {
            return false;
        }
        return e instanceof InvalidOperationException || e instanceof ResourceNotFoundException
                || e instanceof AgentLockTimeoutException || e instanceof TelephonyAdapter.TelephonyException;
    }

    private UUID reserveContact(UUID tenantId, UUID agentId, String to, UUID customerId) {
        UUID linkedByNumber = customerId == null ? customerByNumber(tenantId, to) : null;
        UUID contactId = UUID.randomUUID();
        transaction.executeWithoutResult(status -> {
            AgentGate gate = dialer.checkAgentVoiceFree(tenantId, agentId);
            if (gate == AgentGate.LOCK_TIMEOUT) {
                throw new AgentLockTimeoutException(
                        "Nie udało się zarezerwować agenta do połączenia (system zajęty) – spróbuj ponownie za chwilę");
            }
            if (gate != AgentGate.FREE) {
                throw new InvalidOperationException("AGENT_BUSY",
                        "Masz już aktywne połączenie głosowe lub trwające wybieranie – zakończ je przed kolejnym");
            }
            // held until commit, so that a concurrent erasure cannot slip between the check and the link
            if (customerId != null && !customers.lockActiveForShare(customerId, tenantId)) {
                throw new ResourceNotFoundException("Klient nie istnieje: " + customerId);
            }
            // the gate already ignores them; close them so that they do not stay QUEUED
            int orphaned = contacts.failOrphanedDialReservations(tenantId, agentId);
            if (orphaned > 0) {
                log.warn("[OutboundCall] Zamknięto porzucone rezerwacje połączeń: agentId={}, count={}", agentId,
                        orphaned);
            }
            Instant now = Instant.now();
            contacts.insertContact(Contact.builder()
                    .contactId(contactId)
                    .tenantId(tenantId)
                    .customerId(customerId != null ? customerId : linkedByNumber)
                    .agentId(agentId)
                    .channel("PHONE")
                    .direction("OUTBOUND")
                    .status("QUEUED")
                    .remoteAddress(to)
                    .queuedAt(now)
                    .startedAt(now)
                    .channelMetadata(new HashMap<>(Map.of(
                            OccupiedSlot.DIAL_RESERVATION_KEY, OccupiedSlot.DIAL_RESERVATION_AD_HOC)))
                    .build());
        });
        return contactId;
    }

    private UUID customerByNumber(UUID tenantId, String number) {
        try {
            return customers.findByPhoneNumber(number, tenantId).map(Customer::getCustomerId).orElse(null);
        } catch (RuntimeException e) {
            log.debug("[OutboundCall] Wyszukanie klienta po numerze nie powiodło się: tenant={}, error={}", tenantId,
                    e.getMessage());
            return null;
        }
    }

    private void closeFailedContact(UUID tenantId, UUID contactId) {
        try {
            contacts.updateContactStatusIfNotTerminal(contactId, tenantId, "ERROR", Instant.now());
        } catch (RuntimeException e) {
            log.error("[OutboundCall] Nie udało się zamknąć kontaktu po błędzie połączenia: contactId={}, error={}",
                    contactId, e.getMessage(), e);
        }
    }
}
