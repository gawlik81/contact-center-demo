package com.contactcenter.domain.telephony.ringfirst;

/**
 * What the provider reports for an agent leg when it is fetched by SID for reconciliation (BE-357).
 *
 * @param status the provider call status: {@code queued}, {@code ringing}, {@code in-progress}, {@code completed},
 *               {@code busy}, {@code no-answer}, {@code failed}, {@code canceled}
 */
public record AgentLegSnapshot(String status) {
}
