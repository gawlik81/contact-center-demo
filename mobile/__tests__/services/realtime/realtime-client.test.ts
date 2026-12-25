import { NetworkError } from '@/services/api';
import type { SessionState } from '@/services/auth/session-manager';
import {
  RealtimeClient,
  type AppStateSource,
  type NetworkSource,
  type RealtimeSession,
} from '@/services/realtime/realtime-client';
import type { WsEvent } from '@/shared/models';

import { FakeStompServer } from '../../support/fake-stomp';

const USER_ID = '7d3f4a2e-0000-4000-8000-000000000001';
const OTHER_USER_ID = '7d3f4a2e-0000-4000-8000-000000000002';
const URL = 'ws://localhost:8080/ws-native';

const user = (userId = USER_ID) => ({
  userId,
  email: 'anna.agent@example.com',
  role: 'AGENT',
  tenantId: '11111111-2222-4333-8444-555555555555',
  tenantName: 'Żółta Łódź sp. z o.o.',
});

/** The session manager as the client sees it: state, a token, a refresh. */
class FakeSession implements RealtimeSession {
  state: SessionState = { kind: 'signedOut', notice: null };
  token = 'access-1';
  private tokenCounter = 1;
  private readonly listeners = new Set<() => void>();
  private readonly tokenListeners = new Set<() => void>();

  readonly getAccessToken = jest.fn(async () => {
    if (this.state.kind !== 'signedIn') throw new Error('no full session');
    return this.token;
  });

  /** Default: a new token. Tests replace it to fail or end the session. */
  readonly refreshSession = jest.fn(async () => this.rotate());

  getState = () => this.state;

  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    return () => void this.listeners.delete(listener);
  };

  onTokenRefreshed = (listener: () => void) => {
    this.tokenListeners.add(listener);
    return () => void this.tokenListeners.delete(listener);
  };

  set(state: SessionState): void {
    this.state = state;
    for (const listener of [...this.listeners]) listener();
  }

  signIn(userId = USER_ID): void {
    this.set({ kind: 'signedIn', user: user(userId) });
  }

  /** A new access token, as after a refresh (listeners hear about it). */
  rotate(): string {
    this.tokenCounter++;
    this.token = `access-${this.tokenCounter}`;
    for (const listener of [...this.tokenListeners]) listener();
    return this.token;
  }
}

class FakeAppState implements AppStateSource {
  state = 'active';
  private readonly listeners = new Set<(state: string) => void>();
  current = () => this.state;
  subscribe = (listener: (state: string) => void) => {
    this.listeners.add(listener);
    return () => void this.listeners.delete(listener);
  };
  set(state: string): void {
    this.state = state;
    for (const listener of [...this.listeners]) listener(state);
  }
}

class FakeNetwork implements NetworkSource {
  online = true;
  private readonly listeners = new Set<(online: boolean) => void>();
  isOnline = () => this.online;
  subscribe = (listener: (online: boolean) => void) => {
    this.listeners.add(listener);
    return () => void this.listeners.delete(listener);
  };
  set(online: boolean): void {
    this.online = online;
    for (const listener of [...this.listeners]) listener(online);
  }
}

let network: FakeNetwork;
let session: FakeSession;
let appState: FakeAppState;
let server: FakeStompServer;
let client: RealtimeClient;
let events: WsEvent[];
let connects: number;

/**
 * Lets promise chains (token, refresh, stompjs activation) and the 0 ms timers they start run,
 * without moving the clock.
 */
async function settle(): Promise<void> {
  for (let i = 0; i < 5; i++) await jest.advanceTimersByTimeAsync(0);
}
const advance = (ms: number) => jest.advanceTimersByTimeAsync(ms);

function createClient(random = () => 0): RealtimeClient {
  const created = new RealtimeClient({
    url: URL,
    session,
    appState,
    network,
    webSocketFactory: server.factory,
    random,
  });
  created.onEvent((event) => events.push(event));
  created.onConnect(() => connects++);
  return created;
}

