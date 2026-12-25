/**
 * Server instants (FE-187). The backend writes an `Instant` as an ISO-8601 string, e.g.
 * `2026-11-04T10:15:30.123456Z`, both in REST and in STOMP / WebSocket frames (production
 * mapper: `write-dates-as-timestamps: false`). The numeric shape (epoch SECONDS as a JSON number
 * with up to 9 decimals, e.g. `1793787330.123456000`) was written by the pre-Jackson-3 STOMP
 * converter and is still accepted here for older payloads / defensive parsing.
 * Every consumer of a server date must go through these helpers so both shapes work; never call
 * `new Date(x)` on a `ServerInstant` (a number in seconds becomes January 1970).
 */
export type ServerInstant = string | number;

/**
 * Seconds-vs-milliseconds heuristic for numbers: |v| < 1e11 is epoch seconds. 1e11 seconds is the
 * year 5138, while 1e11 milliseconds is March 1973, so no realistic present-day instant is
 * ambiguous (seconds today are about 1.8e9, milliseconds about 1.8e12).
 */
const EPOCH_SECONDS_LIMIT = 1e11;

/** Purely numeric strings ("2026", "1793787330") are ambiguous: a year, seconds or ms? */
const NUMERIC_STRING = /^[+-]?\d+(\.\d+)?$/;

/**
 * Epoch milliseconds (integer, truncated like `Date.parse` does for ISO) of a server instant, or
 * null for anything that is not a usable instant. Never throws.
 *
 * Accepts: an ISO-8601 string (Date.parse semantics), an epoch-seconds number (fractions allowed),
 * an epoch-milliseconds number and a Date. A purely numeric STRING yields null: the backend never
 * sends one, and guessing would turn "2026" into 1970 instead of a year.
 */
export function parseServerInstant(value: ServerInstant | Date | null | undefined): number | null {
  if (value instanceof Date) {
    const t = value.getTime();
    return Number.isFinite(t) ? t : null;
  }
  if (typeof value === 'number') return numberToMs(value);
  if (typeof value !== 'string') return null;
  const text = value.trim();
  if (!text || NUMERIC_STRING.test(text)) return null;
  const ms = Date.parse(text);
  return Number.isNaN(ms) ? null : ms;
}

/** `Date` of a server instant, or null when it is not usable. */
export function toServerDate(value: ServerInstant | Date | null | undefined): Date | null {
  const ms = parseServerInstant(value);
  return ms === null ? null : new Date(ms);
}

function numberToMs(n: number): number | null {
  if (!Number.isFinite(n)) return null;
  if (Math.abs(n) >= EPOCH_SECONDS_LIMIT) return Math.floor(n);
  // Round to whole microseconds first: 1793787330.123 * 1000 is 1793787330122.9998 in floating
  // point and a plain floor would lose a millisecond. Math.round can differ from the truncation
  // Date.parse applies to ISO only below 1 microsecond; Java's Instant sends ns = 000 for the
  // microsecond clock, so a number and its ISO twin agree.
  return Math.floor(Math.round(n * 1e6) / 1000);
}
