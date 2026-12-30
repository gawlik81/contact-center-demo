package com.contactcenter.domain.telephony.ringfirst;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Test double of {@link AgentLegStore} with the same compare-and-set contract as the Redis one. */
public class InMemoryAgentLegStore implements AgentLegStore {

    private final Map<UUID, AgentLeg> legs = new ConcurrentHashMap<>();
    private final Map<String, UUID> byContact = new ConcurrentHashMap<>();

    @Override
    public void create(AgentLeg leg) {
        legs.put(leg.attemptId(), leg.toBuilder().version(0).build());
        byContact.put(leg.tenantId() + ":" + leg.contactId(), leg.attemptId());
    }

    @Override
    public Optional<AgentLeg> find(UUID attemptId) {
        return Optional.ofNullable(legs.get(attemptId));
    }

    @Override
    public Optional<AgentLeg> findCurrentByContact(UUID tenantId, UUID contactId) {
        UUID id = byContact.get(tenantId + ":" + contactId);
        return id == null ? Optional.empty() : find(id);
    }

    @Override
    public synchronized boolean compareAndSet(long expectedVersion, AgentLeg next) {
        AgentLeg current = legs.get(next.attemptId());
        if (current == null || current.version() != expectedVersion) {
            return false;
        }
        legs.put(next.attemptId(), next.toBuilder().version(expectedVersion + 1).build());
        return true;
    }

    private final Map<OutboundWatch, java.time.Instant> watched = new ConcurrentHashMap<>();

    @Override
    public void watchOutbound(OutboundWatch watch, java.time.Instant dueAt) {
        watched.put(watch, dueAt);
    }

    @Override
    public java.util.List<OutboundWatch> dueOutbound(java.time.Instant now, int limit) {
        return watched.entrySet().stream().filter(e -> !e.getValue().isAfter(now))
                .sorted(Map.Entry.comparingByValue()).limit(limit).map(Map.Entry::getKey).toList();
    }

    @Override
    public void unwatchOutbound(OutboundWatch watch) {
        watched.remove(watch);
        failures.remove(watch);
    }

    private final Map<OutboundWatch, Integer> failures = new ConcurrentHashMap<>();

    @Override
    public int countOutboundFailure(OutboundWatch watch) {
        return failures.merge(watch, 1, Integer::sum);
    }

    /** Simulates a lost record (TTL expiry / Redis flush): both the attempt and the contact pointer disappear. */
    public void lose(UUID attemptId) {
        legs.remove(attemptId);
        byContact.values().removeIf(attemptId::equals);
    }
}