/** Signs in, starts the client and lets the server accept the first connection. */
async function connected(): Promise<void> {
  session.signIn();
  client.start();
  await settle();
  server.last.connect();
  await settle();
  expect(client.getState()).toBe('connected');
}

const statusEvent = (status: string, statusSince = '2026-12-24T09:00:00Z', agentId = USER_ID) => ({
  eventType: 'AGENT_STATUS_CHANGED',
  payload: { agentId, status, statusSince },
});

beforeEach(() => {
  jest.useFakeTimers();
  network = new FakeNetwork();
  session = new FakeSession();
  appState = new FakeAppState();
  server = new FakeStompServer();
  events = [];
  connects = 0;
  client = createClient();
});

afterEach(() => {
  client.stop();
  jest.useRealTimers();
});

describe('RealtimeClient: when it connects', () => {
  it('does not connect while signed out or during an unfinished login (pending token)', async () => {
    client.start();
    await settle();
    session.set({ kind: 'pending', step: 'mfa', user: user() });
    await settle();
    session.set({ kind: 'restoring' });
    await settle();

    expect(server.sockets).toHaveLength(0);
    expect(session.getAccessToken).not.toHaveBeenCalled();
    expect(client.getState()).toBe('idle');
  });

  it('connects with the full access token in the CONNECT frame, to /ws-native', async () => {
    await connected();

    const socket = server.last;
    expect(socket.url).toBe(URL);
    const [connect] = socket.frames('CONNECT');
    expect(connect?.headers.Authorization).toBe('Bearer access-1');
    expect(connect?.headers['heart-beat']).toBe('30000,10000');
    expect(connect?.headers['accept-version']).toContain('1.2');
    expect(connects).toBe(1);
  });

  it('subscribes only to the own user topic', async () => {
    await connected();

    const subscriptions = server.last.frames('SUBSCRIBE');
    expect(subscriptions.map((f) => f.headers.destination)).toEqual([
      `/topic/user/${USER_ID}/events`,
    ]);
  });

  it('shows "connecting" at once on the first attempt', async () => {
    session.signIn();
    client.start();

    expect(client.getDisplayState()).toBe('connecting');
  });

  it('a pending login finished later connects then', async () => {
    client.start();
    session.set({ kind: 'pending', step: 'passwordChange', user: user() });
    await settle();
    expect(server.sockets).toHaveLength(0);

    session.signIn();
    await settle();

    expect(server.sockets).toHaveLength(1);
  });
});

describe('RealtimeClient: presence ping', () => {
  it('pings /app/ping right after the connect and then every 30 s', async () => {
    await connected();
    const pings = () =>
      server.last.frames('SEND').filter((f) => f.headers.destination === '/app/ping');

    expect(pings()).toHaveLength(1);
    await advance(29_999);
    expect(pings()).toHaveLength(1);
    await advance(1);
    expect(pings()).toHaveLength(2);
    await advance(60_000);
    expect(pings()).toHaveLength(4);
    expect(pings()[0]?.body).toBe('{}');
  });

  it('stops pinging when the link drops', async () => {
    await connected();
    const socket = server.last;
    socket.drop();
    await advance(90_000);

    expect(socket.frames('SEND')).toHaveLength(1);
  });
});

describe('RealtimeClient: events', () => {
  it('passes events on once (dedupe), unknown types too, and skips what is not an event', async () => {
    await connected();
    const socket = server.last;

    socket.message(statusEvent('BREAK'));
    socket.message(statusEvent('BREAK'));
    socket.message({ eventType: 'SOMETHING_NEW', payload: { x: 1 } });
    socket.message('not json');
    socket.message({ payload: {} });

    expect(events.map((e) => e.eventType)).toEqual(['AGENT_STATUS_CHANGED', 'SOMETHING_NEW']);
  });
});

