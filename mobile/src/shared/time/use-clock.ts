import { useEffect, useState } from 'react';

/**
 * Device time that ticks every `tickMs` while `active` (e.g. the screen is focused). Back to
 * active, it catches up at once: the clock did not tick while it was inactive.
 */
export function useClock(active: boolean, tickMs: number): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    if (!active) return;
    const catchUp = setTimeout(() => setNow(Date.now()), 0);
    const timer = setInterval(() => setNow(Date.now()), tickMs);
    return () => {
      clearTimeout(catchUp);
      clearInterval(timer);
    };
  }, [active, tickMs]);
  return now;
}
