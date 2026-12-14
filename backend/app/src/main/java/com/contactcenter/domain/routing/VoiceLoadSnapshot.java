package com.contactcenter.domain.routing;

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
}
