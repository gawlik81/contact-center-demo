import type { HttpClient } from '@/services/api';
import type { SessionState } from '@/services/auth/session-manager';
import { RealtimeClient } from '@/services/realtime/realtime-client';
import { parseWsEvent, wsEventDedupeKey } from '@/services/realtime/ws-protocol';
import { AgentStatusStore } from '@/features/status/agent-status-store';
import type { WsEvent } from '@/shared/models';
import { parseServerInstant } from '@/shared/time/server-instant';

import { FakeStompServer } from '../support/fake-stomp';
import { goldenWebSocketFiles, readGoldenWebSocketFile } from '../support/golden-files';

/**
 * The backend's golden files are the contract of the events on `/topic/user/{id}/events`
 * (WebSocketEventGoldenJsonTest writes them, the web app reads them in ws-golden-fixtures). The
 * mobile app reads the SAME files: a change of the wire format breaks these tests too (CI runs
 * the mobile jobs when the files change).
 */
const files = goldenWebSocketFiles();
const raw = readGoldenWebSocketFile;
const golden = (name: string) => JSON.parse(raw(name)) as Record<string, unknown>;

/** The agent of the AGENT_STATUS_CHANGED goldens. */
const GOLDEN_AGENT_ID = '33333333-3333-4333-8333-333333333333';
const NOW = Date.parse('2026-11-04T10:20:00Z');

/** What the status store makes of each AGENT_STATUS_CHANGED golden (a new file needs a row). */
const STATUS_OUTCOMES: Record<
  string,
  { status: string; statusSince: number; autoOffline: boolean; dedupe: boolean }
> = {
  'agent-status-changed-after-contact.json': {
    status: 'AFTER_CONTACT',
    statusSince: Date.parse('2026-11-04T10:15:30.500Z'),
    autoOffline: false,
    dedupe: true,
  },
  // No `statusSince` on the wire: the device clock starts the episode; no stable dedupe key.
  'agent-status-changed-minimal.json': {
    status: 'AVAILABLE',
    statusSince: NOW,
    autoOffline: false,
    dedupe: false,
  },
  'agent-status-changed-reason.json': {
    status: 'OFFLINE',
    statusSince: Date.parse('2026-11-04T10:15:30.123Z'),
    autoOffline: true,
    dedupe: true,
  },
  // BE-357: system BREAK after a missed call on the phone; `statusReason` is not the
  // presence `reason`, so no auto-offline.
  'agent-status-changed-status-reason.json': {
    status: 'BREAK',
    statusSince: Date.parse('2026-11-04T10:15:30.123Z'),
    autoOffline: false,
    dedupe: true,
  },
};

describe('WebSocket goldens (backend/app/src/test/resources/golden/websocket)', () => {
  it('are there', () => {
    expect(files.length).toBeGreaterThan(Object.keys(STATUS_OUTCOMES).length);
    expect(files).toEqual(expect.arrayContaining(Object.keys(STATUS_OUTCOMES)));
  });

  // Types the app does not model yet (e.g. CALL_ANSWERED) parse too: consumers pick what they know.
  it.each(files)('%s parses as an event with an ISO-8601 timestamp', (name) => {
    const event = parseWsEvent(raw(name));

    expect(event).not.toBeNull();
    expect(event?.eventType).toBe(golden(name).eventType);
    expect(typeof event?.timestamp).toBe('string');
    expect(parseServerInstant(event?.timestamp)).toBe(Date.parse('2026-11-04T10:15:30.123Z'));
  });

  it('every AGENT_STATUS_CHANGED golden has an expected outcome here', () => {
    const statusFiles = files.filter((name) => golden(name).eventType === 'AGENT_STATUS_CHANGED');
    expect(statusFiles.sort()).toEqual(Object.keys(STATUS_OUTCOMES).sort());
  });

  describe.each(Object.entries(STATUS_OUTCOMES))('%s', (name, outcome) => {
    let state: SessionState;
    let emit: (event: WsEvent) => void = () => undefined;
    let store: AgentStatusStore;

    beforeEach(async () => {
      jest.useFakeTimers({ now: NOW });
      state = {
        kind: 'signedIn',
        user: {
          userId: GOLDEN_AGENT_ID,
          email: 'agent@example.com',
          role: 'AGENT',
          tenantId: null,
          tenantName: null,
        },
      };
      const get = jest.fn(async () => ({
        id: GOLDEN_AGENT_ID,
        status: 'BUSY',
        statusSince: '2026-11-04T09:00:00Z',
      }));
      store = new AgentStatusStore({
        http: () => ({ get }) as unknown as HttpClient,
        session: { getState: () => state, subscribe: () => () => undefined },
        realtime: {
          onConnect: () => () => undefined,
          onEvent: (listener) => {
            emit = listener;
            return () => undefined;
          },
        },
        appState: { current: () => 'active', subscribe: () => () => undefined },
      });
      store.start();
      await jest.advanceTimersByTimeAsync(0);
      expect(store.getSnapshot().status).toBe('BUSY');
    });

    afterEach(() => {
      store.stop();
      jest.useRealTimers();
    });

    it('is applied by the status store', () => {
      emit(parseWsEvent(raw(name))!);

      expect(store.getSnapshot()).toMatchObject({
        status: outcome.status,
        statusSince: outcome.statusSince,
        autoOffline: outcome.autoOffline,
      });
    });

    it('has a dedupe key exactly when it carries a start of the status', () => {
      const key = wsEventDedupeKey(parseWsEvent(raw(name))!);
      expect(key !== null).toBe(outcome.dedupe);
    });
  });

  it('a golden sent as a STOMP MESSAGE reaches the listeners unchanged (unknown fields kept)', async () => {
    jest.useFakeTimers();
    const server = new FakeStompServer();
    const state: SessionState = {
      kind: 'signedIn',
      user: {
        userId: GOLDEN_AGENT_ID,
        email: 'agent@example.com',
        role: 'AGENT',
        tenantId: null,
        tenantName: null,
      },
    };
    const client = new RealtimeClient({
      url: 'ws://localhost:8080/ws-native',
      session: {
        getState: () => state,
        subscribe: () => () => undefined,
        getAccessToken: async () => 'token',
        refreshSession: async () => 'token',
        onTokenRefreshed: () => () => undefined,
      },
      appState: { current: () => 'active', subscribe: () => () => undefined },
      webSocketFactory: server.factory,
    });
    const received: WsEvent[] = [];
    client.onEvent((event) => received.push(event));
    try {
      client.start();
      await jest.advanceTimersByTimeAsync(0);
      server.last.connect();
      await jest.advanceTimersByTimeAsync(0);

      for (const name of files) server.last.message(raw(name));

      expect(received).toEqual(files.map(golden));
    } finally {
      client.stop();
      jest.useRealTimers();
    }
  });
});