describe('RealtimeClient: reconnect', () => {
  it('reconnects with backoff (1 s, 2 s, 4 s … with jitter) and resets it after a connect', async () => {
    await connected();
    // random() = 0: the lower half of the jitter window, i.e. 0.5 s, 1 s, 2 s.
    server.last.drop();
    expect(client.getState()).toBe('reconnecting');

    await advance(499);
    expect(server.sockets).toHaveLength(1);
    await advance(1);
    expect(server.sockets).toHaveLength(2);

    server.last.drop();
    await advance(999);
    expect(server.sockets).toHaveLength(2);
    await advance(1);
    expect(server.sockets).toHaveLength(3);

    server.last.drop();
    await advance(2_000);
    expect(server.sockets).toHaveLength(4);

    server.last.connect();
    await settle();
    expect(client.getState()).toBe('connected');
    expect(connects).toBe(2);

    server.last.drop();
    await advance(500);
    expect(server.sockets).toHaveLength(5);
  });

  it('caps the backoff at 30 s', async () => {
    client.stop();
    client = createClient(() => 1);
    await connected();

    for (let i = 0; i < 8; i++) {
      server.last.drop();
      await advance(30_000);
    }
    const before = server.sockets.length;
    server.last.drop();
    await advance(29_999);
    expect(server.sockets).toHaveLength(before);
    await advance(1);
    expect(server.sockets).toHaveLength(before + 1);
  });

  it('shows "reconnecting" only after 1.5 s of a drop', async () => {
    await connected();
    server.last.drop();

    expect(client.getDisplayState()).toBe('connected');
    await advance(1_499);
    expect(client.getDisplayState()).not.toBe('reconnecting');
    // Not reconnected yet (0.5 s backoff, then the socket stays unanswered).
    await advance(1);
    expect(client.getDisplayState()).toBe('reconnecting');
  });

  it('a short drop never shows "reconnecting"', async () => {
    await connected();
    server.last.drop();
    await advance(500);
    server.last.connect();
    await settle();
    await advance(2_000);

    expect(client.getDisplayState()).toBe('connected');
  });

  it('drops a handshake that does not finish in 15 s and tries again', async () => {
    session.signIn();
    client.start();
    await settle();
    const stalled = server.last;

    await advance(15_000);
    expect(stalled.closedByClient).toBe(true);
    await advance(500);
    expect(server.sockets).toHaveLength(2);
  });

  it('retries when the token cannot be fetched for a network failure', async () => {
    session.signIn();
    session.getAccessToken.mockRejectedValueOnce(
      new NetworkError('POST', '/api/auth/refresh', new TypeError('Network request failed')),
    );
    client.start();
    await settle();

    expect(server.sockets).toHaveLength(0);
    expect(client.getState()).toBe('reconnecting');
    await advance(500);
    expect(server.sockets).toHaveLength(1);
  });

  it('a plain server error (WS_INTERNAL, no code) reconnects', async () => {
    await connected();
    server.last.error('WS_INTERNAL');
    server.last.drop('WS_INTERNAL');
    await advance(500);
    expect(server.sockets).toHaveLength(2);

    server.last.connect();
    await settle();
    server.last.error(null);
    await advance(500);
    expect(server.sockets).toHaveLength(3);
    expect(session.refreshSession).not.toHaveBeenCalled();
  });
});

describe('RealtimeClient: foreground and background', () => {
  it('disconnects in the background and reconnects in the foreground (with onConnect)', async () => {
    await connected();
    const first = server.last;

    appState.set('background');
    await settle();
    expect(first.closedByClient).toBe(true);
    expect(client.getState()).toBe('idle');
    await advance(120_000);
    expect(server.sockets).toHaveLength(1);

    appState.set('active');
    await settle();
    expect(server.sockets).toHaveLength(2);
    server.last.connect();
    await settle();

    expect(client.getState()).toBe('connected');
    expect(connects).toBe(2);
  });

  it('keeps the link while a system dialog is over the app (inactive)', async () => {
    await connected();
    appState.set('inactive');
    await settle();

    expect(server.open).toHaveLength(1);
    expect(client.getState()).toBe('connected');
  });

  it('does not connect when started in the background', async () => {
    appState.state = 'background';
    session.signIn();
    client.start();
    await settle();

    expect(server.sockets).toHaveLength(0);
  });
});

