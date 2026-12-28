import {
  HEARTBEAT_INTERVAL_MS,
  HEARTBEAT_MIN_GAP_MS,
  PresenceHeartbeat,
  type HeartbeatDevicePort,
  type PresenceHeartbeatOptions,
} from '@/features/voice/presence-heartbeat';
import { createHttpClient } from '@/services/api';
import type { SessionState } from '@/services/auth/session-manager';

import { FakeServer, networkDown, noContent, problem } from '../../support/fake-server';

const BASE = 'http://localhost:8080';
const ID = '0b6f6c2e-4f1e-4b8e-9d0a-0000000000aa';
const HEARTBEAT = `POST /api/agent/me/mobile-devices/${ID}/heartbeat`;
const NOW = 1_800_000_000_000;
const SIGNED_IN = { kind: 'signedIn', user: { userId: 'u-1' } } as unknown as SessionState;
const SIGNED_OUT = { kind: 'signedOut', notice: 'signedOut' } as unknown as SessionState;
const NOT_ACTIVE = problem(403, { code: 'MOBILE_DEVICE_NOT_ACTIVE' });

let server: FakeServer;
let now: number;
let timers: { callback: () => void; ms: number; at: number; cancelled: boolean }[];
let state: SessionState;
let appState: string;
let sessionListeners: Set<() => void>;
let appListeners: Set<(state: string) => void>;
let device: { [K in keyof HeartbeatDevicePort]: jest.Mock };
let heartbeat: PresenceHeartbeat;
let consoleSpies: jest.SpyInstance[] = [];

/**
 * Lets the async work run until it is quiet: no new request, port call or timer for a few turns
 * of the event loop (each turn drains the microtasks of the fetch double and the client).
 */
const flush = async () => {
  const fingerprint = () =>
    [
      server.requests.length,
      timers.length,
      ...Object.values(device).map((mock) => mock.mock.calls.length),
    ].join();
  let last = fingerprint();
  for (let quiet = 0, turns = 0; quiet < 3 && turns < 100; turns += 1) {
    await new Promise<void>((resolve) => setTimeout(resolve, 0));
    const next = fingerprint();
    quiet = next === last ? quiet + 1 : 0;
    last = next;
  }
};
const setSession = async (next: SessionState) => {
  state = next;
  for (const listener of [...sessionListeners]) listener();
  await flush();
};
const setAppState = async (next: 'active' | 'background' | 'inactive') => {
  appState = next;
  for (const listener of [...appListeners]) listener(next);
  await flush();
};
const returnToApp = async () => {
  await setAppState('background');
  await setAppState('active');
};
const pendingTimers = () => timers.filter((t) => !t.cancelled);
/** Moves the clock and fires the timers that are due by then. */
const tick = async (ms: number) => {
  now += ms;
  const due = pendingTimers().filter((t) => t.at <= now);
  for (const timer of due) timer.cancelled = true;
  for (const timer of due) timer.callback();
  await flush();
};
const beats = () => server.calls(HEARTBEAT).length;

function create(overrides: Partial<PresenceHeartbeatOptions> = {}): PresenceHeartbeat {
  const client = createHttpClient({ baseUrl: BASE, fetch: server.fetch });
  return new PresenceHeartbeat({
    http: () => client,
    session: {
      getState: () => state,
      subscribe: (listener) => {
        sessionListeners.add(listener);
        return () => void sessionListeners.delete(listener);
      },
    },
    installationId: { get: async () => ID },
    device,
    appState: {
      current: () => appState,
      subscribe: (listener) => {
        appListeners.add(listener);
        return () => void appListeners.delete(listener);
      },
    },
    now: () => now,
    setTimer: (callback, ms) => {
      const timer = { callback, ms, at: now + ms, cancelled: false };
      timers.push(timer);
      return timer;
    },
    clearTimer: (handle) => {
      (handle as { cancelled: boolean }).cancelled = true;
    },
    ...overrides,
  });
}

