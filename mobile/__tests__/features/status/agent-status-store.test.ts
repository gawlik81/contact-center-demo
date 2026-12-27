import { HttpError, NetworkError, type HttpClient } from '@/services/api';
import type { SessionState } from '@/services/auth/session-manager';
import type { AppStateSource, NetworkSource } from '@/services/realtime';
import {
  AgentStatusStore,
  NETWORK_RESYNC_GRACE_MS,
  SELECTABLE_STATUSES,
  STATUS_RESYNC_INTERVAL_MS,
} from '@/features/status/agent-status-store';
import type { WsEvent } from '@/shared/models';

const USER_ID = '33333333-3333-4333-8333-333333333333';
const OTHER_ID = '44444444-4444-4444-8444-444444444444';
const NOW = Date.parse('2026-12-24T12:00:00Z');

const signedIn = (userId = USER_ID): SessionState => ({
  kind: 'signedIn',
  user: {
    userId,
    email: 'anna.agent@example.com',
    role: 'AGENT',
    tenantId: null,
    tenantName: null,
  },
});

/** A promise the test settles by hand (answers in a chosen order). */
function deferred<T>() {
  let resolve: (value: T) => void = () => undefined;
  let reject: (error: unknown) => void = () => undefined;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

let state: SessionState;
const sessionListeners = new Set<() => void>();
const connectListeners = new Set<() => void>();
const eventListeners = new Set<(event: WsEvent) => void>();
const appListeners = new Set<(state: string) => void>();
let appState: string;
let get: jest.Mock;
let request: jest.Mock;
let store: AgentStatusStore;
let online: boolean;
const networkListeners = new Set<(online: boolean) => void>();
const network: NetworkSource = {
  isOnline: () => online,
  subscribe: (listener) => {
    networkListeners.add(listener);
    return () => void networkListeners.delete(listener);
  },
};
function setOnline(next: boolean): void {
  online = next;
  for (const listener of [...networkListeners]) listener(next);
}

const session = {
  getState: () => state,
  subscribe: (listener: () => void) => {
    sessionListeners.add(listener);
    return () => void sessionListeners.delete(listener);
  },
};
const realtime = {
  onConnect: (listener: () => void) => {
    connectListeners.add(listener);
    return () => void connectListeners.delete(listener);
  },
  onEvent: (listener: (event: WsEvent) => void) => {
    eventListeners.add(listener);
    return () => void eventListeners.delete(listener);
  },
};
const appStateSource: AppStateSource = {
  current: () => appState,
  subscribe: (listener) => {
    appListeners.add(listener);
    return () => void appListeners.delete(listener);
  },
};

function setSession(next: SessionState): void {
  state = next;
  for (const listener of [...sessionListeners]) listener();
}
function setAppState(next: string): void {
  appState = next;
  for (const listener of [...appListeners]) listener(next);
}
const reconnect = () => connectListeners.forEach((listener) => listener());
const emit = (event: unknown) => eventListeners.forEach((listener) => listener(event as WsEvent));

const me = (status: string, statusSince?: string | null) => ({
  id: USER_ID,
  firstName: 'Anna',
  status,
  ...(statusSince === undefined ? {} : { statusSince }),
});

const statusChanged = (
  status: string,
  statusSince?: string,
  extra: Record<string, unknown> = {},
) => ({
  eventType: 'AGENT_STATUS_CHANGED',
  tenantId: '11111111-1111-4111-8111-111111111111',
  payload: { agentId: USER_ID, status, ...(statusSince ? { statusSince } : {}), ...extra },
});

const flush = () => jest.advanceTimersByTimeAsync(0);
const snapshot = () => store.getSnapshot();

beforeEach(() => {
  jest.useFakeTimers({ now: NOW });
  state = { kind: 'signedOut', notice: null };
  appState = 'active';
  sessionListeners.clear();
  connectListeners.clear();
  eventListeners.clear();
  appListeners.clear();
  networkListeners.clear();
  online = true;
  get = jest.fn();
  request = jest.fn();
  store = new AgentStatusStore({
    http: () => ({ get, request }) as unknown as HttpClient,
    session,
    realtime,
    appState: appStateSource,
    network,
  });
});

afterEach(() => {
  store.stop();
  jest.useRealTimers();
});

async function loaded(status = 'BREAK', since = '2026-12-24T11:30:00Z'): Promise<void> {
  get.mockResolvedValueOnce(me(status, since));
  setSession(signedIn());
  store.start();
  await flush();
  expect(snapshot().status).toBe(status);
}

describe('AgentStatusStore: reading', () => {
  it('reads nothing while signed out', async () => {
    store.start();
    await flush();

    expect(get).not.toHaveBeenCalled();
    expect(snapshot().status).toBeNull();
  });

  it('reads GET /api/users/me after the sign-in, with the server start of the status', async () => {
    store.start();
    const answer = deferred<unknown>();
    get.mockReturnValueOnce(answer.promise);
    setSession(signedIn());

    expect(get).toHaveBeenCalledWith('/api/users/me');
    expect(snapshot().loading).toBe(true);
    answer.resolve(me('BREAK', '2026-12-24T11:30:00.250Z'));
    await flush();

    expect(snapshot()).toMatchObject({
      status: 'BREAK',
      statusSince: Date.parse('2026-12-24T11:30:00.250Z'),
      loading: false,
      loadFailed: false,
    });
  });

  it('never sets AVAILABLE by itself when the agent is OFFLINE at start', async () => {
    await loaded('OFFLINE');
    get.mockResolvedValue(me('OFFLINE', '2026-12-24T11:30:00Z'));
    reconnect();
    setAppState('background');
    setAppState('active');
    await jest.advanceTimersByTimeAsync(STATUS_RESYNC_INTERVAL_MS);

    expect(request).not.toHaveBeenCalled();
    expect(snapshot().autoOffline).toBe(false);
  });

  it('uses the device clock when the server sends no start of the status', async () => {
    get.mockResolvedValueOnce(me('AVAILABLE', null));
    setSession(signedIn());
    store.start();
    await flush();

    expect(snapshot().statusSince).toBe(NOW);
  });

  it('a failed first read offers a retry, which reads again', async () => {
    get.mockRejectedValueOnce(new Error('network'));
    setSession(signedIn());
    store.start();
    await flush();
    expect(snapshot()).toMatchObject({ status: null, loading: false, loadFailed: true });

    get.mockResolvedValueOnce(me('BUSY', '2026-12-24T11:00:00Z'));
    store.reload();
    expect(snapshot().loading).toBe(true);
    await flush();

    expect(snapshot()).toMatchObject({ status: 'BUSY', loadFailed: false });
  });

  it('an answer without a known status counts as a failed read', async () => {
    get.mockResolvedValueOnce({ id: USER_ID, firstName: 'Anna' });
    setSession(signedIn());
    store.start();
    await flush();

    expect(snapshot()).toMatchObject({ status: null, loading: false, loadFailed: true });
  });

  it('reads again on every reconnect of the live link', async () => {
    await loaded('BREAK');
    get.mockResolvedValueOnce(me('BUSY', '2026-12-24T11:50:00Z'));

    reconnect();
    await flush();

    expect(get).toHaveBeenCalledTimes(2);
    expect(snapshot().status).toBe('BUSY');
  });

  it('reads again on the return to the foreground, not while in the background', async () => {
    await loaded('BREAK');
    get.mockResolvedValue(me('BREAK', '2026-12-24T11:30:00Z'));

    setAppState('background');
    await jest.advanceTimersByTimeAsync(5 * STATUS_RESYNC_INTERVAL_MS);
    expect(get).toHaveBeenCalledTimes(1);

    setAppState('active');
    await flush();
    expect(get).toHaveBeenCalledTimes(2);
  });

  it('re-reads every minute in the foreground, without stacking slow answers', async () => {
    await loaded('BREAK');
    const slow = deferred<unknown>();
    get.mockReturnValueOnce(slow.promise);

    await jest.advanceTimersByTimeAsync(STATUS_RESYNC_INTERVAL_MS);
    expect(get).toHaveBeenCalledTimes(2);
    await jest.advanceTimersByTimeAsync(STATUS_RESYNC_INTERVAL_MS);
    expect(get).toHaveBeenCalledTimes(2);

    slow.resolve(me('BREAK', '2026-12-24T11:30:00Z'));
    get.mockResolvedValue(me('BREAK', '2026-12-24T11:30:00Z'));
    await jest.advanceTimersByTimeAsync(STATUS_RESYNC_INTERVAL_MS);
    expect(get).toHaveBeenCalledTimes(3);
  });

  it('a reconnect during a read in flight reads once more after it (the gap is covered)', async () => {
    await loaded('BREAK');
    const before = deferred<unknown>();
    get.mockReturnValueOnce(before.promise);
    await jest.advanceTimersByTimeAsync(STATUS_RESYNC_INTERVAL_MS);
    expect(get).toHaveBeenCalledTimes(2);

    reconnect();
    reconnect();
    expect(get).toHaveBeenCalledTimes(2);
    get.mockResolvedValueOnce(me('BUSY', '2026-12-24T11:59:00Z'));
    before.resolve(me('BREAK', '2026-12-24T11:30:00Z'));
    await flush();

    expect(get).toHaveBeenCalledTimes(3);
    expect(snapshot().status).toBe('BUSY');
  });

  it('reads again when the network comes back, not when it goes', async () => {
    await loaded('BREAK');
    get.mockResolvedValue(me('AVAILABLE', '2026-12-24T11:59:00Z'));

    setOnline(false);
    await flush();
    expect(get).toHaveBeenCalledTimes(1);

    // No reconnect of the live link follows (e.g. it is refused): the store reads by itself.
    setOnline(true);
    await jest.advanceTimersByTimeAsync(NETWORK_RESYNC_GRACE_MS - 1);
    expect(get).toHaveBeenCalledTimes(1);
    await jest.advanceTimersByTimeAsync(1);
    expect(get).toHaveBeenCalledTimes(2);
    expect(snapshot().status).toBe('AVAILABLE');
  });

  it('a network return followed by the reconnect of the live link reads once', async () => {
    await loaded('BREAK');
    get.mockResolvedValue(me('AVAILABLE', '2026-12-24T11:59:00Z'));

    setOnline(false);
    setOnline(true);
    await jest.advanceTimersByTimeAsync(800);
    reconnect();
    await jest.advanceTimersByTimeAsync(10_000);

    expect(get).toHaveBeenCalledTimes(2);
    expect(snapshot().status).toBe('AVAILABLE');
  });

  it('a failed re-read keeps the status quietly', async () => {
    await loaded('BREAK');
    get.mockRejectedValueOnce(new Error('network'));

    reconnect();
    await flush();

    expect(snapshot()).toMatchObject({ status: 'BREAK', loadFailed: false });
  });

  it('an OFFLINE found by a re-read while at work explains itself (cause unknown)', async () => {
    await loaded('AVAILABLE');
    get.mockResolvedValueOnce(me('OFFLINE', '2026-12-24T11:59:00Z'));

    reconnect();
    await flush();

    expect(snapshot()).toMatchObject({
      status: 'OFFLINE',
      autoOffline: true,
      autoOfflineCause: 'UNKNOWN',
    });
  });
});

describe('AgentStatusStore: changing the status', () => {
  it('PATCHes the status and shows it once the server accepted it (no optimistic state)', async () => {
    await loaded('BREAK');
    const answer = deferred<unknown>();
    request.mockReturnValueOnce(answer.promise);

    const change = store.change('AVAILABLE');

    expect(request).toHaveBeenCalledWith('PATCH', '/api/users/me/status', {
      body: { status: 'AVAILABLE' },
    });
    expect(snapshot()).toMatchObject({ status: 'BREAK', changing: 'AVAILABLE' });

    answer.resolve(me('AVAILABLE', '2026-12-24T12:00:00.500Z'));
    await change;

    expect(snapshot()).toMatchObject({
      status: 'AVAILABLE',
      statusSince: Date.parse('2026-12-24T12:00:00.500Z'),
      changing: null,
      changeFailed: false,
    });
  });

  it('lets the agent choose Available, Break and Offline only', async () => {
    expect(SELECTABLE_STATUSES).toEqual(['AVAILABLE', 'BREAK', 'OFFLINE']);
    await loaded('AVAILABLE');
    request.mockResolvedValue(null);

    for (const status of ['OFFLINE', 'BREAK', 'AVAILABLE'] as const) {
      await store.change(status);
      expect(snapshot().status).toBe(status);
    }
    expect(request).toHaveBeenCalledTimes(3);
  });

  it('never asks for BUSY or AFTER_CONTACT: the system sets them', async () => {
    await loaded('AVAILABLE');

    await store.change('BUSY');
    await store.change('AFTER_CONTACT');

    expect(request).not.toHaveBeenCalled();
    expect(snapshot()).toMatchObject({ status: 'AVAILABLE', changing: null });
  });

  it.each(['BUSY', 'AFTER_CONTACT'])(
    'from %s (set by the system) the three choices stay usable',
    async (system) => {
      await loaded(system);
      request.mockResolvedValueOnce(null);

      await store.change('BREAK');

      expect(request).toHaveBeenCalledWith('PATCH', '/api/users/me/status', {
        body: { status: 'BREAK' },
      });
      expect(snapshot().status).toBe('BREAK');
    },
  );

  it('an accepted change is shown even if its server start looks older than the shown one', async () => {
    await loaded('BREAK', '2026-12-24T11:30:00Z');
    request.mockResolvedValueOnce(me('AVAILABLE', '2026-12-24T11:00:00Z'));

    await store.change('AVAILABLE');

    expect(snapshot()).toMatchObject({
      status: 'AVAILABLE',
      statusSince: Date.parse('2026-12-24T11:00:00Z'),
    });
  });

  it('a refused change keeps the old status and says so', async () => {
    await loaded('BREAK');
    request.mockRejectedValueOnce(
      new HttpError('PATCH', '/api/users/me/status', 422, { title: 'Unprocessable' }, null),
    );

    await store.change('AVAILABLE');

    expect(snapshot()).toMatchObject({
      status: 'BREAK',
      changing: null,
      changeFailed: true,
      changeRefused: true,
    });
  });

  it('a change lost on the network is not presented as refused', async () => {
    await loaded('BREAK');
    request.mockRejectedValueOnce(new NetworkError('PATCH', '/api/users/me/status', null));

    await store.change('AVAILABLE');

    expect(snapshot()).toMatchObject({ changeFailed: true, changeRefused: false });
  });

  it('ignores a second change while one runs, and a change to the current status', async () => {
    await loaded('BREAK');
    const answer = deferred<unknown>();
    request.mockReturnValueOnce(answer.promise);

    const first = store.change('AVAILABLE');
    await store.change('OFFLINE');
    answer.resolve(null);
    await first;
    await store.change('AVAILABLE');

    expect(request).toHaveBeenCalledTimes(1);
  });

  it('a GET that started before the change cannot roll it back', async () => {
    await loaded('BREAK');
    const staleRead = deferred<unknown>();
    get.mockReturnValueOnce(staleRead.promise);
    reconnect();

    request.mockResolvedValueOnce(me('AVAILABLE', '2026-12-24T12:00:01Z'));
    await store.change('AVAILABLE');
    staleRead.resolve(me('BREAK', '2026-12-24T11:30:00Z'));
    await flush();

    expect(snapshot().status).toBe('AVAILABLE');
  });

  it('the answer of a change made before a sign-out is dropped', async () => {
    await loaded('BREAK');
    const answer = deferred<unknown>();
    request.mockReturnValueOnce(answer.promise);

    const change = store.change('AVAILABLE');
    setSession({ kind: 'signedOut', notice: 'signedOut' });
    answer.resolve(null);
    await change;

    expect(snapshot()).toMatchObject({ status: null, changing: null });
  });

  it('resuming after an automatic OFFLINE sets AVAILABLE and hides the notice', async () => {
    await loaded('AVAILABLE');
    emit(statusChanged('OFFLINE', '2026-12-24T12:00:00Z', { reason: 'PRESENCE_TIMEOUT' }));
    expect(snapshot().autoOffline).toBe(true);
    request.mockResolvedValueOnce(null);

    await store.resumeAvailable();

    expect(request).toHaveBeenCalledWith('PATCH', '/api/users/me/status', {
      body: { status: 'AVAILABLE' },
    });
    expect(snapshot()).toMatchObject({ status: 'AVAILABLE', autoOffline: false });
  });
});

describe('AgentStatusStore: the agent\u2019s own OFFLINE and fresh reads (MOB-010 S4)', () => {
  it('a hand-picked OFFLINE is remembered until another own pick', async () => {
    await loaded('AVAILABLE');
    request.mockResolvedValueOnce(me('OFFLINE', '2026-12-24T12:00:01Z'));
    await store.choose('OFFLINE');
    expect(store.manualOffline()).toBe(true);

    request.mockResolvedValueOnce(me('BREAK', '2026-12-24T12:00:02Z'));
    await store.choose('BREAK');
    expect(store.manualOffline()).toBe(false);
  });

  it('an OFFLINE set by the server (presence timeout) or a plain change() is not the agent\u2019s own', async () => {
    await loaded('AVAILABLE');
    emit(statusChanged('OFFLINE', '2026-12-24T12:00:00Z', { reason: 'PRESENCE_TIMEOUT' }));
    expect(snapshot().status).toBe('OFFLINE');
    expect(store.manualOffline()).toBe(false);

    request.mockResolvedValueOnce(me('AVAILABLE', '2026-12-24T12:00:01Z'));
    await store.change('AVAILABLE');
    request.mockResolvedValueOnce(me('OFFLINE', '2026-12-24T12:00:02Z'));
    await store.change('OFFLINE');
    expect(store.manualOffline()).toBe(false);
  });

  it('any other status seen after the own OFFLINE forgets it: a later server OFFLINE counts (R2)', async () => {
    await loaded('AVAILABLE');
    request.mockResolvedValueOnce(me('OFFLINE', '2026-12-24T12:00:01Z'));
    await store.choose('OFFLINE');
    expect(store.manualOffline()).toBe(true);

    // The agent goes AVAILABLE on web (an event here; a re-read works the same way).
    emit(statusChanged('AVAILABLE', '2026-12-24T12:05:00Z'));
    expect(store.manualOffline()).toBe(false);
    emit(statusChanged('OFFLINE', '2026-12-24T12:10:00Z', { reason: 'PRESENCE_TIMEOUT' }));
    expect(snapshot().status).toBe('OFFLINE');
    expect(store.manualOffline()).toBe(false);
  });

  it('a re-read showing another status also forgets the own OFFLINE (R2)', async () => {
    await loaded('AVAILABLE');
    request.mockResolvedValueOnce(me('OFFLINE', '2026-12-24T12:00:01Z'));
    await store.choose('OFFLINE');
    get.mockResolvedValueOnce(me('BREAK', '2026-12-24T12:05:00Z'));
    reconnect();
    await flush();
    expect(snapshot().status).toBe('BREAK');
    expect(store.manualOffline()).toBe(false);
  });

  it('a refused own OFFLINE is not remembered', async () => {
    await loaded('AVAILABLE');
    request.mockRejectedValueOnce(new HttpError('PATCH', '/api/users/me/status', 409, null, null));
    await store.choose('OFFLINE');
    expect(snapshot().status).toBe('AVAILABLE');
    expect(store.manualOffline()).toBe(false);
  });

  it('a new session forgets the own OFFLINE', async () => {
    await loaded('AVAILABLE');
    request.mockResolvedValueOnce(me('OFFLINE', '2026-12-24T12:00:01Z'));
    await store.choose('OFFLINE');
    setSession({ kind: 'signedOut', notice: 'signedOut' });
    expect(store.manualOffline()).toBe(false);
  });

  it('counts every read (GET, event, accepted change), also one that changes nothing', async () => {
    const reads = jest.fn();
    store.subscribeReads(reads);
    await loaded('OFFLINE');
    const afterGet = store.readCount();
    expect(afterGet).toBeGreaterThan(0);

    // The same status again: no snapshot change, but still a fresh read.
    get.mockResolvedValueOnce(me('OFFLINE', '2026-12-24T11:30:00Z'));
    reconnect();
    await flush();
    expect(store.readCount()).toBe(afterGet + 1);

    emit(statusChanged('BREAK', '2026-12-24T11:59:00Z'));
    expect(store.readCount()).toBe(afterGet + 2);

    request.mockResolvedValueOnce(me('AVAILABLE', '2026-12-24T12:00:01Z'));
    await store.change('AVAILABLE');
    expect(store.readCount()).toBe(afterGet + 3);
    expect(reads).toHaveBeenCalledTimes(afterGet + 3);
  });
});

describe('AgentStatusStore: events', () => {
  it('applies AGENT_STATUS_CHANGED of the own agent (also from the web app or a supervisor)', async () => {
    await loaded('BREAK');

    emit(statusChanged('BUSY', '2026-12-24T11:58:00Z'));

    expect(snapshot()).toMatchObject({
      status: 'BUSY',
      statusSince: Date.parse('2026-12-24T11:58:00Z'),
    });
  });

  it('ignores events of another agent, other types and malformed payloads', async () => {
    await loaded('BREAK');

    emit({ ...statusChanged('BUSY'), payload: { agentId: OTHER_ID, status: 'BUSY' } });
    emit({ eventType: 'CONTACT_ASSIGNED', payload: { agentId: USER_ID, status: 'BUSY' } });
    emit(statusChanged('NOT_A_STATUS'));
    emit({ eventType: 'AGENT_STATUS_CHANGED', payload: null });

    expect(snapshot().status).toBe('BREAK');
  });

  it('ignores an event older than the status shown (out of order)', async () => {
    await loaded('BREAK', '2026-12-24T11:30:00Z');
    emit(statusChanged('AVAILABLE', '2026-12-24T11:45:00Z'));

    emit(statusChanged('BUSY', '2026-12-24T11:40:00Z'));

    expect(snapshot()).toMatchObject({
      status: 'AVAILABLE',
      statusSince: Date.parse('2026-12-24T11:45:00Z'),
    });
  });

  it('a newer start of the same status moves the time, an equal one changes nothing', async () => {
    await loaded('BREAK', '2026-12-24T11:30:00Z');
    const listener = jest.fn();
    store.subscribe(listener);

    emit(statusChanged('BREAK', '2026-12-24T11:30:00Z'));
    expect(listener).not.toHaveBeenCalled();

    emit(statusChanged('BREAK', '2026-12-24T11:50:00Z'));
    expect(snapshot().statusSince).toBe(Date.parse('2026-12-24T11:50:00Z'));
  });

  it('an event wins over a GET that started before it', async () => {
    await loaded('BREAK');
    const staleRead = deferred<unknown>();
    get.mockReturnValueOnce(staleRead.promise);
    reconnect();

    emit(statusChanged('BUSY', '2026-12-24T11:59:00Z'));
    staleRead.resolve(me('BREAK', '2026-12-24T11:30:00Z'));
    await flush();

    expect(snapshot().status).toBe('BUSY');
  });

  it('OFFLINE for PRESENCE_TIMEOUT explains the automatic change', async () => {
    await loaded('AVAILABLE');

    emit(statusChanged('OFFLINE', '2026-12-24T12:00:00Z', { reason: 'PRESENCE_TIMEOUT' }));

    expect(snapshot()).toMatchObject({
      status: 'OFFLINE',
      autoOffline: true,
      autoOfflineCause: 'PRESENCE_TIMEOUT',
    });
  });

  it('an OFFLINE chosen elsewhere (no reason) is not presented as automatic', async () => {
    await loaded('AVAILABLE');

    emit(statusChanged('OFFLINE', '2026-12-24T12:00:00Z'));

    expect(snapshot()).toMatchObject({ status: 'OFFLINE', autoOffline: false });
  });
});

describe('AgentStatusStore: session end', () => {
  it('forgets everything on sign-out and drops answers and events of the old session', async () => {
    await loaded('BREAK');
    const lateRead = deferred<unknown>();
    get.mockReturnValueOnce(lateRead.promise);
    reconnect();

    setSession({ kind: 'signedOut', notice: 'signedOut' });
    lateRead.resolve(me('BUSY', '2026-12-24T11:59:00Z'));
    emit(statusChanged('BUSY', '2026-12-24T11:59:00Z'));
    await jest.advanceTimersByTimeAsync(5 * STATUS_RESYNC_INTERVAL_MS);

    expect(snapshot()).toMatchObject({ status: null, statusSince: null, loading: false });
    expect(get).toHaveBeenCalledTimes(2);
  });

  it('another agent signing in starts from scratch', async () => {
    await loaded('BREAK');
    setSession({ kind: 'signedOut', notice: 'signedOut' });

    get.mockResolvedValueOnce({ ...me('AVAILABLE', '2026-12-24T11:00:00Z'), id: OTHER_ID });
    setSession(signedIn(OTHER_ID));
    await flush();

    expect(snapshot().status).toBe('AVAILABLE');
    emit(statusChanged('BUSY', '2026-12-24T11:59:00Z'));
    expect(snapshot().status).toBe('AVAILABLE');
  });

  it('reset() (session cleanup) clears the status', async () => {
    await loaded('BREAK');

    store.reset();

    expect(snapshot().status).toBeNull();
  });
});