describe('RealtimeClient: tokens', () => {
  it('reconnects with the new token when the session rotates it, without a notice', async () => {
    await connected();
    const first = server.last;

    session.rotate();
    await settle();

    expect(first.closedByClient).toBe(true);
    expect(server.sockets).toHaveLength(2);
    server.last.connect();
    await settle();
    expect(server.last.frames('CONNECT')[0]?.headers.Authorization).toBe('Bearer access-2');
    expect(client.getDisplayState()).toBe('connected');
    await advance(2_000);
    expect(client.getDisplayState()).toBe('connected');
  });

  it('two rotations in a row leave one live socket', async () => {
    await connected();
    session.rotate();
    session.rotate();
    await settle();

    expect(server.open).toHaveLength(1);
    expect(server.open[0]).toBe(server.last);
  });

  it('a token ERROR gets one refresh through the session, then a reconnect with the new token', async () => {
    await connected();
    session.refreshSession.mockImplementationOnce(async () => {
      // The manager rotates without telling the listeners twice here: the reconnect must come
      // from the renewal path, not only from the rotation listener.
      session.token = 'access-renewed';
      return session.token;
    });

    server.last.error('WS_TOKEN_EXPIRED');
    server.last.drop('WS_TOKEN_EXPIRED');
    await settle();
    expect(client.getState()).toBe('reconnecting');

    await advance(0);
    expect(session.refreshSession).toHaveBeenCalledTimes(1);
    await settle();
    expect(server.sockets).toHaveLength(2);
    server.last.connect();
    await settle();

    expect(server.last.frames('CONNECT')[0]?.headers.Authorization).toBe('Bearer access-renewed');
    expect(client.getState()).toBe('connected');
  });

  it('a second token ERROR right after the renewal stops at "session expired"; retry connects', async () => {
    await connected();
    server.last.error('WS_TOKEN_INVALID');
    await advance(0);
    await settle();
    server.last.connect();
    await settle();

    server.last.error('WS_TOKEN_INVALID');
    await advance(60_000);

    expect(client.getState()).toBe('sessionExpired');
    expect(session.refreshSession).toHaveBeenCalledTimes(1);
    const count = server.sockets.length;

    client.retry();
    await settle();
    expect(server.sockets).toHaveLength(count + 1);
  });

  it('a connection that stayed up earns a new refresh on the next token ERROR', async () => {
    await connected();
    server.last.error('WS_TOKEN_EXPIRED');
    await advance(0);
    await settle();
    server.last.connect();
    await settle();

    await advance(30_000);
    server.last.error('WS_TOKEN_EXPIRED');
    await advance(0);
    await settle();

    expect(session.refreshSession).toHaveBeenCalledTimes(2);
    expect(client.getState()).toBe('reconnecting');
  });

  it('the close reason carries the code when the ERROR frame was lost (FE-182)', async () => {
    await connected();
    server.last.drop('WS_TOKEN_EXPIRED', 1008);
    await advance(0);
    await settle();

    expect(session.refreshSession).toHaveBeenCalledTimes(1);
  });

  it('a refused refresh leaves the sign-out to the session manager', async () => {
    await connected();
    session.refreshSession.mockImplementationOnce(async () => {
      session.set({ kind: 'signedOut', notice: 'sessionExpired' });
      throw new Error('refused');
    });

    server.last.error('WS_TOKEN_EXPIRED');
    await advance(0);
    await settle();

    expect(client.getState()).toBe('idle');
    await advance(120_000);
    expect(server.sockets).toHaveLength(1);
  });

  it('a renewal that keeps failing on the network ends at "session expired"', async () => {
    await connected();
    session.refreshSession.mockRejectedValue(
      new NetworkError('POST', '/api/auth/refresh', new TypeError('Network request failed')),
    );

    server.last.error('WS_TOKEN_EXPIRED');
    await advance(120_000);

    expect(session.refreshSession).toHaveBeenCalledTimes(5);
    expect(client.getState()).toBe('sessionExpired');
    expect(server.sockets).toHaveLength(1);
  });
});

