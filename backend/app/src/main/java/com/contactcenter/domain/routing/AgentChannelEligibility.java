package com.contactcenter.domain.routing;

import com.contactcenter.domain.contact.ContactChannels;
import com.contactcenter.domain.mobiledevice.MobileAgentState;
import com.contactcenter.domain.mobiledevice.MobileDeviceService;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * BE-358: the ONE policy point answering "may this agent be offered a contact of this channel right now", for agents
 * whose voice channel is {@code MOBILE} (EPIC-36). WEB agents are always eligible here (their other filters live in
 * the engine).
 *
 * <p>Rules for a MOBILE agent:
 * <ul>
 *   <li><b>EMAIL / social (async) contacts: never.</b> Owner decision 2026-12-28 (question 12): for now the phone app
 *       handles voice only, even when the agent also has the web panel open. A possible later extension is "allow
 *       when the web panel is open"; it belongs in {@link #canTake(String, MobileAgentState)} and nowhere else.</li>
 *   <li><b>Voice (PHONE): only with a reachable device</b>, i.e. an active device with a live session seen within
 *       the tenant's silence limit. Otherwise the agent would be assigned and fail later with
 *       {@code NO_DIAL_TARGET} (BE-355/356). Liveness comes from the database ({@code findMobileAgentStates}), never
 *       from the {@code voice_endpoint} column alone and never from a Twilio registration (O1 of BE-352: a Voice
 *       token lives 3600 s and cannot be revoked).</li>
 * </ul>
 *
 * <p>Cost: one batch statement for all candidates, memoised per routing pass in {@link VoiceLoadSnapshot} (a failure
 * too: one query and one WARN per pass).
 *
 * <p>On a read error of the device states: voice is FAIL-OPEN (a wrong assignment is caught later:
 * {@code NO_DIAL_TARGET} plus the monitor re-queue the contact). EMAIL / social has no such safety net (a MOBILE agent
 * would hold an e-mail they cannot see), so it falls back to the cheaper {@code findMobileChannelUserIds} and excludes
 * only the MOBILE-channel agents (web agents keep getting contacts); only when that fallback fails too it is
 * FAIL-CLOSED for the pass (every candidate ineligible, the contact stays QUEUED for the next pass). Both failures are
 * memoised per pass and counted in {@value #METRIC_READ_FAILURES}{@code {scope=states|fallback}}.
 */
@Slf4j
@Component
public class AgentChannelEligibility {

    static final String METRIC_READ_FAILURES = "routing.channel_eligibility.read_failures";

    private final MobileDeviceService mobileDevices;
    private final MeterRegistry meters;

    public AgentChannelEligibility(MobileDeviceService mobileDevices, MeterRegistry meters) {
        this.mobileDevices = mobileDevices;
        this.meters = meters;
    }

    /**
     * The policy (pure). {@code mobile == null} = the agent is not on the MOBILE channel = no restriction here.
     */
    static boolean canTake(String contactChannel, MobileAgentState mobile) {
        if (mobile == null) {
            return true;
        }
        if (ContactChannels.isAsync(contactChannel)) {
            return false; // owner decision 2026-12-28: no EMAIL / social for a MOBILE agent
        }
        return mobile.reachable();
    }

    /** Async fallback: exclude only the MOBILE-channel agents; fail closed (all candidates) if that read fails too. */
    private Set<UUID> mobileChannelOrAll(UUID tenantId, Collection<UUID> agentIds, VoiceLoadSnapshot snapshot) {
        try {
            return snapshot != null
                    ? snapshot.mobileChannelAmong(agentIds, ids -> mobileDevices.findMobileChannelUserIds(tenantId, ids))
                    : mobileDevices.findMobileChannelUserIds(tenantId, agentIds).stream()
                            .filter(agentIds::contains).collect(java.util.stream.Collectors.toSet());
        } catch (Exception e) {
            if (snapshot == null || snapshot.firstMobileChannelFailureReport()) {
                meters.counter(METRIC_READ_FAILURES, "scope", "fallback").increment();
                log.warn("[AgentChannelEligibility] Fallback kanalu MOBILE tez nieudany (tenant={}): {} - kontakt async "
                        + "czeka na kolejny przebieg", tenantId, e.getMessage());
            }
            return Set.copyOf(agentIds);
        }
    }

    /** BE-433: {@link #ineligibleAmong} for a phone call, for callers outside routing. */
    public Set<UUID> ineligibleForPhoneCall(UUID tenantId, Collection<UUID> agentIds) {
        return ineligibleAmong(tenantId, "PHONE", agentIds, null);
    }

    /** BE-433: {@link #ineligibleAmong} for one agent and a phone call (dialer, scheduled callbacks). */
    public boolean canTakePhoneCall(UUID tenantId, UUID agentId) {
        return ineligibleAmong(tenantId, "PHONE", java.util.List.of(agentId), null).isEmpty();
    }

    /**
     * @return the subset of {@code agentIds} that must NOT be offered a contact of {@code contactChannel}
     */
    Set<UUID> ineligibleAmong(UUID tenantId, String contactChannel, Collection<UUID> agentIds,
                              VoiceLoadSnapshot snapshot) {
        if (agentIds.isEmpty()) {
            return Set.of();
        }
        Map<UUID, MobileAgentState> states;
        try {
            states = snapshot != null
                    ? snapshot.mobileStatesAmong(agentIds, ids -> mobileDevices.findMobileAgentStates(tenantId, ids))
                    : mobileDevices.findMobileAgentStates(tenantId, agentIds);
        } catch (Exception e) {
            boolean async = ContactChannels.isAsync(contactChannel);
            if (snapshot == null || snapshot.firstMobileFailureReport()) {
                meters.counter(METRIC_READ_FAILURES, "scope", "states").increment();
                log.warn("[AgentChannelEligibility] Nie mozna odczytac stanu agentow mobilnych (tenant={}): {} - {}",
                        tenantId, e.getMessage(), async ? "fallback: tylko agenci kanalu MOBILE pomijani"
                                : "glos bez filtra (fail-open)");
            }
            return async ? mobileChannelOrAll(tenantId, agentIds, snapshot) : Set.of();
        }
        Set<UUID> ineligible = new HashSet<>();
        for (Map.Entry<UUID, MobileAgentState> e : states.entrySet()) {
            if (!canTake(contactChannel, e.getValue())) {
                ineligible.add(e.getKey());
            }
        }
        if (!ineligible.isEmpty()) {
            log.debug("[AgentChannelEligibility] Pominieci agenci mobilni dla kanalu {}: {}", contactChannel,
                    ineligible.size());
        }
        return ineligible;
    }
}
