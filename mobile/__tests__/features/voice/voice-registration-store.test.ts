import type { CallPermissions, CallPermissionsPort } from '@/features/voice/call-permissions';
import { PresenceHeartbeat } from '@/features/voice/presence-heartbeat';
import {
  DEVICE_REFUSED_LIMIT,
  VoiceRegistrationStore,
  classify,
  isReadyForCalls,
} from '@/features/voice/voice-registration-store';
import { HttpError, NetworkError, createHttpClient } from '@/services/api';
import type { SessionState } from '@/services/auth/session-manager';
import type { AgentStatus, WsEvent } from '@/shared/models';

import { FakeServer, networkDown, noContent, ok, problem } from '../../support/fake-server';

const BASE = 'http://localhost:8080';
const ID = '0b6f6c2e-4f1e-4b8e-9d0a-0000000000aa';
const DEVICE_PUT = `PUT /api/agent/me/mobile-devices/${ID}`;
const TOKEN = 'POST /api/telephony/voice-token/mobile';
const ENDPOINT_GET = 'GET /api/agent/me/voice-endpoint';
const ENDPOINT_PUT = 'PUT /api/agent/me/voice-endpoint';
const HEARTBEAT = `POST /api/agent/me/mobile-devices/${ID}/heartbeat`;
const NOW = 1_800_000_000_000;
const DEVICE = {
  platform: 'ANDROID' as const,
  appVersion: '0.1.0',
  osVersion: '17',
  deviceModel: 'Test phone',
};
const SIGNED_IN = { kind: 'signedIn', user: { userId: 'u-1' } } as unknown as SessionState;
const GRANTED: CallPermissions = {
  microphone: 'granted',
  notifications: 'granted',
  bluetooth: 'granted',
};

const tokenAnswer = (token = 'voice-token') =>
  ok({ token, identity: 'agent', ttlSeconds: 3600, expiresAt: '2027-01-15T09:00:00Z' });
const endpointAnswer = (endpoint: 'WEB' | 'MOBILE') =>
  ok({ endpoint, changedAt: null, mobileDeviceAvailable: true });

let server: FakeServer;
let now: number;
let timers: { callback: () => void; ms: number; cancelled: boolean }[];
let state: SessionState;
let sessionListeners: Set<() => void>;
let connectListeners: Set<() => void>;
let eventListeners: Set<(event: WsEvent) => void>;
let appListeners: Set<(state: 'active' | 'background') => void>;
let networkListeners: Set<(online: boolean) => void>;
let status: { status: AgentStatus | null; loading: boolean; changing: AgentStatus | null };
let statusListeners: Set<() => void>;
let session: {
  getState: () => SessionState;
  subscribe: (listener: () => void) => () => void;
  refreshSession: jest.Mock<Promise<string>, []>;
  signOut: jest.Mock<Promise<void>, [string?]>;
  settled: () => Promise<void>;
};
let voiceSession: {
  register: jest.Mock<Promise<void>, [string, number]>;
  expiresAt: jest.Mock<number | null, []>;
};
let permissions: { [K in keyof CallPermissionsPort]: jest.Mock };
let agentStatus: {
  getSnapshot: () => typeof status;
  subscribe: (listener: () => void) => () => void;
  change: jest.Mock<Promise<void>, [AgentStatus]>;
  manualOffline: jest.Mock<boolean, []>;
  readCount?: () => number;
  subscribeReads?: (listener: () => void) => () => void;
};
let settled: Promise<void>;
let store: VoiceRegistrationStore;
let consoleSpies: jest.SpyInstance[] = [];

const flush = async () => {
  for (let i = 0; i < 15; i += 1) await new Promise<void>((resolve) => setTimeout(resolve, 0));
};
const setSession = async (next: SessionState) => {
  state = next;
  for (const listener of [...sessionListeners]) listener();
  await flush();
};
const setStatus = (next: Partial<typeof status>) => {
  status = { ...status, ...next };
  for (const listener of [...statusListeners]) listener();
};
const foreground = async (next: 'active' | 'background') => {
  for (const listener of [...appListeners]) listener(next);
  await flush();
};
const pendingTimers = () => timers.filter((t) => !t.cancelled);
const fireTimers = async () => {
  const due = pendingTimers();
  for (const timer of due) timer.cancelled = true;
  for (const timer of due) timer.callback();
  await flush();
};
const snapshot = () => store.getSnapshot();

beforeEach(() => {
  server = new FakeServer();
  now = NOW;
  timers = [];
  state = { kind: 'signedOut', notice: null };
  sessionListeners = new Set();
  connectListeners = new Set();
  eventListeners = new Set();
  appListeners = new Set();
  networkListeners = new Set();
  statusListeners = new Set();
  status = { status: 'OFFLINE', loading: false, changing: null };
  session = {
    getState: () => state,
    subscribe: (listener) => {
      sessionListeners.add(listener);
      return () => void sessionListeners.delete(listener);
    },
    refreshSession: jest.fn(async () => 'new-access'),
    signOut: jest.fn(async () => undefined),
    settled: () => settled,
  };
  let registeredUntil: number | null = null;
  voiceSession = {
    register: jest.fn(async (_token: string, expiresAt: number) => {
      registeredUntil = expiresAt;
    }),
    expiresAt: jest.fn(() => registeredUntil),
  };
  permissions = {
    check: jest.fn(async () => GRANTED),
    request: jest.fn(async () => GRANTED),
    openSettings: jest.fn(async () => undefined),
  };
  agentStatus = {
    getSnapshot: () => status,
    subscribe: (listener) => {
      statusListeners.add(listener);
      return () => void statusListeners.delete(listener);
    },
    change: jest.fn(async (next: AgentStatus) => setStatus({ status: next })),
    manualOffline: jest.fn(() => false),
  };
  settled = Promise.resolve();
  server
    .on(DEVICE_PUT, ok({}))
    .on(TOKEN, tokenAnswer())
    .on(ENDPOINT_GET, endpointAnswer('WEB'))
    .on(ENDPOINT_PUT, (request) =>
      endpointAnswer((server.json(request) as { endpoint: 'WEB' | 'MOBILE' }).endpoint)(),
    );
  const client = createHttpClient({ baseUrl: BASE, fetch: server.fetch });
  store = new VoiceRegistrationStore({
    http: () => client,
    session,
    voiceSession,
    installationId: { get: async () => ID },
    device: () => DEVICE,
    permissions,
    realtime: {
      onConnect: (listener) => {
        connectListeners.add(listener);
        return () => void connectListeners.delete(listener);
      },
      onEvent: (listener) => {
        eventListeners.add(listener);
        return () => void eventListeners.delete(listener);
      },
    },
    appState: {
      current: () => 'active',
      subscribe: (listener) => {
        appListeners.add(listener);
        return () => void appListeners.delete(listener);
      },
    },
    network: {
      isOnline: () => true,
      subscribe: (listener) => {
        networkListeners.add(listener);
        return () => void networkListeners.delete(listener);
      },
    },
    agentStatus,
    now: () => now,
    setTimer: (callback, ms) => {
      const timer = { callback, ms, cancelled: false };
      timers.push(timer);
      return timer;
    },
    clearTimer: (handle) => {
      (handle as { cancelled: boolean }).cancelled = true;
    },
    random: () => 0,
  });
  consoleSpies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((method) =>
    jest.spyOn(console, method).mockImplementation(() => undefined),
  );
  store.start();
});

