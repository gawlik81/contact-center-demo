/**
 * Why the server put the agent on BREAK after a ring-first call on the phone (BE-357):
 * `UserResponse.statusReason` and `AGENT_STATUS_CHANGED.statusReason`. Belongs to one status
 * period; absent for every other status change. Not the presence `reason` (auto-offline).
 */
export type AgentStatusReason = 'NO_ANSWER' | 'REJECTED' | 'UNREACHABLE';

const REASON_LABEL_KEYS: Record<AgentStatusReason, string> = {
  NO_ANSWER: 'agent.status.reason.NO_ANSWER',
  REJECTED: 'agent.status.reason.REJECTED',
  UNREACHABLE: 'agent.status.reason.UNREACHABLE',
};

/** Missing, null or a value this build does not know: no reason (never an empty or raw label). */
export function toStatusReason(value: unknown): AgentStatusReason | null {
  return typeof value === 'string' && Object.hasOwn(REASON_LABEL_KEYS, value)
    ? (value as AgentStatusReason)
    : null;
}

/** Translation key of the reason shown next to the status, only while that status is BREAK. */
export function statusReasonLabelKey(status: string, reason: unknown): string | null {
  const known = status === 'BREAK' ? toStatusReason(reason) : null;
  return known ? REASON_LABEL_KEYS[known] : null;
}
