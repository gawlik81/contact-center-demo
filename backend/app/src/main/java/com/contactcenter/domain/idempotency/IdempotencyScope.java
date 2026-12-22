package com.contactcenter.domain.idempotency;

import java.util.UUID;

/**
 * Identity of one idempotent request (BE-391): the key is unique per tenant + user + operation, so that another
 * tenant's or agent's identical key never collides.
 *
 * @param operation   name of the operation, e.g. {@code EMAIL_OUTBOUND} (later {@code SMS_OUTBOUND}), max 64 chars
 * @param key         the client's {@code Idempotency-Key}, 1..255 printable ASCII characters
 * @param requestHash fingerprint of the request, see {@link IdempotencyService#fingerprint(Object)}
 */
public record IdempotencyScope(UUID tenantId, UUID userId, String operation, String key, String requestHash) {

    public static final int MAX_KEY_LENGTH = 255;

    public IdempotencyScope {
        if (tenantId == null || userId == null || operation == null || operation.isBlank()
                || operation.length() > 64 || requestHash == null) {
            throw new IllegalArgumentException("Incomplete idempotency scope");
        }
        if (key == null || key.isEmpty() || key.length() > MAX_KEY_LENGTH || !key.chars().allMatch(c -> c >= 0x21 && c <= 0x7E)) {
            throw new IllegalArgumentException("Idempotency key must be 1.." + MAX_KEY_LENGTH + " printable ASCII characters");
        }
    }
}
