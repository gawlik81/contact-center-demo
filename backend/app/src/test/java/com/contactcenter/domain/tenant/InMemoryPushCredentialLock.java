package com.contactcenter.domain.tenant;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Test double of {@link PushCredentialLock} with the same contract as the Redis one (SET NX, owner-checked release). */
class InMemoryPushCredentialLock implements PushCredentialLock {

    private final ConcurrentMap<String, String> held = new ConcurrentHashMap<>();
    /** When set, every acquire fails like an unavailable Redis. */
    volatile boolean unavailable;

    @Override
    public Optional<String> tryAcquire(String accountSid) {
        if (unavailable) {
            throw new IllegalStateException("redis down");
        }
        String token = UUID.randomUUID().toString();
        return held.putIfAbsent(accountSid, token) == null ? Optional.of(token) : Optional.empty();
    }

    @Override
    public void release(String accountSid, String token) {
        held.remove(accountSid, token);
    }

    boolean isHeld(String accountSid) {
        return held.containsKey(accountSid);
    }
}
