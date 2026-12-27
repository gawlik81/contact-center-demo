import { createHttpClient } from '@/services/api';
import {
  MAX_PENDING_REVOCATIONS,
  RevocationQueue,
  SessionCleanup,
  SessionManager,
  drainOnReconnect,
  voiceSessionLifecycle,
  type RefreshTokenStore,
  type RevocationStore,
} from '@/services/auth';
import { MockVoiceClient, VoiceSession } from '@/services/voice';

import { FakeServer, networkDown, noContent, ok, problem } from '../../support/fake-server';
import { accessToken, refreshToken } from '../../support/tokens';

const BASE = 'http://localhost:8080';
const REFRESH = 'POST /api/auth/refresh';
const LOGOUT = 'POST /api/auth/logout';

/** The Keystore entry "to be revoked", in memory. */
class MemoryRevocations implements RevocationStore {
  tokens: string[] = [];
  async load() {
    return [...this.tokens];
  }
  async save(tokens: readonly string[]) {
    this.tokens = [...tokens];
  }
}

class MemoryRefreshStore implements RefreshTokenStore {
  value: string | null = null;
  async load() {
    return this.value;
  }
  async save(token: string) {
    this.value = token;
  }
  async clear() {
    this.value = null;
  }
}

const pair = () => ({ accessToken: accessToken(), refreshToken: refreshToken() });
const bodyOf = (server: FakeServer, request: Parameters<FakeServer['json']>[0]) =>
  server.json(request) as { refreshToken: string };

let server: FakeServer;
let store: MemoryRevocations;
let queue: RevocationQueue;
let consoleSpies: jest.SpyInstance[] = [];

beforeEach(() => {
  server = new FakeServer();
  store = new MemoryRevocations();
  queue = new RevocationQueue(createHttpClient({ baseUrl: BASE, fetch: server.fetch }), store);
  consoleSpies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((method) =>
    jest.spyOn(console, method).mockImplementation(() => undefined),
  );
});

afterEach(() => {
  // No refresh or access token ever reaches the device log.
  for (const spy of consoleSpies) {
    expect(spy).not.toHaveBeenCalled();
    spy.mockRestore();
  }
});

describe('RevocationQueue', () => {
  it('keeps each token once and at most a few, the oldest goes first', async () => {
    const tokens = Array.from({ length: MAX_PENDING_REVOCATIONS + 1 }, () => refreshToken());
    for (const token of tokens) await queue.enqueue(token);
    await queue.enqueue(tokens[1]!);
    expect(store.tokens).toEqual([tokens[2], tokens[3], tokens[1]]);
  });

  it('refreshes, keeps the successor BEFORE the logout, logs out, then removes the entry', async () => {
    const queued = refreshToken();
    const rotated = pair();
    await queue.enqueue(queued);
    let keptDuringLogout: string[] = [];
    server.on(REFRESH, ok(rotated)).on(LOGOUT, () => {
      keptDuringLogout = [...store.tokens];
      return noContent()();
    });

    await queue.drain();

    expect(bodyOf(server, server.calls(REFRESH)[0]!)).toEqual({ refreshToken: queued });
    const logout = server.calls(LOGOUT)[0]!;
    expect(logout.headers.Authorization).toBe(`Bearer ${rotated.accessToken}`);
    expect(bodyOf(server, logout)).toEqual({ refreshToken: rotated.refreshToken });
    expect(keptDuringLogout).toEqual([rotated.refreshToken]);
    expect(store.tokens).toEqual([]);
  });

  it.each([401, 403])(
    '%i at the refresh: closed on the server already, the entry goes',
    async (status) => {
      await queue.enqueue(refreshToken());
      server.on(REFRESH, problem(status));
      await queue.drain();
      expect(server.calls(LOGOUT)).toHaveLength(0);
      expect(store.tokens).toEqual([]);
    },
  );

  it.each([401, 403])('%i at the logout: the entry goes too', async (status) => {
    await queue.enqueue(refreshToken());
    server.on(REFRESH, ok(pair())).on(LOGOUT, problem(status));
    await queue.drain();
    expect(store.tokens).toEqual([]);
  });

  it('no network: the entry stays, the run stops at the first one (no loop)', async () => {
    const first = refreshToken();
    const second = refreshToken();
    await queue.enqueue(first);
    await queue.enqueue(second);
    server.on(REFRESH, networkDown());

    await queue.drain();

    expect(server.calls(REFRESH)).toHaveLength(1);
    expect(store.tokens).toEqual([first, second]);
  });

  it.each([
    ['a 5xx', problem(503)],
    ['a 429', problem(429, {}, { 'Retry-After': '30' })],
    ['no answer', networkDown()],
  ])(
    '%s at the logout keeps the successor (the queued token is dead after the rotation)',
    async (_name, answer) => {
      await queue.enqueue(refreshToken());
      const rotated = pair();
      server.on(REFRESH, ok(rotated)).on(LOGOUT, answer);
      await queue.drain();
      expect(store.tokens).toEqual([rotated.refreshToken]);
    },
  );

  it('an unreadable refresh answer drops the entry', async () => {
    await queue.enqueue(refreshToken());
    server.on(REFRESH, ok({ unexpected: true }));
    await queue.drain();
    expect(server.calls(LOGOUT)).toHaveLength(0);
    expect(store.tokens).toEqual([]);
  });

  it('one run at a time: a second drain joins the first', async () => {
    await queue.enqueue(refreshToken());
    server.on(REFRESH, ok(pair())).on(LOGOUT, noContent());
    await Promise.all([queue.drain(), queue.drain()]);
    expect(server.calls(REFRESH)).toHaveLength(1);
  });

  it('an empty queue sends nothing', async () => {
    await queue.drain();
    expect(server.requests).toHaveLength(0);
  });
});

