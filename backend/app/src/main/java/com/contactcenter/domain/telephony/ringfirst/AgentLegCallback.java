package com.contactcenter.domain.telephony.ringfirst;

import java.util.UUID;

/**
 * One status callback of an agent leg, already parsed (BE-356).
 *
 * @param tenantId   tenant from the (signed) callback URL
 * @param attemptId  attempt id from the (signed) callback URL
 * @param callSid    provider SID of the leg that reported
 * @param callStatus provider status: {@code queued}, {@code initiated}, {@code ringing}, {@code in-progress},
 *                   {@code completed}, {@code busy}, {@code no-answer}, {@code failed}, {@code canceled}
 * @param sequence   provider {@code SequenceNumber} (ordering); {@code null} when absent
 * @param sipCode    provider {@code SipResponseCode}; {@code null} when absent
 */
public record AgentLegCallback(UUID tenantId, UUID attemptId, String callSid, String callStatus, Long sequence,
                               Integer sipCode) {
}
