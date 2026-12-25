import { session, sessionCleanup } from '@/services/auth/session';
import { reactNativeAppState, reactNativeNetwork, realtime } from '@/services/realtime/realtime';

import { AgentStatusStore } from './agent-status-store';

/** The signed-in agent's status; started and stopped by the root layout with `realtime`. */
export const agentStatus = new AgentStatusStore({
  http: () => session.client,
  session,
  realtime,
  appState: reactNativeAppState,
  network: reactNativeNetwork,
});

// Nothing of the last agent outlives the session, also if the store missed the state change.
sessionCleanup.register(() => agentStatus.reset());

/** Starts the live connection and the status store; returns their stop (root layout effect). */
export function startLiveStatus(): () => void {
  agentStatus.start();
  realtime.start();
  return () => {
    realtime.stop();
    agentStatus.stop();
  };
}
