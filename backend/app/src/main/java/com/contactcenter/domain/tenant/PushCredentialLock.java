package com.contactcenter.domain.tenant;

import java.util.Optional;

/**
 * Mutual exclusion of Push Credential provisioning per TARGET Twilio account (BE-351 review M1). Twilio does not enforce
 * unique friendly names, so "find, then create" must not run twice at once for the same account (two SUPER_ADMINs, a
 * double click, two instances) or the account ends up with duplicate credentials.
 */
interface PushCredentialLock {

    /**
     * Tries to take the lock without waiting.
     *
     * @return the owner token to release with, or empty when somebody else holds it
     * @throws RuntimeException when the lock store is unavailable (the caller must fail closed)
     */
    Optional<String> tryAcquire(String accountSid);

    /** Releases the lock only when {@code token} still owns it (an expired lock re-taken by another owner stays). */
    void release(String accountSid, String token);
}