afterEach(() => {
  store.stop();
  // No Voice token, FCM token or number ever reaches the device log.
  for (const spy of consoleSpies) {
    expect(spy).not.toHaveBeenCalled();
    spy.mockRestore();
  }
});

describe('registration after sign-in', () => {
  it('registers the device, fetches a mobile Voice token, registers Voice, reads the channel', async () => {
    expect(snapshot().registration).toBe('idle');
    await setSession(SIGNED_IN);

    expect(server.json(server.calls(DEVICE_PUT)[0]!)).toEqual(DEVICE);
    expect(server.json(server.calls(TOKEN)[0]!)).toEqual({
      installationId: ID,
      platform: 'ANDROID',
    });
    expect(voiceSession.register).toHaveBeenCalledWith('voice-token', NOW + (3600 - 30) * 1000);
    expect(snapshot()).toMatchObject({
      registration: 'registered',
      problem: null,
      endpoint: 'WEB',
    });
    expect(isReadyForCalls(snapshot())).toBe(false);
    // The token is renewed 5 min before its end.
    expect(pendingTimers().map((t) => t.ms)).toEqual([(3600 - 30) * 1000 - 5 * 60_000]);
  });

  it('a return to the foreground registers the device again (last_seen, ADR-19)', async () => {
    await setSession(SIGNED_IN);
    now += 31_000; // past the 30 s after the last accepted PUT (F1)
    await foreground('background');
    await foreground('active');
    expect(server.calls(DEVICE_PUT)).toHaveLength(2);
    // The token still has most of its life: no new one.
    expect(server.calls(TOKEN)).toHaveLength(1);
    expect(server.calls(ENDPOINT_GET).length).toBeGreaterThanOrEqual(2);
  });

  it('quick returns to the foreground send one PUT, not one each (F1)', async () => {
    await setSession(SIGNED_IN);
    expect(server.calls(DEVICE_PUT)).toHaveLength(1);
    for (let i = 0; i < 4; i += 1) {
      now += 2_000;
      await foreground('background');
      await foreground('active');
    }
    expect(server.calls(DEVICE_PUT)).toHaveLength(1);
    // The channel is still read for each return (the entry of the automatic AVAILABLE).
    expect(server.calls(ENDPOINT_GET).length).toBeGreaterThanOrEqual(5);

    now += 31_000;
    await foreground('background');
    await foreground('active');
    expect(server.calls(DEVICE_PUT)).toHaveLength(2);
  });

  it('no second PUT while one is in flight; the return still reads the channel (F1)', async () => {
    let answer: (response: Response) => void = () => undefined;
    server.once(DEVICE_PUT, () => new Promise<Response>((resolve) => (answer = resolve)));
    await setSession(SIGNED_IN);
    expect(server.calls(DEVICE_PUT)).toHaveLength(1);
    await foreground('background');
    await foreground('active');
    await foreground('background');
    await foreground('active');
    answer(ok({})());
    await flush();
    expect(server.calls(DEVICE_PUT)).toHaveLength(1);
    expect(snapshot().registration).toBe('registered');
  });

  it('the returns from our own permission dialogs send no PUT, also long after the last one (F1)', async () => {
    await setSession(SIGNED_IN);
    now += 10 * 60_000;
    // Microphone, notifications, Bluetooth: each system dialog sends the app to the background.
    permissions.request.mockImplementationOnce(async () => {
      for (let i = 0; i < 3; i += 1) {
        await foreground('background');
        await foreground('active');
      }
      return GRANTED;
    });
    await store.requestPermissions();
    await flush();
    expect(server.calls(DEVICE_PUT)).toHaveLength(1);

    // A real visit afterwards registers again.
    await foreground('background');
    await foreground('active');
    expect(server.calls(DEVICE_PUT)).toHaveLength(2);
  });

  it('VOICE_ENDPOINT_CHANGED and a reconnect read the channel again (GET is the truth)', async () => {
    await setSession(SIGNED_IN);
    server.once(ENDPOINT_GET, endpointAnswer('MOBILE'));
    for (const listener of eventListeners) {
      listener({ eventType: 'VOICE_ENDPOINT_CHANGED', payload: {} } as unknown as WsEvent);
    }
    await flush();
    expect(snapshot().endpoint).toBe('MOBILE');
    for (const listener of connectListeners) listener();
    await flush();
    expect(snapshot().endpoint).toBe('WEB');
  });

  it('the end of the session forgets everything (idle, timers cancelled)', async () => {
    await setSession(SIGNED_IN);
    await setSession({ kind: 'signedOut', notice: 'signedOut' });
    expect(snapshot().registration).toBe('idle');
    expect(pendingTimers()).toEqual([]);
  });
});

