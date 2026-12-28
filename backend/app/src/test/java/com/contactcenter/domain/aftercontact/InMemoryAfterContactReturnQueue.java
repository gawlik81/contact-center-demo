package com.contactcenter.domain.aftercontact;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** In-memory {@link AfterContactReturnQueue} for tests that do not need a real Redis. */
public class InMemoryAfterContactReturnQueue implements AfterContactReturnQueue {

    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final Map<String, String> phoneLegMarks = new LinkedHashMap<>();
    private RuntimeException scheduleFailure;

    private static String key(UUID tenantId, UUID agentId, Instant since) {
        return tenantId + "|" + agentId + "|" + since;
    }

    private static String markKey(UUID tenantId, UUID agentId) {
        return tenantId + "|" + agentId;
    }

    /** The next {@link #schedule} fails with this exception (one shot): simulates Redis being down. */
    public void failNextSchedule(RuntimeException failure) {
        this.scheduleFailure = failure;
    }

    public List<Entry> all() {
        return List.copyOf(entries.values());
    }

    @Override
    public void schedule(UUID tenantId, UUID agentId, Instant since, Instant dueAt) {
        if (scheduleFailure != null) {
            RuntimeException f = scheduleFailure;
            scheduleFailure = null;
            throw f;
        }
        entries.put(key(tenantId, agentId, since), new Entry(tenantId, agentId, since, dueAt));
    }

    @Override
    public void cancel(UUID tenantId, UUID agentId, Instant since) {
        entries.remove(key(tenantId, agentId, since));
    }

    @Override
    public List<Entry> due(Instant now, int limit) {
        List<Entry> due = new ArrayList<>(entries.values().stream().filter(e -> !e.dueAt().isAfter(now))
                .sorted(Comparator.comparing(Entry::dueAt)).toList());
        return due.size() > limit ? due.subList(0, limit) : due;
    }

    @Override
    public void remove(Entry entry) {
        entries.remove(key(entry.tenantId(), entry.agentId(), entry.since()));
    }

    @Override
    public void retryLater(Entry entry, Instant retryAt) {
        entries.computeIfPresent(key(entry.tenantId(), entry.agentId(), entry.since()),
                (k, e) -> new Entry(e.tenantId(), e.agentId(), e.since(), retryAt));
    }

    @Override
    public void markCallLeg(UUID tenantId, UUID agentId, String callId, boolean mobile) {
        if (mobile && callId != null) {
            phoneLegMarks.put(markKey(tenantId, agentId), callId);
        } else {
            phoneLegMarks.remove(markKey(tenantId, agentId));
        }
    }

    @Override
    public boolean consumeMobileCallMark(UUID tenantId, UUID agentId, String callId) {
        if (callId == null || !callId.equals(phoneLegMarks.get(markKey(tenantId, agentId)))) {
            return false;
        }
        phoneLegMarks.remove(markKey(tenantId, agentId));
        return true;
    }
}
