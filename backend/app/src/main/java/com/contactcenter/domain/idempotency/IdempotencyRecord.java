package com.contactcenter.domain.idempotency;

import java.util.Map;

/**
 * A stored idempotency key.
 *
 * @param ageSeconds seconds since the last state change, measured by the database clock (several instances)
 */
record IdempotencyRecord(String requestHash, State state, Map<String, String> responseRef, double ageSeconds) {

    enum State { IN_PROGRESS, COMPLETED, OUTCOME_UNKNOWN }
}