describe('403 / 422 of the device and the token (BE-352, BE-407)', () => {
  it.each(['MOBILE_DEVICE_NOT_ACTIVE', 'MOBILE_DEVICE_SESSION_MISMATCH'])(
    '%s: the device is registered again in this session, then the token is retried',
    async (code) => {
      server.once(TOKEN, problem(403, { code }));
      await setSession(SIGNED_IN);
      expect(server.calls(DEVICE_PUT)).toHaveLength(2);
      expect(server.calls(TOKEN)).toHaveLength(2);
      expect(snapshot().registration).toBe('registered');
    },
  );

  it('refused again after the new registration: no loop, a later retry with backoff', async () => {
    server.once(TOKEN, problem(403, { code: 'MOBILE_DEVICE_SESSION_MISMATCH' }));
    server.once(TOKEN, problem(403, { code: 'MOBILE_DEVICE_SESSION_MISMATCH' }));
    await setSession(SIGNED_IN);
    expect(server.calls(DEVICE_PUT)).toHaveLength(2);
    expect(server.calls(TOKEN)).toHaveLength(2);
    expect(snapshot()).toMatchObject({ registration: 'retrying', problem: 'unavailable' });
  });

  it('403 MOBILE_APP_DISABLED at the device PUT: stopped with its own problem, nothing retried', async () => {
    server.once(DEVICE_PUT, problem(403, { code: 'MOBILE_APP_DISABLED' }));
    await setSession(SIGNED_IN);
    expect(snapshot()).toMatchObject({ registration: 'blocked', problem: 'appDisabled' });
    expect(server.calls(TOKEN)).toHaveLength(0);
    expect(pendingTimers()).toEqual([]);
  });

  it('403 MOBILE_ROLE_NOT_ALLOWED at the device PUT: another problem, nothing retried', async () => {
    server.once(DEVICE_PUT, problem(403, { code: 'MOBILE_ROLE_NOT_ALLOWED' }));
    await setSession(SIGNED_IN);
    expect(snapshot()).toMatchObject({ registration: 'blocked', problem: 'roleNotAllowed' });
    expect(server.calls(DEVICE_PUT)).toHaveLength(1);
    expect(pendingTimers()).toEqual([]);
  });

  it('403 without a code (not an AGENT token): "no access", nothing retried', async () => {
    server.once(DEVICE_PUT, problem(403));
    await setSession(SIGNED_IN);
    expect(snapshot()).toMatchObject({ registration: 'blocked', problem: 'forbidden' });
    expect(pendingTimers()).toEqual([]);
  });

  it('422 of the token: one refresh of the access token and a retry', async () => {
    server.once(TOKEN, problem(422));
    await setSession(SIGNED_IN);
    expect(session.refreshSession).toHaveBeenCalledTimes(1);
    expect(server.calls(TOKEN)).toHaveLength(2);
    expect(snapshot().registration).toBe('registered');
    expect(session.signOut).not.toHaveBeenCalled();
  });

  it('422 again after the refresh: a local sign-out with "session expired"', async () => {
    server.once(TOKEN, problem(422)).once(TOKEN, problem(422));
    await setSession(SIGNED_IN);
    expect(session.refreshSession).toHaveBeenCalledTimes(1);
    expect(session.signOut).toHaveBeenCalledWith('sessionExpired');
  });

  it('422 of the device PUT is a session error too', async () => {
    server.once(DEVICE_PUT, problem(422));
    await setSession(SIGNED_IN);
    expect(session.refreshSession).toHaveBeenCalledTimes(1);
    expect(server.calls(DEVICE_PUT)).toHaveLength(2);
    expect(snapshot().registration).toBe('registered');
  });
});

describe('telephony not set up and transient failures', () => {
  it('409 PUSH_NOT_CONFIGURED: stopped with the instruction, "try again" tries once more', async () => {
    server.once(TOKEN, problem(409, { code: 'PUSH_NOT_CONFIGURED' }));
    await setSession(SIGNED_IN);
    expect(snapshot()).toMatchObject({ registration: 'blocked', problem: 'pushNotConfigured' });
    expect(pendingTimers()).toEqual([]);

    store.retry();
    await flush();
    expect(snapshot().registration).toBe('registered');
  });

  it('404 TWILIO_APIKEY_MISSING: "telephony not set up"', async () => {
    server.once(TOKEN, problem(404, { code: 'TWILIO_APIKEY_MISSING' }));
    await setSession(SIGNED_IN);
    expect(snapshot()).toMatchObject({
      registration: 'blocked',
      problem: 'telephonyNotConfigured',
    });
  });

  it('502 PUSH_PROVISIONING_FAILED: retried with backoff, without a new device registration', async () => {
    server.once(TOKEN, problem(502, { code: 'PUSH_PROVISIONING_FAILED' }));
    await setSession(SIGNED_IN);
    expect(snapshot()).toMatchObject({
      registration: 'retrying',
      problem: 'unavailable',
      retryAt: NOW + 2_000,
    });

    await fireTimers();

    expect(server.calls(DEVICE_PUT)).toHaveLength(1);
    expect(server.calls(TOKEN)).toHaveLength(2);
    expect(snapshot().registration).toBe('registered');
  });

  it('the waits grow and nothing is retried in the background', async () => {
    server.once(TOKEN, networkDown()).once(TOKEN, networkDown());
    await setSession(SIGNED_IN);
    expect(pendingTimers().map((t) => t.ms)).toEqual([2_000]);
    await fireTimers();
    expect(pendingTimers().map((t) => t.ms)).toEqual([5_000]);
    await foreground('background');
    expect(pendingTimers()).toEqual([]);
    // The next foreground tries again at once.
    await foreground('active');
    expect(snapshot().registration).toBe('registered');
  });

  it('a failed voice.register is transient: retried later', async () => {
    voiceSession.register.mockRejectedValueOnce(new Error('sdk'));
    await setSession(SIGNED_IN);
    expect(snapshot()).toMatchObject({ registration: 'retrying', problem: 'unavailable' });
  });
});

