import { useSyncExternalStore } from 'react';

import { acw } from './acw';
import type { AcwSnapshot } from './acw-store';

export { acw };

/** Pending after-contact work of the agent; re-renders on every change. */
export function useAcw(): AcwSnapshot {
  return useSyncExternalStore(acw.subscribe, acw.getSnapshot, acw.getSnapshot);
}