describe('drainOnReconnect', () => {
  it('drains only when the network comes back, not on the first or a repeated signal', () => {
    let emit: (online: boolean) => void = () => undefined;
    const drain = jest.fn(async () => undefined);
    const stop = drainOnReconnect(
      {
        subscribe: (listener) => {
          emit = listener;
          return () => undefined;
        },
      },
      drain,
    );
    emit(true);
    emit(true);
    expect(drain).not.toHaveBeenCalled();
    emit(false);
    emit(true);
    expect(drain).toHaveBeenCalledTimes(1);
    emit(false);
    emit(false);
    emit(true);
    expect(drain).toHaveBeenCalledTimes(2);
    stop();
  });
});

describe('offline sign-out (MOB-010)', () => {
  function manager(refreshStore = new MemoryRefreshStore()) {
    const http = createHttpClient({ baseUrl: BASE, fetch: server.fetch });
    return new SessionManager({
      http,
      store: refreshStore,
      lifecycle: voiceSessionLifecycle(new VoiceSession(new MockVoiceClient())),
      cleanup: new SessionCleanup(),
      revocations: new RevocationQueue(http, store),
      sleep: async () => undefined,
      random: () => 0,
      setTimer: () => 0,
      clearTimer: () => undefined,
    });
  }

  async function signedIn(m: SessionManager) {
    const tokens = pair();
    server.once('POST /api/auth/login', ok({ ...tokens, tokenType: 'Bearer', expiresIn: 900 }));
    await m.signIn({
      tenantId: '11111111-2222-4333-8444-555555555555',
      email: 'a@b.pl',
      password: 'Secret123',
    });
    return tokens;
  }

  it('clears the local session at once, keeps the token queued, revokes it at the next start', async () => {
    const refreshStore = new MemoryRefreshStore();
    const first = manager(refreshStore);
    const tokens = await signedIn(first);
    server.on(LOGOUT, networkDown());

    const done = first.signOut();
    expect(first.getState()).toEqual({ kind: 'signedOut', notice: 'signedOut' });
    await done;

    expect(refreshStore.value).toBeNull();
    expect(store.tokens).toEqual([tokens.refreshToken]);

    // Next app start, network back: the queue is drained in restore().
    const rotated = pair();
    // (`once`: before the standing "no network" answer of the logout)
    server.on(REFRESH, ok(rotated)).once(LOGOUT, noContent());
    const next = manager(refreshStore);
    await next.restore();
    await next.drainRevocations();

    expect(bodyOf(server, server.calls(REFRESH)[0]!)).toEqual({
      refreshToken: tokens.refreshToken,
    });
    expect(bodyOf(server, server.calls(LOGOUT).at(-1)!)).toEqual({
      refreshToken: rotated.refreshToken,
    });
    expect(store.tokens).toEqual([]);
  });

  it('the token is queued BEFORE the Keystore forgets it (no moment it is in neither, N2)', async () => {
    const refreshStore = new MemoryRefreshStore();
    const m = manager(refreshStore);
    const tokens = await signedIn(m);
    server.on(LOGOUT, networkDown());
    const queuedAtClear: string[][] = [];
    const clear = refreshStore.clear.bind(refreshStore);
    refreshStore.clear = async () => {
      queuedAtClear.push([...store.tokens]);
      await clear();
    };

    await m.signOut();

    expect(queuedAtClear).toEqual([[tokens.refreshToken]]);
  });

  it('killed between the queue and the Keystore clear: the next start revokes, never resumes (N2)', async () => {
    const refreshStore = new MemoryRefreshStore();
    const tokens = pair();
    // What a kill right after the enqueue leaves behind: the token in both places.
    refreshStore.value = tokens.refreshToken;
    store.tokens = [tokens.refreshToken];
    const rotated = pair();
    server.on(REFRESH, ok(rotated)).on(LOGOUT, noContent());

    const next = manager(refreshStore);
    await next.restore();
    await next.drainRevocations();

    expect(next.getState()).toEqual({ kind: 'signedOut', notice: null });
    expect(refreshStore.value).toBeNull();
    // One refresh only, by the queue, followed by its logout: the session was not resumed.
    expect(server.calls(REFRESH)).toHaveLength(1);
    expect(bodyOf(server, server.calls(LOGOUT)[0]!)).toEqual({
      refreshToken: rotated.refreshToken,
    });
    expect(store.tokens).toEqual([]);
  });

  it('a slow Keystore read: the queue is checked before the drain empties it (R1)', async () => {
    const refreshStore = new MemoryRefreshStore();
    const tokens = pair();
    refreshStore.value = tokens.refreshToken;
    store.tokens = [tokens.refreshToken];
    let releaseLoad: () => void = () => undefined;
    const load = refreshStore.load.bind(refreshStore);
    refreshStore.load = () =>
      new Promise<string | null>((resolve) => {
        releaseLoad = () => void load().then(resolve);
      });
    server.on(REFRESH, ok(pair())).on(LOGOUT, noContent());

    const next = manager(refreshStore);
    const restoring = next.restore();
    await new Promise((resolve) => setTimeout(resolve, 0));
    // Nothing is drained while the restore still decides about the stored token.
    expect(server.calls(REFRESH)).toHaveLength(0);
    releaseLoad();
    await restoring;
    await next.drainRevocations();

    expect(next.getState()).toEqual({ kind: 'signedOut', notice: null });
    expect(refreshStore.value).toBeNull();
    expect(server.calls(REFRESH)).toHaveLength(1); // the queue's, not a resumed session's
    expect(store.tokens).toEqual([]);
  });

  it('a sign-out the server confirmed leaves nothing queued', async () => {
    const m = manager();
    await signedIn(m);
    server.on(LOGOUT, noContent());
    await m.signOut();
    expect(server.calls(LOGOUT)).toHaveLength(1);
    expect(store.tokens).toEqual([]);
  });

  it('a 401 of the logout (family already closed) leaves nothing queued', async () => {
    const m = manager();
    await signedIn(m);
    server.on(LOGOUT, problem(401));
    await m.signOut();
    expect(store.tokens).toEqual([]);
  });
});