describe('automatic AVAILABLE (owner decision 2026-12-26)', () => {
  it('on sign-in, only from OFFLINE and only when this phone is the active channel', async () => {
    server.once(ENDPOINT_GET, endpointAnswer('MOBILE'));
    await setSession(SIGNED_IN);
    expect(isReadyForCalls(snapshot())).toBe(true);
    expect(agentStatus.change).toHaveBeenCalledWith('AVAILABLE');
    expect(agentStatus.change).toHaveBeenCalledTimes(1);
  });

  it('on EVERY return to the foreground: the server set OFFLINE in the background (S4)', async () => {
    server.on(ENDPOINT_GET, endpointAnswer('MOBILE'));
    server.once(ENDPOINT_GET, endpointAnswer('MOBILE'));
    await setSession(SIGNED_IN);
    expect(agentStatus.change).toHaveBeenCalledTimes(1);

    for (const round of [2, 3]) {
      await foreground('background');
      // Presence lost while away (until BE-358): the server's OFFLINE, not the agent's.
      setStatus({ status: 'OFFLINE' });
      server.once(ENDPOINT_GET, endpointAnswer('MOBILE'));
      await foreground('active');
      expect(agentStatus.change).toHaveBeenCalledTimes(round);
      expect(agentStatus.change).toHaveBeenLastCalledWith('AVAILABLE');
    }
  });

  it('not after the agent chose OFFLINE by hand in this session; again after another own pick', async () => {
    server.once(ENDPOINT_GET, endpointAnswer('MOBILE'));
    await setSession(SIGNED_IN);
    expect(agentStatus.change).toHaveBeenCalledTimes(1);

    agentStatus.manualOffline.mockReturnValue(true);
    setStatus({ status: 'OFFLINE' });
    await foreground('background');
    server.once(ENDPOINT_GET, endpointAnswer('MOBILE'));
    await foreground('active');
    expect(agentStatus.change).toHaveBeenCalledTimes(1);

    agentStatus.manualOffline.mockReturnValue(false);
    await foreground('background');
    server.once(ENDPOINT_GET, endpointAnswer('MOBILE'));
    await foreground('active');
    expect(agentStatus.change).toHaveBeenCalledTimes(2);
  });

  it('waits for a status read made after the return (not the one from before the background)', async () => {
    let reads = 0;
    const readListeners = new Set<() => void>();
    agentStatus.readCount = () => reads;
    agentStatus.subscribeReads = (listener) => {
      readListeners.add(listener);
      return () => void readListeners.delete(listener);
    };
    const read = (next: AgentStatus) => {
      reads += 1;
      setStatus({ status: next });
      for (const listener of [...readListeners]) listener();
    };
    status = { status: 'AVAILABLE', loading: false, changing: null };
    server.once(ENDPOINT_GET, endpointAnswer('MOBILE'));
    await setSession(SIGNED_IN);
    read('AVAILABLE');
    expect(agentStatus.change).not.toHaveBeenCalled();

    await foreground('background');
    server.once(ENDPOINT_GET, endpointAnswer('MOBILE'));
    await foreground('active');
    // The snapshot still shows AVAILABLE from before: nothing decided yet.
    expect(agentStatus.change).not.toHaveBeenCalled();
    read('OFFLINE');
    expect(agentStatus.change).toHaveBeenCalledWith('AVAILABLE');
  });

  it('not when the microphone or notifications were taken away (S2)', async () => {
    permissions.check.mockResolvedValue({ ...GRANTED, microphone: 'denied' });
    server.once(ENDPOINT_GET, endpointAnswer('MOBILE'));
    await setSession(SIGNED_IN);
    expect(snapshot()).toMatchObject({ registration: 'registered', endpoint: 'MOBILE' });
    expect(isReadyForCalls(snapshot())).toBe(false);
    expect(store.readyForCalls()).toBe(false);
    expect(agentStatus.change).not.toHaveBeenCalled();
  });

  it.each(['BREAK', 'AFTER_CONTACT', 'BUSY', 'AVAILABLE'] as const)(
    '%s stays as it is',
    async (current) => {
      status = { status: current, loading: false, changing: null };
      server.once(ENDPOINT_GET, endpointAnswer('MOBILE'));
      await setSession(SIGNED_IN);
      expect(agentStatus.change).not.toHaveBeenCalled();
    },
  );

  it('not when calls go to the browser (WEB)', async () => {
    await setSession(SIGNED_IN);
    expect(snapshot().endpoint).toBe('WEB');
    expect(agentStatus.change).not.toHaveBeenCalled();
  });

  it('not when the Voice registration failed', async () => {
    server.once(ENDPOINT_GET, endpointAnswer('MOBILE'));
    server.once(TOKEN, problem(409, { code: 'PUSH_NOT_CONFIGURED' }));
    await setSession(SIGNED_IN);
    expect(isReadyForCalls(snapshot())).toBe(false);
    expect(agentStatus.change).not.toHaveBeenCalled();
  });

  it('waits for the status to be known, then decides', async () => {
    status = { status: null, loading: true, changing: null };
    server.once(ENDPOINT_GET, endpointAnswer('MOBILE'));
    await setSession(SIGNED_IN);
    expect(agentStatus.change).not.toHaveBeenCalled();
    setStatus({ status: 'OFFLINE', loading: false });
    expect(agentStatus.change).toHaveBeenCalledWith('AVAILABLE');
  });

  it('isReadyForCalls needs the permissions read and granted', () => {
    const ready = {
      registration: 'registered',
      problem: null,
      retryAt: null,
      endpoint: 'MOBILE',
      switching: null,
      switchError: null,
      permissions: GRANTED,
    } as const;
    expect(isReadyForCalls(ready)).toBe(true);
    expect(isReadyForCalls({ ...ready, permissions: null })).toBe(false);
    expect(
      isReadyForCalls({ ...ready, permissions: { ...GRANTED, notifications: 'blocked' } }),
    ).toBe(false);
    expect(isReadyForCalls({ ...ready, endpoint: 'WEB' })).toBe(false);
  });

  it('not after the entry window (the phone became ready much later)', async () => {
    server.once(TOKEN, networkDown());
    server.once(ENDPOINT_GET, endpointAnswer('MOBILE'));
    await setSession(SIGNED_IN);
    now += 3 * 60_000;
    await fireTimers();
    expect(isReadyForCalls(snapshot())).toBe(true);
    expect(agentStatus.change).not.toHaveBeenCalled();
  });
});

