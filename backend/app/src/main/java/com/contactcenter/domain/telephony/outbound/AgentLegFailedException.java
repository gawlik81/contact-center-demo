package com.contactcenter.domain.telephony.outbound;

import com.contactcenter.domain.exception.InvalidOperationException;

/**
 * BE-360: the customer's call was placed but the agent's phone could not be rung, so the call was given up. HTTP 409
 * with {@code error=AGENT_LEG_FAILED}. A call DID happen: an {@code Idempotency-Key} is not released by it.
 */
public class AgentLegFailedException extends InvalidOperationException {

    public AgentLegFailedException() {
        super("AGENT_LEG_FAILED", "Nie udało się zadzwonić na telefon agenta - połączenie zostało przerwane");
    }
}