describe('RealtimeClient: refusals', () => {
  it.each(['WS_FORBIDDEN', 'AUTH_INCOMPLETE'])('%s stops reconnecting', async (code) => {
    await connected();
    server.last.error(code);
    server.last.drop(code);
    await advance(120_000);

    expect(client.getState()).toBe('forbidden');
    expect(server.sockets).toHaveLength(1);
    expect(session.refreshSession).not.toHaveBeenCalled();
  });
});

describe('RealtimeClient: sign-out and teardown', () => {
  it('closes the socket on sign-out and ignores late frames of it', async () => {
    await connected();
    const socket = server.last;

    session.set({ kind: 'signedOut', notice: 'signedOut' });
    await settle();
    expect(socket.closedByClient).toBe(true);
    expect(client.getState()).toBe('idle');

    // A late MESSAGE and close of the old socket change nothing.
    socket.onmessage?.({
      data: `MESSAGE\ndestination:/topic/user/${USER_ID}/events\nsubscription:sub-0\nmessage-id:1\n\n${JSON.stringify(statusEvent('BUSY'))}\0`,
    });
    socket.onclose?.({ code: 1006, reason: 'WS_TOKEN_EXPIRED' });
    await advance(120_000);

    expect(events).toEqual([]);
    expect(session.refreshSession).not.toHaveBeenCalled();
    expect(server.sockets).toHaveLength(1);
    expect(client.getState()).toBe('idle');
  });

  it('a token fetched after the sign-out opens nothing', async () => {
    let resolveToken: (token: string) => void = () => undefined;
    session.getAccessToken.mockImplementationOnce(
      () => new Promise<string>((resolve) => (resolveToken = resolve)),
    );
    session.signIn();
    client.start();
    await settle();

    session.set({ kind: 'signedOut', notice: 'signedOut' });
    resolveToken('late-token');
    await settle();

    expect(server.sockets).toHaveLength(0);
  });

  it('another user signing in gets a fresh connection on their own topic', async () => {
    await connected();
    const first = server.last;

    session.set({ kind: 'signedOut', notice: 'signedOut' });
    session.signIn(OTHER_USER_ID);
    await settle();
    server.last.connect();
    await settle();

    expect(first.closedByClient).toBe(true);
    expect(server.last.frames('SUBSCRIBE')[0]?.headers.destination).toBe(
      `/topic/user/${OTHER_USER_ID}/events`,
    );
  });

  it('stop() closes the socket and stops following the session', async () => {
    await connected();
    const socket = server.last;

    client.stop();
    session.signIn(OTHER_USER_ID);
    await advance(60_000);

    expect(socket.closedByClient).toBe(true);
    expect(server.sockets).toHaveLength(1);
  });
});

describe('RealtimeClient: review fixes (MOB-007)', () => {
  it('a WS_TOKEN error after a REST rotation reconnects with that token, no second refresh', async () => {
    await connected();
    // The REST path rotated the token while the socket stayed on the old one (e.g. the
    // listener's reconnect is still to come): the session already has a newer token.
    session.token = 'access-rest';

    server.last.error('WS_TOKEN_EXPIRED');
    await settle();
    server.last.connect();
    await settle();

    expect(session.refreshSession).not.toHaveBeenCalled();
    expect(server.last.frames('CONNECT')[0]?.headers.Authorization).toBe('Bearer access-rest');
    expect(client.getState()).toBe('connected');
  });

  it('a rotation the session accepted re-arms the token refresh (token error -> rotation -> token error)', async () => {
    await connected();
    server.last.error('WS_TOKEN_EXPIRED');
    await settle();
    server.last.connect();
    await settle();
    expect(session.refreshSession).toHaveBeenCalledTimes(1);

    // Well under the 30 s stability window: only the rotation proves the session alive.
    session.rotate();
    await settle();
    server.last.connect();
    await settle();
    server.last.error('WS_TOKEN_EXPIRED');
    await settle();

    expect(client.getState()).not.toBe('sessionExpired');
    expect(session.refreshSession).toHaveBeenCalledTimes(2);
  });

  it('while a rotation swaps the socket the state is not "connected"; the screen stays calm', async () => {
    await connected();

    session.rotate();
    await settle();

    expect(client.getState()).toBe('connecting');
    expect(client.getDisplayState()).toBe('connected');
    await advance(1_500);
    expect(client.getDisplayState()).toBe('connecting');
    server.last.connect();
    await settle();
    expect(client.getDisplayState()).toBe('connected');
  });

  it('an unexpected error getting the token stops at a state with a retry, not "connecting"', async () => {
    session.signIn();
    session.getAccessToken.mockRejectedValueOnce(new Error('unexpected'));
    client.start();
    await settle();

    expect(client.getState()).toBe('sessionExpired');
    client.retry();
    await settle();
    expect(server.sockets).toHaveLength(1);
  });
});

