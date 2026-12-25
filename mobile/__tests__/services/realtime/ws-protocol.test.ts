import {
  DEDUPE_MAX_ENTRIES,
  DEDUPE_WINDOW_MS,
  EventDeduper,
  classifyCloseReason,
  classifyStompError,
  computeReconnectDelay,
  computeTokenReconnectDelay,
  parseWsEvent,
  userEventsTopic,
  wsEventDedupeKey,
  wsUrlOf,
} from '@/services/realtime/ws-protocol';
import type { WsEvent } from '@/shared/models';

describe('ws-protocol', () => {
  it('builds the /ws-native address from the API origin', () => {
    expect(wsUrlOf('http://localhost:8080')).toBe('ws://localhost:8080/ws-native');
    expect(wsUrlOf('https://api.example.com/')).toBe('wss://api.example.com/ws-native');
    expect(() => wsUrlOf('ftp://example.com')).toThrow();
  });

  it('subscribes to the user topic only', () => {
    expect(userEventsTopic('u-1')).toBe('/topic/user/u-1/events');
  });

  it('backs off 1 s, 2 s, 4 s … up to 30 s, with equal jitter', () => {
    const low = (attempt: number) => computeReconnectDelay(attempt, () => 0);
    const high = (attempt: number) => computeReconnectDelay(attempt, () => 1);

    expect([0, 1, 2, 3, 4, 5, 6].map(high)).toEqual([
      1_000, 2_000, 4_000, 8_000, 16_000, 30_000, 30_000,
    ]);
    expect([0, 1, 2, 5].map(low)).toEqual([500, 1_000, 2_000, 15_000]);
  });

  it('spreads the token reconnect over 0-3 s', () => {
    expect(computeTokenReconnectDelay(() => 0)).toBe(0);
    expect(computeTokenReconnectDelay(() => 1)).toBe(3_000);
  });

  it.each([
    ['WS_FORBIDDEN', 'FORBIDDEN'],
    ['WS_TOKEN_EXPIRED', 'TOKEN'],
    ['WS_TOKEN_INVALID', 'TOKEN'],
    ['WS_TOKEN_MISSING', 'TOKEN'],
    ['AUTH_INCOMPLETE', 'INCOMPLETE'],
    ['WS_NO_SESSION', 'OTHER'],
    ['WS_INTERNAL', 'OTHER'],
    ['SOMETHING_NEW', 'OTHER'],
  ])('classifies the ERROR code %s as %s', (code, kind) => {
    expect(classifyStompError({ headers: { code, message: 'ignored' } })).toBe(kind);
  });

  it('never reads the ERROR message, and treats a missing code as transient', () => {
    expect(classifyStompError({ headers: { message: 'WS_FORBIDDEN' } })).toBe('OTHER');
    expect(classifyStompError({})).toBe('OTHER');
  });

  it('reads a close reason only when it is exactly a known code', () => {
    expect(classifyCloseReason('WS_TOKEN_EXPIRED')).toBe('TOKEN');
    expect(classifyCloseReason(' WS_FORBIDDEN ')).toBe('FORBIDDEN');
    expect(classifyCloseReason('Going away')).toBeNull();
    expect(classifyCloseReason('constructor')).toBeNull();
    expect(classifyCloseReason('')).toBeNull();
    expect(classifyCloseReason(undefined)).toBeNull();
  });

  it('parses event bodies and lets unknown types through', () => {
    expect(parseWsEvent('{"eventType":"X","payload":{"a":1}}')).toEqual({
      eventType: 'X',
      payload: { a: 1 },
    });
    expect(parseWsEvent('nope')).toBeNull();
    expect(parseWsEvent('[]')).toBeNull();
    expect(parseWsEvent('{"eventType":""}')).toBeNull();
    expect(parseWsEvent('{"eventType":7}')).toBeNull();
    expect(parseWsEvent('null')).toBeNull();
  });

  it('keys status events by agent, status, start and reason; messages by id', () => {
    const status = (payload: unknown) =>
      wsEventDedupeKey({ eventType: 'AGENT_STATUS_CHANGED', payload } as WsEvent);
    expect(status({ agentId: 'a', status: 'BUSY', statusSince: '2026-12-24T10:00:00.5Z' })).toBe(
      `asc:a:BUSY:${Date.parse('2026-12-24T10:00:00.500Z')}:`,
    );
    expect(
      status({ agentId: 'a', status: 'OFFLINE', statusSince: '2026-12-24T10:00:00Z', reason: 'R' }),
    ).toMatch(/:R$/);
    expect(status({ agentId: 'a', status: 'BUSY' })).toBeNull();
    expect(
      wsEventDedupeKey({
        eventType: 'CONTACT_MESSAGE_RECEIVED',
        payload: { messageId: 'm-1' },
      } as WsEvent),
    ).toBe('cmr:m-1');
    expect(wsEventDedupeKey({ eventType: 'PONG', payload: undefined } as WsEvent)).toBeNull();
  });

  it('remembers keys for 5 minutes and at most 500 of them', () => {
    const deduper = new EventDeduper();
    expect(deduper.isDuplicate('k', 0)).toBe(false);
    expect(deduper.isDuplicate('k', DEDUPE_WINDOW_MS - 1)).toBe(true);
    expect(deduper.isDuplicate('k', DEDUPE_WINDOW_MS * 3)).toBe(false);

    const bounded = new EventDeduper();
    for (let i = 0; i <= DEDUPE_MAX_ENTRIES; i++) bounded.isDuplicate(`k${i}`, 1);
    expect(bounded.isDuplicate('k0', 2)).toBe(false);
    expect(bounded.isDuplicate(`k${DEDUPE_MAX_ENTRIES}`, 2)).toBe(true);

    bounded.clear();
    expect(bounded.isDuplicate(`k${DEDUPE_MAX_ENTRIES}`, 3)).toBe(false);
  });
});
