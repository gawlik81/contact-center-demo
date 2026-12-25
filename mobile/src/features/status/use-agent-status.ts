import { useSyncExternalStore } from 'react';

import { realtime } from '@/services/realtime/realtime';
import type { RealtimeState } from '@/services/realtime';

import { agentStatus } from './agent-status';
import type { AgentStatusSnapshot } from './agent-status-store';

export { agentStatus };

/** The agent's status; re-renders on every change. */
export function useAgentStatus(): AgentStatusSnapshot {
  return useSyncExternalStore(agentStatus.subscribe, agentStatus.getSnapshot);
}

/** State of the live connection for the screen (a drop shows after 1.5 s). */
export function useRealtimeState(): RealtimeState {
  return useSyncExternalStore(realtime.subscribe, realtime.getDisplayState);
}