describe('RealtimeClient: network (NetInfo)', () => {
  it('without network it waits quietly, then connects at once when the network is back', async () => {
    network.online = false;
    session.signIn();
    client.start();
    await settle();

    expect(client.getState()).toBe('offline');
    await advance(120_000);
    expect(server.sockets).toHaveLength(0);
    expect(session.getAccessToken).not.toHaveBeenCalled();

    network.set(true);
    await settle();
    expect(server.sockets).toHaveLength(1);
    server.last.connect();
    await settle();
    expect(client.getState()).toBe('connected');
  });

  it('a drop while offline schedules nothing; the network back reconnects with a fresh backoff', async () => {
    await connected();
    // Several failures first: the backoff has grown.
    for (let i = 0; i < 4; i++) {
      server.last.drop();
      await advance(30_000);
    }
    const before = server.sockets.length;

    network.set(false);
    server.last.drop();
    await settle();
    expect(client.getState()).toBe('offline');
    expect(client.getDisplayState()).toBe('offline');
    await advance(120_000);
    expect(server.sockets).toHaveLength(before);

    network.set(true);
    await settle();
    expect(server.sockets).toHaveLength(before + 1);
    // The backoff starts over: the next drop retries after 0.5 s again.
    server.last.drop();
    await advance(500);
    expect(server.sockets).toHaveLength(before + 2);
  });

  it('a lost network keeps a live socket (the heartbeat or its close decides)', async () => {
    await connected();

    network.set(false);
    await settle();

    expect(client.getState()).toBe('connected');
    expect(server.open).toHaveLength(1);
  });

  it('a token renewal without network waits for it instead of giving up', async () => {
    await connected();
    session.refreshSession.mockRejectedValueOnce(
      new NetworkError('POST', '/api/auth/refresh', new TypeError('Network request failed')),
    );
    network.set(false);

    server.last.error('WS_TOKEN_EXPIRED');
    await advance(120_000);
    expect(client.getState()).toBe('offline');
    expect(session.refreshSession).toHaveBeenCalledTimes(1);

    network.set(true);
    await settle();
    expect(session.refreshSession).toHaveBeenCalledTimes(2);
    server.last.connect();
    await settle();
    expect(client.getState()).toBe('connected');
  });

  it('the network back during a renewal in flight does not connect with the refused token', async () => {
    await connected();
    let finishRefresh: (token: string) => void = () => undefined;
    session.refreshSession.mockImplementationOnce(
      () => new Promise<string>((resolve) => (finishRefresh = resolve)),
    );

    server.last.error('WS_TOKEN_INVALID');
    await settle();
    expect(session.refreshSession).toHaveBeenCalledTimes(1);
    network.set(false);
    network.set(true);
    await settle();
    expect(server.sockets).toHaveLength(1);

    session.token = 'access-renewed';
    finishRefresh('access-renewed');
    await settle();
    expect(server.sockets).toHaveLength(2);
    server.last.connect();
    await settle();

    expect(server.last.frames('CONNECT')[0]?.headers.Authorization).toBe('Bearer access-renewed');
    expect(client.getState()).toBe('connected');
    expect(session.refreshSession).toHaveBeenCalledTimes(1);
  });

  it('the network back does not undo a refusal (forbidden waits for retry)', async () => {
    await connected();
    server.last.error('WS_FORBIDDEN');
    network.set(false);
    network.set(true);
    await settle();

    expect(client.getState()).toBe('forbidden');
    expect(server.sockets).toHaveLength(1);
  });
});
