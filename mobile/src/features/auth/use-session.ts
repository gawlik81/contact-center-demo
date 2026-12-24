import { useSyncExternalStore } from 'react';

import type { SessionState } from '@/services/auth';
import { session } from '@/services/auth/session';

export { session };

/** The current session state; re-renders on every change. */
export function useSession(): SessionState {
  return useSyncExternalStore(session.subscribe, session.getState, session.getState);
}