beforeEach(() => {
  server = new FakeServer().on(HEARTBEAT, noContent());
  now = NOW;
  timers = [];
  state = SIGNED_IN;
  appState = 'active';
  sessionListeners = new Set();
  appListeners = new Set();
  device = {
    isDeviceRegistered: jest.fn(() => true),
    registerDeviceAgain: jest.fn(async () => true),
    heartbeatRefused: jest.fn(),
    heartbeatAccepted: jest.fn(),
  };
  consoleSpies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((method) =>
    jest.spyOn(console, method).mockImplementation(() => undefined),
  );
  heartbeat = create();
  heartbeat.start();
});

afterEach(() => {
  heartbeat.stop();
  // No token and no installation id in the device log: nothing is logged at all.
  for (const spy of consoleSpies) {
    expect(spy).not.toHaveBeenCalled();
    spy.mockRestore();
  }
});

describe('return to the foreground', () => {
  it('sends a heartbeat with the installation id of the registration (204)', async () => {
    expect(beats()).toBe(0); // the start itself: the registration's PUT refreshes last_seen
    await returnToApp();
    expect(beats()).toBe(1);
    expect(server.json(server.calls(HEARTBEAT)[0]!)).toBeUndefined();
  });

  it('sends one on EVERY return, also right after the last one', async () => {
    await returnToApp();
    now += 1_000;
    await returnToApp();
    now += 1_000;
    await returnToApp();
    expect(beats()).toBe(3);
  });

  it('inactive is still the foreground (as for the registration): no return, the timer stays', async () => {
    await setAppState('inactive');
    expect(pendingTimers()).toHaveLength(1);
    await setAppState('active');
    expect(beats()).toBe(0);
    await setAppState('background');
    await setAppState('inactive');
    expect(beats()).toBe(1);
  });

  it('an accepted heartbeat is reported to the registration (ends a run of refusals)', async () => {
    await returnToApp();
    expect(device.heartbeatAccepted).toHaveBeenCalledTimes(1);
    expect(device.heartbeatRefused).not.toHaveBeenCalled();
  });

  it('nothing while the app is in the background', async () => {
    await setAppState('background');
    await tick(HEARTBEAT_INTERVAL_MS);
    await tick(HEARTBEAT_INTERVAL_MS);
    expect(beats()).toBe(0);
    expect(pendingTimers()).toEqual([]);
  });

  it('nothing while signed out', async () => {
    await setSession(SIGNED_OUT);
    await returnToApp();
    expect(beats()).toBe(0);
    expect(device.isDeviceRegistered).not.toHaveBeenCalled();
  });

  it('nothing while the device is not registered in this session', async () => {
    device.isDeviceRegistered.mockReturnValue(false);
    await returnToApp();
    expect(beats()).toBe(0);
  });

  it('one at a time: a return while one is in flight sends none', async () => {
    let answer: (response: Response) => void = () => undefined;
    server.once(HEARTBEAT, () => new Promise<Response>((resolve) => (answer = resolve)));
    await returnToApp();
    await returnToApp();
    expect(beats()).toBe(1);
    answer(noContent()());
    await flush();
    await returnToApp();
    expect(beats()).toBe(2);
  });
});