describe('"Odbieraj na tym urządzeniu" and back', () => {
  it('asks for the permissions, then PUT MOBILE; the server answer is the truth', async () => {
    await setSession(SIGNED_IN);
    await store.takeCalls();
    expect(permissions.request).toHaveBeenCalledTimes(1);
    expect(server.json(server.calls(ENDPOINT_PUT)[0]!)).toEqual({ endpoint: 'MOBILE' });
    expect(snapshot()).toMatchObject({ endpoint: 'MOBILE', switching: null, switchError: null });
    expect(store.readyForCalls()).toBe(true);
    // From an OFFLINE the agent did not choose: the take-over sets AVAILABLE (F2).
    expect(agentStatus.change).toHaveBeenCalledTimes(1);
    expect(agentStatus.change).toHaveBeenCalledWith('AVAILABLE');

    await store.useWeb();
    expect(server.json(server.calls(ENDPOINT_PUT)[1]!)).toEqual({ endpoint: 'WEB' });
    expect(snapshot().endpoint).toBe('WEB');
  });

  it('take-over without a permission dialog (already granted): AVAILABLE from OFFLINE (F2)', async () => {
    await setSession(SIGNED_IN); // the server reset the channel to WEB: the sign-in did nothing
    expect(agentStatus.change).not.toHaveBeenCalled();
    now += 60 * 60_000; // long after the entry of the sign-in

    await store.takeCalls();

    expect(agentStatus.change).toHaveBeenCalledTimes(1);
    expect(agentStatus.change).toHaveBeenCalledWith('AVAILABLE');
    expect(server.calls(DEVICE_PUT)).toHaveLength(1);
  });

  it('take-over with the permission dialogs: AVAILABLE once, no extra device PUT (F1, F2)', async () => {
    permissions.check.mockResolvedValue({ ...GRANTED, microphone: 'undetermined' });
    await setSession(SIGNED_IN);
    now += 60 * 60_000;
    permissions.request.mockImplementationOnce(async () => {
      for (let i = 0; i < 2; i += 1) {
        await foreground('background');
        await foreground('active');
      }
      permissions.check.mockResolvedValue(GRANTED);
      return GRANTED;
    });

    await store.takeCalls();
    await flush();

    expect(snapshot()).toMatchObject({ endpoint: 'MOBILE', switching: null });
    expect(agentStatus.change).toHaveBeenCalledTimes(1);
    expect(agentStatus.change).toHaveBeenCalledWith('AVAILABLE');
    expect(server.calls(DEVICE_PUT)).toHaveLength(1);
  });

  it('take-over after a hand-picked OFFLINE, or from BREAK: the status stays (F2)', async () => {
    agentStatus.manualOffline.mockReturnValue(true);
    await setSession(SIGNED_IN);
    await store.takeCalls();
    expect(snapshot().endpoint).toBe('MOBILE');
    expect(agentStatus.change).not.toHaveBeenCalled();

    await store.useWeb();
    agentStatus.manualOffline.mockReturnValue(false);
    setStatus({ status: 'BREAK' });
    await store.takeCalls();
    expect(agentStatus.change).not.toHaveBeenCalled();
  });

  it('a channel read during the take-over does not spend its entry (F2)', async () => {
    await setSession(SIGNED_IN);
    let answer: (response: Response) => void = () => undefined;
    server.once(ENDPOINT_PUT, () => new Promise<Response>((resolve) => (answer = resolve)));
    const taking = store.takeCalls();
    await flush();
    // The live link reconnects meanwhile: its read still says WEB.
    for (const listener of [...connectListeners]) listener();
    await flush();
    expect(agentStatus.change).not.toHaveBeenCalled();

    // The switch is answered after that read, so the channel is read once more (the server
    // now says MOBILE).
    server.once(ENDPOINT_GET, endpointAnswer('MOBILE'));
    answer(endpointAnswer('MOBILE')());
    await taking;
    await flush();
    expect(snapshot().endpoint).toBe('MOBILE');
    expect(agentStatus.change).toHaveBeenCalledWith('AVAILABLE');
  });

  it('a refused take-over sets nothing (F2)', async () => {
    server.once(ENDPOINT_PUT, problem(409, { code: 'CALL_IN_PROGRESS' }));
    await setSession(SIGNED_IN);
    await store.takeCalls();
    await flush();
    expect(snapshot()).toMatchObject({ endpoint: 'WEB', switchError: 'callInProgress' });
    expect(agentStatus.change).not.toHaveBeenCalled();
  });

  it('without the microphone or notifications nothing is sent', async () => {
    permissions.request.mockResolvedValueOnce({ ...GRANTED, microphone: 'blocked' });
    await setSession(SIGNED_IN);
    await store.takeCalls();
    expect(server.calls(ENDPOINT_PUT)).toHaveLength(0);
    expect(snapshot()).toMatchObject({
      switchError: 'permissions',
      permissions: { microphone: 'blocked' },
    });
  });

  it('"allow" asks once at a time and clears the permission error once granted', async () => {
    permissions.request.mockResolvedValueOnce({ ...GRANTED, notifications: 'denied' });
    await setSession(SIGNED_IN);
    await store.takeCalls();
    expect(snapshot().switchError).toBe('permissions');

    await Promise.all([store.requestPermissions(), store.requestPermissions()]);
    expect(permissions.request).toHaveBeenCalledTimes(2);
    expect(snapshot()).toMatchObject({ switchError: null, permissions: GRANTED });
  });

  it.each([
    [problem(409, { code: 'CALL_IN_PROGRESS' }), 'callInProgress'],
    [problem(503, {}, { 'Retry-After': '1' }), 'busy'],
    [problem(500), 'failed'],
  ] as const)('a refused switch shows its error (%#)', async (answer, error) => {
    await setSession(SIGNED_IN);
    server.once(ENDPOINT_PUT, answer);
    await store.takeCalls();
    await flush();
    expect(snapshot()).toMatchObject({ switchError: error, endpoint: 'WEB', switching: null });
  });

  it('409 NO_ACTIVE_DEVICE registers the device again', async () => {
    await setSession(SIGNED_IN);
    server.once(ENDPOINT_PUT, problem(409, { code: 'NO_ACTIVE_DEVICE' }));
    await store.takeCalls();
    await flush();
    expect(snapshot().switchError).toBe('noDevice');
    expect(server.calls(DEVICE_PUT)).toHaveLength(2);
  });

  it('nothing to switch before the registration succeeded', async () => {
    server.once(DEVICE_PUT, problem(403, { code: 'MOBILE_APP_DISABLED' }));
    await setSession(SIGNED_IN);
    await store.takeCalls();
    expect(permissions.request).not.toHaveBeenCalled();
    expect(server.calls(ENDPOINT_PUT)).toHaveLength(0);
  });
});

