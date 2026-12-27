package com.contactcenter.domain.telephony.ringfirst;

import java.time.Instant;
import java.util.UUID;

/**
 * Published (Spring application event) when a ring-first attempt ends before the agent took the call, or ends at all.
 * This is the extension point for BE-357 (no answer / rejection: back to {@code QUEUED} with the agent excluded, agent
 * to {@code BREAK}) and BE-416 (campaign records): BE-356 itself only records the outcome and never re-routes.
 *
 * @param ringed whether the phone ever rang ({@code ringing} seen); {@code false} + {@code NO_ANSWER} is the
 *               "unreachable phone" signal of BE-400
 */
public record AgentLegEndedEvent(UUID tenantId, UUID contactId, UUID agentId, UUID attemptId, String legSid,
                                 AgentLegOutcome outcome, boolean ringed, Instant endedAt) {
}
