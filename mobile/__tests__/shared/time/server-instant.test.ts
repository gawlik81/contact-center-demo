// Port of frontend/src/app/core/utils/server-instant.spec.ts (Vitest -> Jest). The golden values
// are those of frontend/src/app/core/utils/ws-golden-fixtures.ts (backend golden WS frames).
import { parseServerInstant, toServerDate } from '@/shared/time/server-instant';

const GOLDEN = {
  /** Every event's `timestamp`. */
  timestamp: 1793787330.123456,
  statusSinceReason: 1793787330.123456,
  statusSinceAfterContact: 1793787330.5,
  /** contact-message-received.json `receivedAt`. */
  receivedAt: 1793787329.000123,
  /** queue-agent-update.json `waitingSince` (first item). */
  waitingSince: 1793787240.25,
  lastContactStartedAt: [1793692800.25, 1793363445],
} as const;

const GOLDEN_MS = {
  statusSinceReason: 1793787330123,
  receivedAt: 1793787329000,
} as const;

const GOLDEN_STATUS_SINCE = GOLDEN.statusSinceAfterContact;
const GOLDEN_TIMESTAMP = GOLDEN.timestamp;
const GOLDEN_WAITING_SINCE = GOLDEN.waitingSince;

describe('parseServerInstant (FE-187)', () => {
  it('parses an ISO-8601 string, also with fractional seconds beyond milliseconds', () => {
    expect(parseServerInstant('2026-11-04T10:15:30Z')).toBe(Date.parse('2026-11-04T10:15:30Z'));
    expect(parseServerInstant('2026-11-04T10:15:30.123456Z')).toBe(
      Date.parse('2026-11-04T10:15:30.123Z'),
    );
  });

  it('treats a number below 1e11 as epoch SECONDS (WS format) and keeps the fraction', () => {
    expect(parseServerInstant(GOLDEN_STATUS_SINCE)).toBe(1793787330500);
    expect(parseServerInstant(GOLDEN_WAITING_SINCE)).toBe(1793787240250);
    expect(parseServerInstant(GOLDEN_TIMESTAMP)).toBe(1793787330123);
    expect(parseServerInstant(1793787330.123)).toBe(1793787330123);
    expect(parseServerInstant(1793787330)).toBe(1793787330000);
  });

  it('treats a number at or above 1e11 as epoch MILLISECONDS', () => {
    expect(parseServerInstant(1793787330500)).toBe(1793787330500);
    expect(parseServerInstant(1793787330500.7)).toBe(1793787330500);
  });

  it('parses the golden 9-decimal values (statusSince, receivedAt, lastContacts)', () => {
    expect(parseServerInstant(GOLDEN.statusSinceReason)).toBe(GOLDEN_MS.statusSinceReason);
    expect(parseServerInstant(GOLDEN.receivedAt)).toBe(GOLDEN_MS.receivedAt);
    expect(parseServerInstant(Number('1793787330.123456000'))).toBe(1793787330123);
    expect(parseServerInstant(GOLDEN.lastContactStartedAt[0])).toBe(1793692800250);
    expect(parseServerInstant(GOLDEN.lastContactStartedAt[1])).toBe(1793363445000);
  });

  it('the same moment as seconds, milliseconds and ISO gives one value', () => {
    const iso = new Date(1793787330500).toISOString();
    expect(parseServerInstant(1793787330.5)).toBe(parseServerInstant(iso));
    expect(parseServerInstant(1793787330500)).toBe(parseServerInstant(iso));
  });

  it('rejects a purely numeric string: "2026" must not become 1970', () => {
    for (const s of ['2026', '1793787330', '1793787330.500000000', '1793787330500', ' 42 ', '-1']) {
      expect([s, parseServerInstant(s)]).toEqual([s, null]);
    }
    // ISO strings that merely start with digits are still fine
    expect(parseServerInstant('2026-11-04')).toBe(Date.parse('2026-11-04'));
  });

  it('accepts a valid Date', () => {
    expect(parseServerInstant(new Date(1793787330500))).toBe(1793787330500);
    expect(parseServerInstant(new Date(NaN))).toBeNull();
  });

  it('returns null for absent, empty and garbage input without throwing', () => {
    for (const bad of [
      null,
      undefined,
      NaN,
      Infinity,
      -Infinity,
      '',
      '   ',
      'not-a-date',
      '2026-13-45T99:99:99Z',
      {},
      [],
      true,
      () => 1,
    ]) {
      expect([String(bad), parseServerInstant(bad as never)]).toEqual([String(bad), null]);
    }
  });
});

describe('toServerDate (FE-187)', () => {
  it('returns a Date for every accepted shape and null otherwise', () => {
    expect(toServerDate(GOLDEN_STATUS_SINCE)?.toISOString()).toBe('2026-11-04T10:15:30.500Z');
    expect(toServerDate('2026-11-04T10:15:30.500Z')?.getTime()).toBe(1793787330500);
    expect(toServerDate(null)).toBeNull();
    expect(toServerDate('garbage')).toBeNull();
  });
});