describe('failures', () => {
  it.each([
    ['no network', networkDown()],
    ['5xx', problem(503)],
    ['429', problem(429)],
  ])('%s: no retry, the next return sends a new one', async (_name, answer) => {
    server.once(HEARTBEAT, answer);
    await returnToApp();
    expect(beats()).toBe(1);
    await tick(HEARTBEAT_MIN_GAP_MS - 1);
    expect(beats()).toBe(1);
    expect(device.registerDeviceAgain).not.toHaveBeenCalled();

    await returnToApp();
    expect(beats()).toBe(2);
  });

  it('403 MOBILE_DEVICE_NOT_ACTIVE: the device is registered again, then ONE more heartbeat', async () => {
    server.once(HEARTBEAT, NOT_ACTIVE);
    await returnToApp();
    expect(device.registerDeviceAgain).toHaveBeenCalledTimes(1);
    expect(beats()).toBe(2);
    expect(device.heartbeatRefused).not.toHaveBeenCalled();
    expect(device.heartbeatAccepted).toHaveBeenCalledTimes(1);
  });

  it('refused again after the new registration: handed to the registration, no loop', async () => {
    server.once(HEARTBEAT, NOT_ACTIVE).once(HEARTBEAT, NOT_ACTIVE);
    await returnToApp();
    expect(device.registerDeviceAgain).toHaveBeenCalledTimes(1);
    expect(beats()).toBe(2);
    expect(device.heartbeatRefused).toHaveBeenCalledTimes(1);
    expect(device.heartbeatAccepted).not.toHaveBeenCalled();
    expect(device.heartbeatRefused.mock.calls[0]![0]).toMatchObject({
      status: 403,
      code: 'MOBILE_DEVICE_NOT_ACTIVE',
    });
    // Nothing more on its own: no timer of a retry, no third heartbeat.
    await tick(HEARTBEAT_MIN_GAP_MS - 1);
    expect(beats()).toBe(2);
  });

  it('the new registration failed: no second heartbeat (its error path is the registration)', async () => {
    server.once(HEARTBEAT, NOT_ACTIVE);
    device.registerDeviceAgain.mockResolvedValue(false);
    await returnToApp();
    expect(device.registerDeviceAgain).toHaveBeenCalledTimes(1);
    expect(beats()).toBe(1);
    expect(device.heartbeatRefused).not.toHaveBeenCalled();
  });

  it('a network error of the second heartbeat is dropped (not a refusal)', async () => {
    server.once(HEARTBEAT, NOT_ACTIVE).once(HEARTBEAT, networkDown());
    await returnToApp();
    expect(beats()).toBe(2);
    expect(device.heartbeatRefused).not.toHaveBeenCalled();
  });

  it.each([
    'MOBILE_APP_DISABLED',
    'MOBILE_ROLE_NOT_ALLOWED',
    'MOBILE_DEVICE_SESSION_MISMATCH',
    undefined,
  ])('403 %s: no new registration, nothing more (the session manager handles it)', async (code) => {
    server.once(HEARTBEAT, problem(403, code ? { code } : {}));
    await returnToApp();
    expect(beats()).toBe(1);
    expect(device.registerDeviceAgain).not.toHaveBeenCalled();
    expect(device.heartbeatRefused).not.toHaveBeenCalled();
    expect(device.heartbeatAccepted).not.toHaveBeenCalled();
  });

  it('a port that breaks its contract (rejects) ends the heartbeat quietly', async () => {
    server.once(HEARTBEAT, NOT_ACTIVE);
    device.registerDeviceAgain.mockRejectedValueOnce(new Error('broken'));
    await returnToApp();
    expect(beats()).toBe(1);
    await returnToApp();
    expect(beats()).toBe(2); // not stuck in flight
  });
});