describe('bounded refusals, renewals and races (N1, N7, S1)', () => {
  it(`NOT_ACTIVE again and again: stopped after ${DEVICE_REFUSED_LIMIT} attempts, "try again" starts over`, async () => {
    for (let i = 0; i < 2 * DEVICE_REFUSED_LIMIT; i += 1) {
      server.once(TOKEN, problem(403, { code: 'MOBILE_DEVICE_NOT_ACTIVE' }));
    }
    await setSession(SIGNED_IN);
    for (let i = 1; i < DEVICE_REFUSED_LIMIT; i += 1) {
      expect(snapshot()).toMatchObject({ registration: 'retrying', problem: 'unavailable' });
      await fireTimers();
    }
    expect(snapshot()).toMatchObject({ registration: 'blocked', problem: 'deviceRefused' });
    expect(pendingTimers()).toEqual([]);
    // Each attempt: the token, one re-registration, the token again (the first attempt also
    // starts with its own PUT); then nothing more.
    expect(server.calls(DEVICE_PUT)).toHaveLength(DEVICE_REFUSED_LIMIT + 1);
    expect(server.calls(TOKEN)).toHaveLength(2 * DEVICE_REFUSED_LIMIT);

    // The server accepts the phone again (e.g. after the administrator's fix): "try again" works.
    store.retry();
    await flush();
    expect(snapshot()).toMatchObject({ registration: 'registered', problem: null });
  });

  it('the renewal timer fetches a new Voice token without registering the device again', async () => {
    await setSession(SIGNED_IN);
    server.once(TOKEN, tokenAnswer('renewed-voice-token'));
    now += (3600 - 30) * 1000 - 5 * 60_000;

    await fireTimers();

    expect(server.calls(DEVICE_PUT)).toHaveLength(1);
    expect(server.calls(TOKEN)).toHaveLength(2);
    expect(voiceSession.register).toHaveBeenLastCalledWith(
      'renewed-voice-token',
      now + (3600 - 30) * 1000,
    );
    expect(snapshot().registration).toBe('registered');
    // And the next renewal is planned.
    expect(pendingTimers()).toHaveLength(1);
  });

  it('a sign-out during an attempt: its late answers change nothing, Voice is not registered', async () => {
    let release: (response: Response) => void = () => undefined;
    server.once(TOKEN, () => new Promise<Response>((resolve) => (release = resolve)));
    await setSession(SIGNED_IN);
    expect(snapshot().registration).toBe('registering');

    await setSession({ kind: 'signedOut', notice: 'signedOut' });
    release(tokenAnswer()());
    await flush();

    expect(voiceSession.register).not.toHaveBeenCalled();
    expect(snapshot().registration).toBe('idle');
    expect(pendingTimers()).toEqual([]);
  });

  it('an older channel answer never overwrites a newer one (endpointSeq)', async () => {
    await setSession(SIGNED_IN);
    let first: (response: Response) => void = () => undefined;
    server.once(ENDPOINT_GET, () => new Promise<Response>((resolve) => (first = resolve)));
    server.once(ENDPOINT_GET, endpointAnswer('MOBILE'));
    for (const listener of connectListeners) listener();
    for (const listener of connectListeners) listener();
    await flush();
    expect(snapshot().endpoint).toBe('MOBILE');

    first(endpointAnswer('WEB')());
    await flush();
    expect(snapshot().endpoint).toBe('MOBILE');
  });

  it('a sign-in right after a sign-out waits for the last session to finish (S1)', async () => {
    let finish: () => void = () => undefined;
    settled = new Promise<void>((resolve) => (finish = resolve));
    await setSession(SIGNED_IN);
    expect(server.calls(DEVICE_PUT)).toHaveLength(0);
    expect(pendingTimers().map((t) => t.ms)).toEqual([20_000]);

    finish();
    await flush();
    expect(server.calls(DEVICE_PUT)).toHaveLength(1);
    expect(snapshot().registration).toBe('registered');
  });

  it('a hanging end of the last session delays the registration at most 20 s', async () => {
    settled = new Promise<void>(() => undefined);
    await setSession(SIGNED_IN);
    expect(server.calls(DEVICE_PUT)).toHaveLength(0);
    await fireTimers();
    expect(server.calls(DEVICE_PUT)).toHaveLength(1);
  });
});

