package com.contactcenter.domain.campaign;

import java.util.function.Supplier;
import java.util.Optional;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddress;
import com.contactcenter.domain.websocket.WebSocketEventBroadcaster;
import com.contactcenter.domain.websocket.WebSocketEvent;
import com.contactcenter.domain.telephony.WebOffer;
import com.contactcenter.domain.routing.AgentChannelEligibility;
import com.contactcenter.domain.aftercontact.MobileAfterContactService;
import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.contact.OccupiedSlot;
import com.contactcenter.security.TenantContext;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddressResolver;
import com.contactcenter.domain.mobiledevice.VoiceEndpoint;
import com.contactcenter.domain.telephony.AgentAnswerClaims;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.user.AppUser;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.telephony.TelephonyEventPublisher;
import com.contactcenter.domain.telephony.ringfirst.AgentLeg;
import com.contactcenter.domain.telephony.ringfirst.DialerLegTakeover;
import com.contactcenter.domain.telephony.ringfirst.RingFirstService;
import com.contactcenter.infrastructure.lock.AgentAssignmentLock;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCallback;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The agent side of a progressive dialer / scheduled callback call on the MOBILE channel (EPIC-36, BE-433).
 *
 * <pre>
 * initiateCall (customer)        -> ring(): a WEB agent is left alone (the server dials the browser when the customer
 *                                   picks up, as before); a MOBILE agent's phone rings at once (ring-first)
 * leg answered                   -> agent BUSY; contact ACTIVE when the customer answers
 * leg ended unanswered           -> agent BREAK (coordinator) -> takeOver(): next free eligible agent (phone or browser)
 * nobody left                    -> customer disconnected, attempt not counted, callback back to the list
 * customer hangs up meanwhile    -> the same release, done by the telephony adapter
 * </pre>
 *
 * <p>A browser takeover is a server-dialled leg too: the agent gets {@code CALL_OUTBOUND} (the ringing card),
 * {@code /answer} only claims, {@code /reject} declines the leg, {@code CALL_OFFER_WITHDRAWN} removes the card. An
 * originally chosen WEB agent is left as before (the server dials the browser when the customer picks up).
 *
 * <p>Multi-tenancy: every statement carries the tenant and runs after {@code set_tenant_context}.
 */
@Slf4j
@Service
public class DialerAgentLegs implements DialerLegTakeover {

    private static final Duration STATE_TTL = Duration.ofHours(2);
    private static final Duration TAKEOVER_LOCK_TTL = Duration.ofSeconds(30);

    private final RingFirstService ringFirst;
    private final TelephonyAdapter telephony;
    private final TelephonyEventPublisher events;
    private final AgentVoiceAddressResolver addressResolver;
    private final AgentChannelEligibility eligibility;
    private final WebSocketEventBroadcaster broadcaster;
    private final AgentAnswerClaims answerClaims;
    private final UserService userService;
    private final ContactEventService contactEvents;
    private final MobileAfterContactService afterContact;
    private final CampaignRepository campaigns;
    private final CampaignAssignmentRepository campaignAssignments;
    private final StringRedisTemplate redis;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    @Value("${agent-assignment.lock-timeout-ms:500}")
    private long agentLockTimeoutMs = 500;