describe('foreground timer', () => {
  it('while the app stays active: one every period', async () => {
    expect(pendingTimers().map((t) => t.ms)).toEqual([HEARTBEAT_INTERVAL_MS]);
    await tick(HEARTBEAT_INTERVAL_MS);
    expect(beats()).toBe(1);
    await tick(HEARTBEAT_INTERVAL_MS);
    expect(beats()).toBe(2);
    expect(pendingTimers()).toHaveLength(1);
  });

  it('at most once per 60 s, also with a shorter period', async () => {
    heartbeat.stop();
    timers = [];
    heartbeat = create({ intervalMs: 20_000 });
    heartbeat.start();

    await returnToApp(); // sent now
    expect(beats()).toBe(1);
    await tick(20_000);
    await tick(20_000);
    expect(beats()).toBe(1); // 40 s after the last one
    await tick(20_000);
    expect(beats()).toBe(2); // 60 s
    await tick(20_000);
    expect(beats()).toBe(2);
  });

  it('a return restarts the period: no tick right after the heartbeat of the return', async () => {
    await tick(HEARTBEAT_INTERVAL_MS - 1_000);
    await returnToApp();
    expect(beats()).toBe(1);
    await tick(1_000); // the old period would have ended now
    expect(beats()).toBe(1);
    await tick(HEARTBEAT_INTERVAL_MS - 1_000);
    expect(beats()).toBe(2);
  });

  it('a tick with the device not registered sends nothing (and keeps ticking)', async () => {
    device.isDeviceRegistered.mockReturnValue(false);
    await tick(HEARTBEAT_INTERVAL_MS);
    expect(beats()).toBe(0);
    expect(pendingTimers()).toHaveLength(1);

    device.isDeviceRegistered.mockReturnValue(true);
    await tick(HEARTBEAT_INTERVAL_MS);
    expect(beats()).toBe(1);
  });

  it('stops in the background and starts again on the return', async () => {
    await setAppState('background');
    expect(pendingTimers()).toEqual([]);
    await setAppState('active');
    expect(pendingTimers()).toHaveLength(1);
  });

  it('can be switched off', async () => {
    heartbeat.stop();
    timers = [];
    heartbeat = create({ intervalMs: null });
    heartbeat.start();
    expect(pendingTimers()).toEqual([]);
    await returnToApp();
    expect(beats()).toBe(1);
    expect(pendingTimers()).toEqual([]);
  });
});

describe('cleanup', () => {
  it('sign-out: the timer is cancelled and nothing is sent any more', async () => {
    await setSession(SIGNED_OUT);
    expect(pendingTimers()).toEqual([]);
    await returnToApp();
    expect(beats()).toBe(0);
  });

  it('an answer that comes after the sign-out does nothing more', async () => {
    let answer: (response: Response) => void = () => undefined;
    server.once(HEARTBEAT, () => new Promise<Response>((resolve) => (answer = resolve)));
    await returnToApp();
    await setSession(SIGNED_OUT);
    answer(NOT_ACTIVE());
    await flush();
    expect(device.registerDeviceAgain).not.toHaveBeenCalled();
    expect(beats()).toBe(1);
  });

  it('a new session after the sign-out sends again (not blocked by the old one in flight)', async () => {
    let answer: (response: Response) => void = () => undefined;
    server.once(HEARTBEAT, () => new Promise<Response>((resolve) => (answer = resolve)));
    await returnToApp();
    await setSession(SIGNED_OUT);
    await setSession({ kind: 'signedIn', user: { userId: 'u-2' } } as unknown as SessionState);
    expect(pendingTimers()).toHaveLength(1);
    await returnToApp();
    expect(beats()).toBe(2);
    answer(noContent()());
    await flush();
  });

  it('agent A -> agent B while a heartbeat of A is in flight: its answer is dropped', async () => {
    let answer: (response: Response) => void = () => undefined;
    server.once(HEARTBEAT, () => new Promise<Response>((resolve) => (answer = resolve)));
    await returnToApp();
    await setSession({ kind: 'signedIn', user: { userId: 'u-2' } } as unknown as SessionState);
    expect(pendingTimers()).toHaveLength(1); // B's timer

    answer(NOT_ACTIVE());
    await flush();
    // A's refusal does not touch B's registration.
    expect(device.registerDeviceAgain).not.toHaveBeenCalled();
    expect(device.heartbeatRefused).not.toHaveBeenCalled();
    // B is not blocked by A's heartbeat in flight.
    await returnToApp();
    expect(beats()).toBe(2);
    expect(device.heartbeatAccepted).toHaveBeenCalledTimes(1);
  });

  it('stop (unmount): no listener, no timer, nothing sent', async () => {
    heartbeat.stop();
    expect(sessionListeners.size).toBe(0);
    expect(appListeners.size).toBe(0);
    expect(pendingTimers()).toEqual([]);
    await returnToApp();
    expect(beats()).toBe(0);
  });
});
