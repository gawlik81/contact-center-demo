package com.contactcenter.domain.telephony.ringfirst;

/**
 * A created agent leg.
 *
 * @param legSid          provider SID of the leg
 * @param customerCallSid SID of the customer's call the leg belongs to (the telephony session id)
 */
public record AgentLegHandle(String legSid, String customerCallSid) {
}