describe('classify', () => {
  const http = (status: number, code?: string) =>
    new HttpError('POST', '/x', status, code ? { code } : null, null);

  it.each([
    [http(403, 'MOBILE_APP_DISABLED'), 'appDisabled'],
    [http(403, 'MOBILE_ROLE_NOT_ALLOWED'), 'roleNotAllowed'],
    [http(403, 'MOBILE_DEVICE_NOT_ACTIVE'), 'unavailable'],
    [http(403), 'forbidden'],
    [http(409, 'PUSH_NOT_CONFIGURED'), 'pushNotConfigured'],
    [http(404, 'TWILIO_APIKEY_MISSING'), 'telephonyNotConfigured'],
    [http(502, 'PUSH_PROVISIONING_FAILED'), 'unavailable'],
    [http(429), 'unavailable'],
    [new NetworkError('POST', '/x', new TypeError()), 'unavailable'],
    [http(400), 'failed'],
  ] as const)('%# → %s', (error, expected) => {
    expect(classify(error)).toBe(expected);
  });
});

it('no network answer for the device PUT keeps it retrying, and the network return tries again', async () => {
  server.once(DEVICE_PUT, networkDown());
  await setSession(SIGNED_IN);
  expect(snapshot().registration).toBe('retrying');
  for (const listener of networkListeners) listener(false);
  for (const listener of networkListeners) listener(true);
  await flush();
  expect(snapshot().registration).toBe('registered');
});

