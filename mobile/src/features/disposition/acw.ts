import { session } from '@/services/auth/session';
import { reactNativeAppState, realtime } from '@/services/realtime/realtime';
import { agentStatus } from '@/features/status/agent-status';
import { voiceRegistration } from '@/features/voice/voice';

import { AcwStore } from './acw-store';

/**
 * The signed-in agent's after-contact work (MOB-009); started and stopped by the root layout with
 * the live status. Wiped at every session end through `sessionCleanup` (`@/bootstrap/session-data`).
 */
export const acw = new AcwStore({
  http: () => session.client,
  session,
  realtime,
  appState: reactNativeAppState,
  agentStatus,
  // MOB-010: AVAILABLE after a save only when this phone takes the calls, else BREAK.
  readyForCalls: () => voiceRegistration.readyForCalls(),
});
