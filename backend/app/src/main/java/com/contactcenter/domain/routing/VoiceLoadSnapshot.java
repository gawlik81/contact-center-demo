package com.contactcenter.domain.routing;

import com.contactcenter.domain.mobiledevice.MobileAgentState;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * BE-240 (NF4): the "agent holds a voice load" pre-filter of the routing engine (BE-230 S7), memoised for ONE routing
 * pass ({@code runRetryPass}) or one {@code routeContact} call.
 *
 * <p>Without it the engine ran the batch probe ({@code OccupiedSlot#VOICE_LOAD_AGENTS_SQL}: open PHONE contacts,
 * DIALING dialer records and PROCESSING callback reservations) on every {@code findBestAgent}, i.e. once per queued
 * contact. The snapshot remembers the verdict per agent: the probe is only asked about agents it has not seen yet,
 * so for a stable set of candidates it runs once per pass regardless of the number of contacts in the queue.
 *
 * <p>Scope: a single pass, a single thread, a single tenant - never shared across requests and never cached in
 * Redis/Caffeine. The verdict may be stale during a long pass; that is acceptable because it is only a pre-filter:
 * the per-agent advisory lock + {@code OccupiedSlot#VOICE_LOAD_EXISTS_SQL} at write time stays the guarantee.
 * Staleness in the dangerous direction (an agent that became busy after the probe) is narrowed by
 * {@link #markBusy}: the main case is a refusal ({@code AGENT_BUSY}) by the guard under the lock - the rest of the
 * pass then skips that agent instead of trying (and locking) it again. Marking the agent after a successful voice
 * assignment is only a safeguard: {@code RoutingServiceImpl} already skips further voice contacts of the pass
 * ({@code phoneAssigned}).
 */
public final class VoiceLoadSnapshot {

    private final Map<UUID, Boolean> busyByAgent = new HashMap<>();
    private int probeCount;
    /** BE-358: MOBILE-channel state per agent (empty = not a MOBILE agent), memoised like the voice-load verdict. */
    private final Map<UUID, java.util.Optional<MobileAgentState>> mobileByAgent = new HashMap<>();
    private int mobileProbeCount;
    /** BE-358: a failed MOBILE-state probe is remembered for the rest of the pass (no repeated query / WARN). */
    private RuntimeException mobileProbeFailure;
    private boolean mobileFailureReported;
    /** BE-358: the fallback "which of these are MOBILE-channel agents", memoised like the states (result or failure). */
    private final Map<UUID, Boolean> mobileChannelByAgent = new HashMap<>();
    private RuntimeException mobileChannelFailure;
    private boolean mobileChannelFailureReported;

    /**
     * @param agentIds candidate agents
     * @param probe    batch probe: given agents NOT yet known, returns those holding a voice load; an exception
     *                 propagates and nothing is memoised (the caller decides on fail-open)
     * @return the subset of {@code agentIds} currently considered busy
     */
    public Set<UUID> busyAmong(Collection<UUID> agentIds, Function<Collection<UUID>, Set<UUID>> probe) {
        Set<UUID> unknown = new HashSet<>();
        for (UUID agentId : agentIds) {
            if (!busyByAgent.containsKey(agentId)) {
                unknown.add(agentId);
            }
        }
        if (!unknown.isEmpty()) {
            Set<UUID> busy = probe.apply(unknown);
            probeCount++;
            Set<UUID> safeBusy = busy != null ? busy : Set.of();
            for (UUID agentId : unknown) {
                busyByAgent.put(agentId, safeBusy.contains(agentId));
            }
        }
        Set<UUID> result = new HashSet<>();
        for (UUID agentId : agentIds) {
            if (Boolean.TRUE.equals(busyByAgent.get(agentId))) {
                result.add(agentId);
            }
        }
        return result;
    }

    /** Records that the agent is busy with voice in this pass (guard refusal with AGENT_BUSY, or a voice assignment). */
    public void markBusy(UUID agentId) {
        busyByAgent.put(agentId, Boolean.TRUE);
    }

    /** Number of probe queries issued through this snapshot (observability and tests). */
    public int probeCount() {
        return probeCount;
    }

    /**
     * BE-358: the MOBILE-channel states of {@code agentIds} (WEB agents are absent from the result), asking the probe
     * only about agents not yet seen in this pass, so a pass over many queued contacts costs one probe for a stable
     * candidate set (RoutingPassVoiceLoadQueryCountTest). A successful answer is memoised per agent. A probe FAILURE is
     * memoised for the rest of the pass too: the exception is rethrown to every later caller without another query.
     */
    public Map<UUID, MobileAgentState> mobileStatesAmong(Collection<UUID> agentIds,
                                                         Function<Collection<UUID>, Map<UUID, MobileAgentState>> probe) {
        if (mobileProbeFailure != null) {
            throw mobileProbeFailure;
        }
        Set<UUID> unknown = new HashSet<>();
        for (UUID agentId : agentIds) {
            if (!mobileByAgent.containsKey(agentId)) {
                unknown.add(agentId);
            }
        }
        if (!unknown.isEmpty()) {
            Map<UUID, MobileAgentState> found;
            try {
                found = probe.apply(unknown);
            } catch (RuntimeException e) {
                mobileProbeFailure = e;
                mobileProbeCount++;
                throw e;
            }
            mobileProbeCount++;
            for (UUID agentId : unknown) {
                mobileByAgent.put(agentId, java.util.Optional.ofNullable(found == null ? null : found.get(agentId)));
            }
        }
        Map<UUID, MobileAgentState> result = new HashMap<>();
        for (UUID agentId : agentIds) {
            mobileByAgent.get(agentId).ifPresent(st -> result.put(agentId, st));
        }
        return result;
    }

    /**
     * BE-358: fallback after {@link #mobileStatesAmong} failed: which of {@code agentIds} are on the MOBILE voice
     * channel (a superset of the agents with a MOBILE state). Memoised per agent; a failure is memoised for the pass
     * and rethrown without another query.
     */
    public Set<UUID> mobileChannelAmong(Collection<UUID> agentIds, Function<Collection<UUID>, Set<UUID>> probe) {
        if (mobileChannelFailure != null) {
            throw mobileChannelFailure;
        }
        Set<UUID> unknown = new HashSet<>();
        for (UUID agentId : agentIds) {
            if (!mobileChannelByAgent.containsKey(agentId)) {
                unknown.add(agentId);
            }
        }
        if (!unknown.isEmpty()) {
            Set<UUID> found;
            try {
                found = probe.apply(unknown);
            } catch (RuntimeException e) {
                mobileChannelFailure = e;
                throw e;
            }
            for (UUID agentId : unknown) {
                mobileChannelByAgent.put(agentId, found != null && found.contains(agentId));
            }
        }
        Set<UUID> result = new HashSet<>();
        for (UUID agentId : agentIds) {
            if (Boolean.TRUE.equals(mobileChannelByAgent.get(agentId))) {
                result.add(agentId);
            }
        }
        return result;
    }

    /** True only the first time it is asked after a fallback failure (log / count once per pass). */
    public boolean firstMobileChannelFailureReport() {
        if (mobileChannelFailureReported) {
            return false;
        }
        mobileChannelFailureReported = true;
        return true;
    }

    /** True only the first time it is asked after a probe failure (so the caller logs it once per pass). */
    public boolean firstMobileFailureReport() {
        if (mobileFailureReported) {
            return false;
        }
        mobileFailureReported = true;
        return true;
    }

    /** Number of MOBILE-state probes issued through this snapshot (observability and tests). */
    public int mobileProbeCount() {
        return mobileProbeCount;
    }
}
