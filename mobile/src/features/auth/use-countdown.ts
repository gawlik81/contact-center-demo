import { useEffect, useState } from 'react';

/**
 * Whole seconds left until `until` (epoch ms), ticking once a second; 0 when it passed or there is
 * no deadline. `from` is the clock reading taken when the deadline was set (an event handler), so
 * the first frame of a new deadline is right without reading the clock during render; later
 * readings come from timer callbacks (and the initial state). Stops at 0 and on unmount.
 */
export function useCountdown(
  until: number | null,
  from: number | null = null,
  now: () => number = Date.now,
): number {
  const [reading, setReading] = useState<{ until: number | null; at: number }>(() => ({
    until: null,
    at: now(),
  }));

  useEffect(() => {
    if (until === null) return;
    const tick = () => {
      const value = now();
      setReading({ until, at: value });
      return value;
    };
    // First reading right away (the deadline may be newer than the last tick).
    const first = setTimeout(tick, 0);
    const timer = setInterval(() => {
      if (tick() >= until) clearInterval(timer);
    }, 1000);
    return () => {
      clearTimeout(first);
      clearInterval(timer);
    };
  }, [until, now]);

  if (until === null) return 0;
  // A reading of an older deadline is not used for a new one when `from` is known (no stale frame
  // after a second 429); without `from`, the last reading until the first tick.
  const at = reading.until === until ? reading.at : (from ?? reading.at);
  return Math.max(0, Math.ceil((until - at) / 1000));
}

/** `m:ss` of a countdown, for the fixed-width timer next to the message. */
export function formatCountdown(seconds: number): string {
  const minutes = Math.floor(seconds / 60);
  const rest = seconds % 60;
  return `${minutes}:${String(rest).padStart(2, '0')}`;
}