    public DialerAgentLegs(@Lazy RingFirstService ringFirst, @Lazy TelephonyAdapter telephony,
                           TelephonyEventPublisher events,
                           AgentVoiceAddressResolver addressResolver, AgentChannelEligibility eligibility,
                           WebSocketEventBroadcaster broadcaster,
                           AgentAnswerClaims answerClaims, @Lazy UserService userService,
                           ContactEventService contactEvents,
                           MobileAfterContactService afterContact, CampaignRepository campaigns,
                           CampaignAssignmentRepository campaignAssignments, StringRedisTemplate redis,
                           JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.ringFirst = ringFirst;
        this.telephony = telephony;
        this.events = events;
        this.addressResolver = addressResolver;
        this.eligibility = eligibility;
        this.broadcaster = broadcaster;
        this.answerClaims = answerClaims;
        this.userService = userService;
        this.contactEvents = contactEvents;
        this.afterContact = afterContact;
        this.campaigns = campaigns;
        this.campaignAssignments = campaignAssignments;
        this.redis = redis;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** Present = the call is handled ring-first: the dialer handler leaves the agent's status alone. */
    static String markerKey(String callSid) {
        return "dialer:ring-first:" + callSid;
    }

    /** {@code callbackId,tenantId[,campaignId]} of a scheduled callback's call. */
    static String callbackKey(String callSid) {
        return "dialer:callback-id:" + callSid;
    }

    private static String contactKey(UUID tenantId, UUID contactId) {
        return "dialer:ring-first-contact:" + tenantId + ":" + contactId;
    }

    private static String triedKey(UUID tenantId, UUID contactId) {
        return "dialer:ring-first-tried:" + tenantId + ":" + contactId;
    }

    /** Places the customer's call; for a MOBILE agent without a ringing card in their browser. */
    CallSession placeCall(UUID tenantId, UUID agentId, Supplier<CallSession> call) {
        return isMobile(tenantId, agentId) ? WebOffer.suppressed(call) : call.get();
    }

    private boolean isMobile(UUID tenantId, UUID agentId) {
        try {
            return addressResolver.resolve(tenantId, agentId)
                    .map(address -> address.channel() == VoiceEndpoint.MOBILE).orElse(true);
        } catch (RuntimeException e) {
            log.warn("[DialerLegs] Nie udało się ustalić kanału agenta: agentId={}, error={}", agentId,
                    e.getMessage());
            return false; // shown in the browser rather than nowhere
        }
    }

    /**
     * Rings the phone of a MOBILE agent for a call just placed to the customer. A WEB agent: nothing. Never throws (the
     * customer's call exists).
     *
     * @param campaignId {@code null} for a callback without a campaign
     */
    void ring(UUID tenantId, UUID agentId, UUID contactId, String callSid, String customerNumber, UUID campaignId) {
        Optional<AgentVoiceAddress> address;
        try {
            address = addressResolver.resolve(tenantId, agentId);
        } catch (RuntimeException e) {
            // the channel is unknown: the call of a WEB agent must not be dropped for it
            log.error("[DialerLegs] Nie udało się ustalić kanału agenta - nie dzwonię na telefon: callId={}, "
                    + "agentId={}, error={}", callSid, agentId, e.getMessage(), e);
            return;
        }
        if (address.isPresent() && address.get().channel() != VoiceEndpoint.MOBILE) {
            return;
        }
        try {
            if (contactId == null) {
                telephony.hangupCall(callSid); // no contact, no conference for the phone to join
                return;
            }
            redis.opsForValue().set(markerKey(callSid), "1", STATE_TTL);
            redis.opsForValue().set(contactKey(tenantId, contactId),
                    callSid + "|" + (campaignId == null ? "" : campaignId), STATE_TTL);
            // only an instance from before BE-433 handling the hangup reads it (rolling deployment): it schedules the
            // return of the AFTER_CONTACT it writes
            afterContact.recordCallLeg(tenantId, agentId, callSid, true);

            RingFirstService.Decision decision = ringFirst.onDialerCall(tenantId, contactId, agentId,
                    queueName(tenantId, campaignId), customerNumber);
            switch (decision) {
                case DIALING, OUTCOME_UNKNOWN -> endLegIfCallOver(tenantId, contactId, callSid);
                case NO_DIAL_TARGET -> {
                    if (!passOn(tenantId, contactId, agentId, callSid, campaignId)) {
                        giveUp(tenantId, contactId);
                    }
                }
                case NOT_CREATED, TENANT_BLOCKED -> giveUp(tenantId, contactId);
                case NOT_APPLICABLE -> { // switched to WEB meanwhile
                    redis.delete(markerKey(callSid));
                    afterContact.recordCallLeg(tenantId, agentId, callSid, false);
                }
            }
        } catch (RuntimeException e) {
            log.error("[DialerLegs] Nie udało się zadzwonić na telefon agenta: callId={}, agentId={}, error={}",
                    callSid, agentId, e.getMessage(), e);
            giveUp(tenantId, contactId);
        }
    }

    @Override
    public void legAnswered(AgentLeg leg) {
        asTenant(leg.tenantId(), () -> {
            String state = leg.web() ? redis.opsForValue().get(contactKey(leg.tenantId(), leg.contactId())) : null;
            if (state != null) {
                // without the marker the dialer handler moves the agent to AFTER_CONTACT as for any web call
                redis.delete(markerKey(state.substring(0, state.indexOf('|'))));
            }
            openAgentStage(leg);
            return null;
        });
    }

    @Override
    public void endedLegAnswered(AgentLeg leg) {
        asTenant(leg.tenantId(), () -> {
            openAgentStage(leg);
            contactEvents.closeAgent(leg.contactId(), leg.tenantId()); // the conversation is over already
            return null;
        });
    }

    /** No assignAgent() runs for a server-dialled leg: the AGENT stage of whoever took the call. */
    private void openAgentStage(AgentLeg leg) {
        String name = userService.findAgentByIdAndTenantId(leg.agentId(), leg.tenantId())
                .map(u -> u.getFirstName() + " " + u.getLastName()).orElse("");
        contactEvents.openAgent(leg.contactId(), leg.tenantId(), leg.agentId(), name);
    }

    @Override
    public void webOfferCancelled(AgentLeg leg) {
        asTenant(leg.tenantId(), () -> {
            cancelWebOffer(leg);
            return null;
        });
    }

    private void cancelWebOffer(AgentLeg leg) {
        UUID tenantId = leg.tenantId();
        UUID agentId = leg.agentId();
        answerClaims.markOfferMissed(tenantId, agentId);
        // clicked "answer" = the browser set BUSY for a call that will never connect
        if (answerClaims.isAnswered(tenantId, agentId, leg.contactId().toString())) {
            try {
                userService.endMobileCall(agentId, tenantId, AppUser.UserStatus.AVAILABLE, Instant.now());
            } catch (RuntimeException e) {
                log.warn("[DialerLegs] Agent nie wrócił na AVAILABLE: agentId={}, error={}", agentId, e.getMessage());
            }
        }
        String state = redis.opsForValue().get(contactKey(tenantId, leg.contactId()));
        if (state != null) {
            withdraw(tenantId, leg.contactId(), agentId, state.substring(0, state.indexOf('|')), "CANCELED");
        }
    }

    @Override
    public boolean takeOver(AgentLeg ended) {
        return asTenant(ended.tenantId(), () -> takeOverAsTenant(ended));
    }

    private boolean takeOverAsTenant(AgentLeg ended) {
        UUID tenantId = ended.tenantId();
        UUID contactId = ended.contactId();
        String state = redis.opsForValue().get(contactKey(tenantId, contactId));
        if (state == null) {
            return false;
        }
        if (ended.web()) {
            withdraw(tenantId, contactId, ended.agentId(), state.substring(0, state.indexOf('|')),
                    ended.outcome() == null ? "CANCELED" : reason(ended));
        }
        String[] parts = state.split("\\|", -1);
        String callSid = parts[0];
        UUID campaignId = parts.length < 2 || parts[1].isEmpty() ? null : UUID.fromString(parts[1]);
        String lock = "dialer:ring-first-takeover:" + tenantId + ":" + contactId;
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(lock, "1", TAKEOVER_LOCK_TTL))) {
            throw new IllegalStateException("takeover of the call is already running");
        }
        try {
            boolean alreadyPassed = ringFirst.findCurrentAttempt(tenantId, contactId)
                    .map(current -> !current.attemptId().equals(ended.attemptId())).orElse(false);
            return alreadyPassed || passOn(tenantId, contactId, ended.agentId(), callSid, campaignId);
        } finally {
            redis.delete(lock);
        }
    }

    /** @return {@code false} when nobody is left */
    private boolean passOn(UUID tenantId, UUID contactId, UUID previousAgent, String callSid, UUID campaignId) {
        if (callOver(callSid)) {
            return true;
        }
        UUID owner = owner(tenantId, contactId);
        if (owner == null) {
            return false;
        }
        String tried = triedKey(tenantId, contactId);
        redis.opsForSet().add(tried, previousAgent.toString());
        redis.expire(tried, STATE_TTL);
        String queueName = queueName(tenantId, campaignId);

        // an interrupted takeover: the call was moved but its new agent never rung
        Set<UUID> candidates = new LinkedHashSet<>();
        if (!owner.equals(previousAgent)) {
            candidates.add(owner);
        }
        candidates.addAll(candidates(tenantId, campaignId, redis.opsForSet().members(tried)));

        for (UUID candidate : candidates) {
            if (!candidate.equals(owner) && !claim(tenantId, contactId, owner, candidate, callSid)) {
                continue;
            }
            if (candidate.equals(owner)) {
                moveCallState(callSid, candidate); // claimed by an interrupted takeover: claim() did not run now
            }
            owner = candidate;
            redis.opsForSet().add(tried, candidate.toString());
            if (callOver(callSid)) {
                return true; // the customer hung up meanwhile: the hangup releases everything
            }
            Optional<AgentVoiceAddress> address = addressResolver.resolve(tenantId, candidate);
            if (address.isEmpty()) {
                continue;
            }
            boolean web = address.get().channel() == VoiceEndpoint.WEB;
            redis.opsForValue().set(markerKey(callSid), "1", STATE_TTL);
            afterContact.recordCallLeg(tenantId, candidate, callSid, !web);
            CallSession session = telephony.getCallSession(callSid);
            if (web) {
                offerToBrowser(tenantId, contactId, session, candidate); // before the leg rings the browser
            }
            RingFirstService.Decision decision = ringFirst.onDialerTakeover(tenantId, contactId, candidate, queueName,
                    session.getTo());
            switch (decision) {
                case DIALING, OUTCOME_UNKNOWN -> {
                    log.info("[DialerLegs] Połączenie przejął inny agent: tenant={}, contactId={}, agentId={}, web={}",
                            tenantId, contactId, candidate, web);
                    endLegIfCallOver(tenantId, contactId, callSid);
                    return true;
                }
                // the coordinator gives the call up itself for a leg that certainly does not exist
                case NOT_CREATED, TENANT_BLOCKED -> {
                    return false;
                }
                case NO_DIAL_TARGET, NOT_APPLICABLE -> {
                    if (web) {
                        withdraw(tenantId, contactId, candidate, callSid, "UNREACHABLE");
                    }
                }
            }
        }
        return false;
    }

    /** Free agents able to take a phone call, eligible for the campaign, not tried yet; longest idle first. */
    private List<UUID> candidates(UUID tenantId, UUID campaignId, Set<String> tried) {
        List<UUID> available = inTransaction(tenantId, () -> jdbc.queryForList(
                "SELECT user_id FROM app_user WHERE tenant_id = ?::uuid AND role = 'AGENT' AND status = 'AVAILABLE'"
                        + " AND is_deleted = FALSE ORDER BY status_changed_at, user_id",
                UUID.class, tenantId.toString()));
        List<UUID> open = new ArrayList<>(available);
        open.removeIf(id -> tried != null && tried.contains(id.toString()));
        if (campaignId != null) {
            Campaign campaign = campaigns.findById(campaignId, tenantId).orElse(null);
            if (campaign == null) {
                return List.of();
            }
            if (!campaign.isAllAgents()) {
                open.retainAll(campaignAssignments.resolveEligibleAgentIds(campaignId, tenantId));
            }
        }
        if (!open.isEmpty()) {
            open.removeAll(eligibility.ineligibleForPhoneCall(tenantId, open));
        }
        return open;
    }

    /**
     * Moves the call to {@code to} under the per-agent lock shared with routing and the dialer, only if {@code to} is
     * still AVAILABLE and free of voice load and the call is still {@code from}'s.
     */
    private boolean claim(UUID tenantId, UUID contactId, UUID from, UUID to, String callSid) {
        return Boolean.TRUE.equals(inTransaction(tenantId, () -> {
            if (!AgentAssignmentLock.tryAcquire(jdbc, tenantId, to, agentLockTimeoutMs)) {
                return false;
            }
            Map<String, Object> row = jdbc.queryForMap(ProgressiveDialerServiceImpl.AGENT_STILL_FREE_SQL,
                    ProgressiveDialerServiceImpl.agentStillFreeParams(to, tenantId));
            if (!Boolean.TRUE.equals(row.get("available")) || Boolean.TRUE.equals(row.get("voice_busy"))) {
                return false;
            }
            int moved = jdbc.update("UPDATE contact c SET agent_id = ?::uuid, updated_at = NOW()"
                            + " WHERE c.contact_id = ?::uuid AND c.tenant_id = ?::uuid AND c.agent_id = ?::uuid AND "
                            + OccupiedSlot.VOICE_CONTACT_LOAD_SQL,
                    to.toString(), contactId.toString(), tenantId.toString(), from.toString());
            if (moved != 1) {
                return false;
            }
            jdbc.update("UPDATE campaign_contact SET dialing_agent_id = ?::uuid, updated_at = NOW()"
                            + " WHERE tenant_id = ?::uuid AND dialing_agent_id = ?::uuid AND status = 'DIALING'",
                    to.toString(), tenantId.toString(), from.toString());
            // before the commit, while the contact row is locked: nobody sees the new owner with the call state
            // still naming the old one. A failure here rolls back the database writes only, not what was already
            // written to Redis; the retry writes it again
            moveCallState(callSid, to);
            return true;
        }));
    }

    private UUID owner(UUID tenantId, UUID contactId) {
        List<UUID> owners = inTransaction(tenantId, () -> jdbc.queryForList(
                "SELECT agent_id FROM contact WHERE contact_id = ?::uuid AND tenant_id = ?::uuid",
                UUID.class, contactId.toString(), tenantId.toString()));
        return owners.isEmpty() ? null : owners.getFirst();
    }

    private String queueName(UUID tenantId, UUID campaignId) {
        if (campaignId == null) {
            return null;
        }
        List<String> names = inTransaction(tenantId, () -> jdbc.queryForList(
                "SELECT q.name FROM campaign c JOIN queue q ON q.queue_id = c.queue_id AND q.tenant_id = c.tenant_id"
                        + " WHERE c.campaign_id = ?::uuid AND c.tenant_id = ?::uuid",
                String.class, campaignId.toString(), tenantId.toString()));
        return names.isEmpty() ? null : names.getFirst();
    }

    /** The dialer's call state names the agent: the outcome of the call must release the right one. */
    private void moveCallState(String callSid, UUID agentId) {
        telephony.reassignCallAgent(callSid, agentId);
        String key = "dialer:call:" + callSid;
        String state = redis.opsForValue().get(key);
        if (state == null) {
            return;
        }
        String[] parts = state.split(",");
        if (parts.length == 4) {
            parts[2] = agentId.toString();
            redis.opsForValue().setIfPresent(key, String.join(",", parts), Duration.ofMinutes(30));
        }
    }

    /** The ringing card of the web agent, the same event the first agent of a call gets. */
    private void offerToBrowser(UUID tenantId, UUID contactId, CallSession session, UUID agentId) {
        try {
            events.publishOutbound(session.getCallId(), contactId, tenantId, agentId, session.getFrom(),
                    session.getTo());
        } catch (RuntimeException e) {
            log.warn("[DialerLegs] CALL_OUTBOUND nie opublikowany: contactId={}, error={}", contactId, e.getMessage());
        }
    }

    private void withdraw(UUID tenantId, UUID contactId, UUID agentId, String callSid, String reason) {
        try {
            broadcaster.sendToUser(agentId, WebSocketEvent.callOfferWithdrawn(tenantId, callSid, contactId, reason));
        } catch (RuntimeException e) {
            log.warn("[DialerLegs] CALL_OFFER_WITHDRAWN nie wysłany: agentId={}, error={}", agentId, e.getMessage());
        }
    }

    private static String reason(AgentLeg ended) {
        return switch (ended.outcome()) {
            case REJECTED -> "REJECTED";
            case NO_ANSWER -> ended.ringingAt() != null ? "NO_ANSWER" : "UNREACHABLE";
            case UNREGISTERED, FAILED -> "UNREACHABLE";
            default -> "CANCELED";
        };
    }

    private boolean callOver(String callSid) {
        try {
            CallSession session = telephony.getCallSession(callSid);
            return session.getStatus() == CallSession.CallStatus.ENDED || session.getEndedAt() != null;
        } catch (RuntimeException e) {
            return false; // unreadable = still going on
        }
    }

    /** The customer hung up while the leg was being created: the hangup did not see it yet. */
    private void endLegIfCallOver(UUID tenantId, UUID contactId, String callSid) {
        if (callOver(callSid)) {
            ringFirst.onCustomerHangup(tenantId, contactId);
        }
    }

    private void giveUp(UUID tenantId, UUID contactId) {
        if (contactId == null) {
            return;
        }
        try {
            telephony.abortOutboundCall(tenantId, contactId, true);
        } catch (RuntimeException e) {
            log.error("[DialerLegs] Nie udało się przerwać połączenia: contactId={}, error={}", contactId,
                    e.getMessage(), e);
            ringFirst.watchAbortRetry(tenantId, contactId);
        }
    }

    /**
     * The services called here check the thread's tenant, and Twilio webhooks / schedulers reach this class without
     * one: the leg's tenant for the duration of the work, then whatever the thread had before.
     */
    private static <T> T asTenant(UUID tenantId, Supplier<T> work) {
        TenantContext.Snapshot previous = TenantContext.snapshot();
        TenantContext.setTenantId(tenantId);
        try {
            return work.get();
        } finally {
            TenantContext.clear();
            TenantContext.restore(previous);
        }
    }

    private <T> T inTransaction(UUID tenantId, java.util.function.Supplier<T> work) {
        return transaction.execute(status -> {
            jdbc.execute("SELECT set_tenant_context(?::uuid)", (PreparedStatementCallback<Void>) ps -> {
                ps.setString(1, tenantId.toString());
                ps.execute();
                return null;
            });
            return work.get();
        });
    }
}
