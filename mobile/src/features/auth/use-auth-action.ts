import { useCallback, useRef, useState } from 'react';

import type { AuthFailure } from './auth-failure';
import { useCountdown } from './use-countdown';

/**
 * Busy flag, last failure and the 429 countdown of one sign-in screen. `run` ignores a second
 * press while an action is in flight (a ref, so two taps in the same frame cannot both pass) and
 * while the countdown runs.
 */
export function useAuthAction() {
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<{ value: AuthFailure; at: number } | null>(null);
  const inFlight = useRef(false);
  const current = failure?.value ?? null;
  const retryAt = current?.kind === 'rateLimited' ? current.retryAt : null;
  // Counted from the moment the failure arrived: a second 429 starts from its own value.
  const secondsLeft = useCountdown(retryAt, failure?.at ?? null);
  const locked = retryAt !== null && secondsLeft > 0;

  const run = useCallback(
    async (action: () => Promise<void>, describe: (error: unknown) => AuthFailure) => {
      if (inFlight.current || locked) return;
      inFlight.current = true;
      setBusy(true);
      setFailure(null);
      try {
        await action();
      } catch (error) {
        const next = describe(error);
        setFailure(next.kind === 'silent' ? null : { value: next, at: Date.now() });
      } finally {
        inFlight.current = false;
        setBusy(false);
      }
    },
    [locked],
  );

  const clearFailure = useCallback(() => setFailure(null), []);

  return { busy, failure: current, locked, secondsLeft, run, clearFailure };
}