describe('presence heartbeat with the registration (MOB-029)', () => {
  const NOT_ACTIVE = problem(403, { code: 'MOBILE_DEVICE_NOT_ACTIVE' });
  let heartbeat: PresenceHeartbeat;

  const returnToApp = async () => {
    now += 2_000; // within 30 s of the last accepted PUT: the return itself sends none (F1)
    await foreground('background');
    await foreground('active');
  };
  const timerOf = (ms: number) => pendingTimers().find((t) => t.ms === ms);
  /** The renewal of the first token: 5 min before its end (TTL 3600 s - 30 s). */
  const RENEW_MS = (3600 - 30) * 1000 - 5 * 60_000;

  beforeEach(() => {
    server.on(HEARTBEAT, noContent());
    const client = createHttpClient({ baseUrl: BASE, fetch: server.fetch });
    heartbeat = new PresenceHeartbeat({
      http: () => client,
      session,
      installationId: { get: async () => ID },
      device: store,
      appState: {
        current: () => 'active',
        subscribe: (listener) => {
          appListeners.add(listener);
          return () => void appListeners.delete(listener);
        },
      },
      intervalMs: null,
      now: () => now,
    });
    heartbeat.start();
  });

  afterEach(() => heartbeat.stop());

  it('the device counts as registered only after the PUT of this session', async () => {
    expect(store.isDeviceRegistered()).toBe(false);
    await returnToApp();
    expect(server.calls(HEARTBEAT)).toHaveLength(0);

    await setSession(SIGNED_IN);
    expect(store.isDeviceRegistered()).toBe(true);
    await returnToApp();
    expect(server.calls(HEARTBEAT)).toHaveLength(1);

    await setSession({ kind: 'signedOut', notice: 'signedOut' });
    expect(store.isDeviceRegistered()).toBe(false);
    await returnToApp();
    expect(server.calls(HEARTBEAT)).toHaveLength(1);
  });

  it('403 NOT_ACTIVE: PUT of the device again, one more heartbeat, the channel read again', async () => {
    await setSession(SIGNED_IN);
    const reads = server.calls(ENDPOINT_GET).length;
    server.once(HEARTBEAT, NOT_ACTIVE);
    await returnToApp();
    expect(server.calls(DEVICE_PUT)).toHaveLength(2);
    expect(server.calls(HEARTBEAT)).toHaveLength(2);
    // The return reads it once; the new registration once more (a revocation moved it to WEB).
    expect(server.calls(ENDPOINT_GET).length).toBeGreaterThanOrEqual(reads + 2);
    expect(snapshot().registration).toBe('registered');
    expect(store.isDeviceRegistered()).toBe(true);
  });

  it('joins the PUT of the return in flight instead of sending a second one', async () => {
    await setSession(SIGNED_IN);
    let answer: (response: Response) => void = () => undefined;
    server.once(DEVICE_PUT, () => new Promise<Response>((resolve) => (answer = resolve)));
    server.once(HEARTBEAT, NOT_ACTIVE);
    now += 31_000; // past the F1 debounce: the return registers the device itself
    await foreground('background');
    await foreground('active');
    expect(server.calls(DEVICE_PUT)).toHaveLength(2);
    expect(server.calls(HEARTBEAT)).toHaveLength(1);

    answer(ok({})());
    await flush();
    expect(server.calls(DEVICE_PUT)).toHaveLength(2);
    expect(server.calls(HEARTBEAT)).toHaveLength(2);
  });

  it('refused again: MOB-010 path (a later attempt with backoff registers again), no loop', async () => {
    await setSession(SIGNED_IN);
    server.once(HEARTBEAT, NOT_ACTIVE).once(HEARTBEAT, NOT_ACTIVE);
    await returnToApp();
    expect(server.calls(DEVICE_PUT)).toHaveLength(2);
    expect(server.calls(HEARTBEAT)).toHaveLength(2);
    // The phone stays registered for Voice (the binding outlives it); a retry is scheduled.
    expect(snapshot().registration).toBe('registered');
    expect(store.isDeviceRegistered()).toBe(false);
    const retry = timerOf(2_000);
    expect(retry).toBeDefined();

    retry!.cancelled = true;
    retry!.callback();
    await flush();
    // The retry registers the device (no skip after the refusal); no heartbeat of its own.
    expect(server.calls(DEVICE_PUT)).toHaveLength(3);
    expect(server.calls(HEARTBEAT)).toHaveLength(2);
    expect(store.isDeviceRegistered()).toBe(true);
    expect(timerOf(2_000)).toBeUndefined();
  });

  it('after a refusal the next return registers at once (no F1 debounce), then heartbeats', async () => {
    await setSession(SIGNED_IN);
    server.once(HEARTBEAT, NOT_ACTIVE).once(HEARTBEAT, NOT_ACTIVE);
    await returnToApp();
    expect(server.calls(HEARTBEAT)).toHaveLength(2);
    expect(server.calls(DEVICE_PUT)).toHaveLength(2);

    // Within 30 s of the heartbeat's PUT: the return still registers the device (its PUT
    // refreshes last_seen too); the device is not registered yet when the heartbeat looks.
    await returnToApp();
    expect(server.calls(DEVICE_PUT)).toHaveLength(3);
    expect(server.calls(HEARTBEAT)).toHaveLength(2);
    expect(store.isDeviceRegistered()).toBe(true);
    await returnToApp();
    expect(server.calls(HEARTBEAT)).toHaveLength(3);
    // Back to F1: an accepted PUT just now, so this return sent none.
    expect(server.calls(DEVICE_PUT)).toHaveLength(3);
  });

  /** Returns until the device is registered again, then one that sends the heartbeats. */
  const refusalCycle = async () => {
    for (let i = 0; i < 3 && !store.isDeviceRegistered(); i += 1) await returnToApp();
    await returnToApp();
  };

  it(`${DEVICE_REFUSED_LIMIT} refusals in a row, each after an accepted PUT: stopped (N1), no more PUTs`, async () => {
    await setSession(SIGNED_IN);
    // Every heartbeat refused (a standing `on` would queue behind the 204 of beforeEach).
    for (let i = 0; i < 4 * DEVICE_REFUSED_LIMIT; i += 1) server.once(HEARTBEAT, NOT_ACTIVE);
    await returnToApp();
    for (let i = 1; i < DEVICE_REFUSED_LIMIT; i += 1) {
      expect(snapshot().registration).not.toBe('blocked');
      await refusalCycle();
    }
    expect(server.calls(HEARTBEAT)).toHaveLength(2 * DEVICE_REFUSED_LIMIT);
    expect(snapshot()).toMatchObject({ registration: 'blocked', problem: 'deviceRefused' });
    expect(store.isDeviceRegistered()).toBe(false);
    expect(timerOf(2_000) ?? timerOf(5_000) ?? timerOf(15_000)).toBeUndefined();

    const puts = server.calls(DEVICE_PUT).length;
    for (let i = 0; i < 3; i += 1) {
      now += 31_000;
      await foreground('background');
      await foreground('active');
    }
    expect(server.calls(DEVICE_PUT)).toHaveLength(puts);
    expect(server.calls(HEARTBEAT)).toHaveLength(2 * DEVICE_REFUSED_LIMIT);

    // "Try again" starts over (a new run of refusals), with a new token and its renewal.
    const tokens = server.calls(TOKEN).length;
    store.retry();
    await flush();
    expect(snapshot().registration).toBe('registered');
    expect(store.isDeviceRegistered()).toBe(true);
    expect(server.calls(TOKEN)).toHaveLength(tokens + 1);
    expect(timerOf(RENEW_MS)).toBeDefined();
  });

  it('the stop also cancels the token renewal: past its time no PUT and no token', async () => {
    await setSession(SIGNED_IN);
    expect(timerOf(RENEW_MS)).toBeDefined();
    for (let i = 0; i < 4 * DEVICE_REFUSED_LIMIT; i += 1) server.once(HEARTBEAT, NOT_ACTIVE);
    await returnToApp();
    for (let i = 1; i < DEVICE_REFUSED_LIMIT; i += 1) await refusalCycle();
    expect(snapshot()).toMatchObject({ registration: 'blocked', problem: 'deviceRefused' });

    const puts = server.calls(DEVICE_PUT).length;
    const tokens = server.calls(TOKEN).length;
    expect(pendingTimers()).toEqual([]);
    now += RENEW_MS + 60_000;
    await fireTimers();
    expect(server.calls(DEVICE_PUT)).toHaveLength(puts);
    expect(server.calls(TOKEN)).toHaveLength(tokens);
    expect(snapshot().registration).toBe('blocked');
  });

  it('an accepted heartbeat ends the run: the count starts again', async () => {
    await setSession(SIGNED_IN);
    for (let i = 1; i < DEVICE_REFUSED_LIMIT; i += 1) {
      server.once(HEARTBEAT, NOT_ACTIVE).once(HEARTBEAT, NOT_ACTIVE);
      await refusalCycle();
    }
    // A 204 now (the standing answer), then refusals again: not stopped after one more.
    await refusalCycle();
    server.once(HEARTBEAT, NOT_ACTIVE).once(HEARTBEAT, NOT_ACTIVE);
    await refusalCycle();
    expect(snapshot().registration).not.toBe('blocked');
  });

  it('403 MOBILE_APP_DISABLED at the new PUT: stopped with its problem, no second heartbeat', async () => {
    await setSession(SIGNED_IN);
    server.once(HEARTBEAT, NOT_ACTIVE);
    server.once(DEVICE_PUT, problem(403, { code: 'MOBILE_APP_DISABLED' }));
    await returnToApp();
    expect(server.calls(HEARTBEAT)).toHaveLength(1);
    expect(snapshot()).toMatchObject({ registration: 'blocked', problem: 'appDisabled' });
  });

  it('no network for the new PUT: backoff of the registration, the heartbeat is not retried', async () => {
    await setSession(SIGNED_IN);
    server.once(HEARTBEAT, NOT_ACTIVE);
    server.once(DEVICE_PUT, networkDown());
    await returnToApp();
    expect(server.calls(HEARTBEAT)).toHaveLength(1);
    expect(timerOf(2_000)).toBeDefined();
    expect(store.isDeviceRegistered()).toBe(false);
  });
});
