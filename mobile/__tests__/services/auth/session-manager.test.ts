import { HttpError, InvalidResponseError, TimeoutError, createHttpClient } from '@/services/api';
import {
  IncompleteSessionError,
  NoSessionError,
  SessionCleanup,
  SessionEndedError,
  SessionManager,
  SignInExpiredError,
  deviceSessionLifecycle,
  voiceSessionLifecycle,
  type RefreshTokenStore,
} from '@/services/auth';
import { MockVoiceClient, VoiceClientError, VoiceSession } from '@/services/voice';

import {
  FakeServer,
  PROBLEMS,
  networkDown,
  noContent,
  ok,
  problem,
  rotatingRefresh,
} from '../../support/fake-server';
import { hangingResponse } from '../../support/fetch-mock';
import { accessToken, refreshToken } from '../../support/tokens';

const BASE = 'http://localhost:8080';
const INSTALLATION_ID = '0b6f6c2e-4f1e-4b8e-9d0a-0000000000bb';
const LOGIN = {
  tenantId: '11111111-2222-4333-8444-555555555555',
  email: 'a@b.pl',
  password: 'Secret123',
};

/** An in-memory Keystore that also records the order of its operations. */
class MemoryStore implements RefreshTokenStore {
  value: string | null = null;
  readonly log: string[] = [];
  async load() {
    this.log.push('load');
    return this.value;
  }
  async save(token: string) {
    this.log.push('save');
    this.value = token;
  }
  async clear() {
    this.log.push('clear');
    this.value = null;
  }
}

interface Setup {
  server: FakeServer;
  store: MemoryStore;
  voice: MockVoiceClient;
  voiceSession: VoiceSession;
  cleanup: SessionCleanup;
  manager: SessionManager;
  sleeps: number[];
  timers: { callback: () => void; ms: number }[];
}

function setup(
  options: {
    refreshTimeoutMs?: number;
    now?: () => number;
    hookTimeoutMs?: number;
    /** The MOB-010 device hook (fresh Voice token, unregister, DELETE) instead of the Voice one. */
    deviceHook?: boolean;
  } = {},
): Setup {
  const server = new FakeServer();
  const store = new MemoryStore();
  const voice = new MockVoiceClient();
  const voiceSession = new VoiceSession(voice);
  const cleanup = new SessionCleanup();
  const sleeps: number[] = [];
  const timers: { callback: () => void; ms: number }[] = [];
  const manager = new SessionManager({
    http: createHttpClient({ baseUrl: BASE, fetch: server.fetch }),
    store,
    lifecycle: options.deviceHook
      ? deviceSessionLifecycle({
          http: createHttpClient({ baseUrl: BASE, fetch: server.fetch }),
          voice: voiceSession,
          installationId: { get: async () => INSTALLATION_ID },
        })
      : voiceSessionLifecycle(voiceSession),
    cleanup,
    sleep: async (ms) => {
      sleeps.push(ms);
    },
    random: () => 0,
    setTimer: (callback, ms) => {
      timers.push({ callback, ms });
      return timers.length;
    },
    clearTimer: () => undefined,
    refreshTimeoutMs: options.refreshTimeoutMs,
    hookTimeoutMs: options.hookTimeoutMs,
    now: options.now,
  });
  return { server, store, voice, voiceSession, cleanup, manager, sleeps, timers };
}

/** Signs in without MFA; returns the tokens of the login. */
async function signedIn(s: Setup) {
  const tokens = { accessToken: accessToken(), refreshToken: refreshToken() };
  s.server.once('POST /api/auth/login', ok({ ...tokens, tokenType: 'Bearer', expiresIn: 900 }));
  await expect(s.manager.signIn(LOGIN)).resolves.toBe('signedIn');
  return tokens;
}

const bearerOf = (request: { headers: Record<string, string> }) => request.headers.Authorization;

let consoleSpies: jest.SpyInstance[] = [];
beforeEach(() => {
  consoleSpies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((method) =>
    jest.spyOn(console, method).mockImplementation(() => undefined),
  );
});
afterEach(() => {
  // No token, password or code ever reaches the device log (MOB-006).
  for (const spy of consoleSpies) {
    expect(spy).not.toHaveBeenCalled();
    spy.mockRestore();
  }
});

describe('sign-in', () => {
  it('without MFA: stores the refresh token and authorizes requests with the access token', async () => {
    const s = setup();
    const tokens = await signedIn(s);
    s.server.on('GET /api/users/me', ok({ firstName: 'Anna' }));

    await expect(s.manager.client.get('/api/users/me')).resolves.toEqual({ firstName: 'Anna' });

    expect(s.manager.getState()).toMatchObject({
      kind: 'signedIn',
      user: { role: 'AGENT', email: 'anna.agent@example.com', tenantName: 'Żółta Łódź sp. z o.o.' },
    });
    expect(s.store.value).toBe(tokens.refreshToken);
    expect(s.server.json(s.server.calls('POST /api/auth/login')[0]!)).toEqual(LOGIN);
    expect(bearerOf(s.server.calls('POST /api/auth/login')[0]!)).toBeUndefined();
    expect(bearerOf(s.server.calls('GET /api/users/me')[0]!)).toBe(`Bearer ${tokens.accessToken}`);
  });

  it('with MFA: nothing is stored and nothing else is sent until the code is accepted', async () => {
    const s = setup();
    const pending = { accessToken: accessToken({ pending: 'MFA' }), refreshToken: refreshToken() };
    const full = accessToken();
    s.server
      .once('POST /api/auth/login', ok({ ...pending, mfaRequired: true }))
      .once('POST /api/auth/mfa/verify', ok({ accessToken: full, tokenType: 'Bearer' }))
      .on('GET /api/users/me', ok({}));

    await expect(s.manager.signIn(LOGIN)).resolves.toBe('mfa');
    expect(s.manager.getState()).toMatchObject({ kind: 'pending', step: 'mfa' });
    expect(s.store.value).toBeNull();
    await expect(s.manager.client.get('/api/users/me')).rejects.toBeInstanceOf(
      IncompleteSessionError,
    );
    await expect(s.manager.getAccessToken()).rejects.toBeInstanceOf(IncompleteSessionError);
    expect(s.server.calls('GET /api/users/me')).toHaveLength(0);

    await expect(s.manager.verifyMfa('123456')).resolves.toBe('signedIn');

    const verify = s.server.calls('POST /api/auth/mfa/verify')[0]!;
    expect(bearerOf(verify)).toBe(`Bearer ${pending.accessToken}`);
    expect(s.server.json(verify)).toEqual({ code: '123456' });
    // mfa/verify returns no refresh token: the one of the login stays valid (BE-347).
    expect(s.store.value).toBe(pending.refreshToken);
    await s.manager.client.get('/api/users/me');
    expect(bearerOf(s.server.calls('GET /api/users/me')[0]!)).toBe(`Bearer ${full}`);
    expect(s.manager.getState().kind).toBe('signedIn');
  });

  it('forced password change before MFA: password -> code, in the order of the server', async () => {
    const s = setup();
    const first = {
      accessToken: accessToken({ pending: 'PASSWORD_CHANGE' }),
      refreshToken: refreshToken(),
    };
    const second = { accessToken: accessToken({ pending: 'MFA' }), refreshToken: refreshToken() };
    s.server
      .once('POST /api/auth/login', ok({ ...first, passwordResetRequired: true }))
      .once('POST /api/auth/change-password', ok({ ...second, mfaRequired: true }))
      .once('POST /api/auth/mfa/verify', ok({ accessToken: accessToken() }));

    await expect(s.manager.signIn(LOGIN)).resolves.toBe('passwordChange');
    expect(s.manager.getState()).toMatchObject({ kind: 'pending', step: 'passwordChange' });
    await expect(s.manager.verifyMfa('123456')).rejects.toBeInstanceOf(NoSessionError);

    await expect(s.manager.changePassword('Secret123', 'NewSecret1')).resolves.toBe('mfa');
    const change = s.server.calls('POST /api/auth/change-password')[0]!;
    expect(bearerOf(change)).toBe(`Bearer ${first.accessToken}`);
    expect(s.server.json(change)).toEqual({
      currentPassword: 'Secret123',
      newPassword: 'NewSecret1',
    });
    expect(s.store.value).toBeNull();

    await expect(s.manager.verifyMfa('654321')).resolves.toBe('signedIn');
    expect(bearerOf(s.server.calls('POST /api/auth/mfa/verify')[0]!)).toBe(
      `Bearer ${second.accessToken}`,
    );
    // The refresh token of change-password (the family rotated there) is the one kept.
    expect(s.store.value).toBe(second.refreshToken);
  });

  it('a code accepted while an administrator forced a password change leads to the password step', async () => {
    const s = setup();
    const pending = { accessToken: accessToken({ pending: 'MFA' }), refreshToken: refreshToken() };
    s.server.once('POST /api/auth/login', ok({ ...pending, mfaRequired: true })).once(
      'POST /api/auth/mfa/verify',
      ok({
        accessToken: accessToken({ pending: 'PASSWORD_CHANGE' }),
        passwordResetRequired: true,
      }),
    );

    await s.manager.signIn(LOGIN);
    await expect(s.manager.verifyMfa('123456')).resolves.toBe('passwordChange');

    expect(s.manager.getState()).toMatchObject({ kind: 'pending', step: 'passwordChange' });
    expect(s.store.value).toBeNull();
  });

  it('a wrong password (401) is the caller\u2019s error: no refresh, no "session expired"', async () => {
    const s = setup();
    await s.manager.restore();
    s.server.once('POST /api/auth/login', problem(401, PROBLEMS.invalidCredentials));

    const error = await s.manager.signIn(LOGIN).catch((e: unknown) => e);

    expect(error).toBeInstanceOf(HttpError);
    expect((error as HttpError).status).toBe(401);
    expect(s.manager.getState()).toEqual({ kind: 'signedOut', notice: null });
    expect(s.server.calls('POST /api/auth/refresh')).toHaveLength(0);
  });

  it('429 of the login limiter carries the Retry-After wait', async () => {
    const s = setup();
    await s.manager.restore();
    s.server.once(
      'POST /api/auth/login',
      problem(429, PROBLEMS.rateLimited(900), { 'Retry-After': '840' }),
    );

    const error = (await s.manager.signIn(LOGIN).catch((e: unknown) => e)) as HttpError;

    expect(error.status).toBe(429);
    expect(error.retryAfterSeconds).toBe(840);
    expect(s.manager.getState().kind).toBe('signedOut');
  });

  it('a wrong current password (401 of change-password) keeps the step and starts no refresh', async () => {
    const s = setup();
    s.server
      .once(
        'POST /api/auth/login',
        ok({
          accessToken: accessToken({ pending: 'PASSWORD_CHANGE' }),
          refreshToken: refreshToken(),
          passwordResetRequired: true,
        }),
      )
      .once('POST /api/auth/change-password', problem(401, PROBLEMS.invalidCredentials));
    await s.manager.signIn(LOGIN);

    await expect(s.manager.changePassword('wrong', 'NewSecret1')).rejects.toMatchObject({
      status: 401,
    });

    expect(s.manager.getState()).toMatchObject({ kind: 'pending', step: 'passwordChange' });
    expect(s.server.calls('POST /api/auth/refresh')).toHaveLength(0);
  });

  it('another role than AGENT is signed out at once (server-side too) and never stored', async () => {
    const s = setup();
    const tokens = {
      accessToken: accessToken({ role: 'SUPERVISOR' }),
      refreshToken: refreshToken(),
    };
    s.server.once('POST /api/auth/login', ok(tokens)).on('POST /api/auth/logout', noContent());

    await expect(s.manager.signIn(LOGIN)).resolves.toBe('roleNotAllowed');

    expect(s.manager.getState()).toEqual({ kind: 'signedOut', notice: null });
    expect(s.store.value).toBeNull();
    const logout = s.server.calls('POST /api/auth/logout')[0]!;
    expect(bearerOf(logout)).toBe(`Bearer ${tokens.accessToken}`);
    expect(s.server.json(logout)).toEqual({ refreshToken: tokens.refreshToken });
  });

  it('a pending token that expired is not sent (its 401 would read as a wrong code)', async () => {
    const s = setup();
    s.server.once(
      'POST /api/auth/login',
      ok({
        accessToken: accessToken({ pending: 'MFA', expiresIn: 2 }),
        refreshToken: refreshToken(),
        mfaRequired: true,
      }),
    );
    await s.manager.signIn(LOGIN);

    await expect(s.manager.verifyMfa('123456')).rejects.toBeInstanceOf(SignInExpiredError);

    expect(s.server.calls('POST /api/auth/mfa/verify')).toHaveLength(0);
    expect(s.manager.getState()).toEqual({ kind: 'signedOut', notice: 'signInTimedOut' });
  });

  it('leaving an unfinished login revokes it with the pending token', async () => {
    const s = setup();
    const pending = { accessToken: accessToken({ pending: 'MFA' }), refreshToken: refreshToken() };
    s.server
      .once('POST /api/auth/login', ok({ ...pending, mfaRequired: true }))
      .on('POST /api/auth/logout', noContent());
    await s.manager.signIn(LOGIN);

    await s.manager.cancelPendingSignIn();

    expect(s.manager.getState()).toEqual({ kind: 'signedOut', notice: null });
    expect(bearerOf(s.server.calls('POST /api/auth/logout')[0]!)).toBe(
      `Bearer ${pending.accessToken}`,
    );
  });
});

describe('signed-in requests and refresh', () => {
  it('403 MFA_REQUIRED is an answer, not a reason to refresh', async () => {
    const s = setup();
    await signedIn(s);
    s.server.on('GET /api/agent/me/voice-endpoint', problem(403, PROBLEMS.mfaRequired));

    await expect(s.manager.client.get('/api/agent/me/voice-endpoint')).rejects.toMatchObject({
      status: 403,
      code: 'MFA_REQUIRED',
    });

    expect(s.server.calls('POST /api/auth/refresh')).toHaveLength(0);
    expect(s.manager.getState().kind).toBe('signedIn');
  });

  it('refresh 200: the new refresh token is stored BEFORE the new access token is used', async () => {
    const s = setup();
    await signedIn(s);
    const rotated = { accessToken: accessToken(), refreshToken: refreshToken() };
    s.server
      .once('GET /api/users/me', problem(401, PROBLEMS.unauthorized))
      .on('GET /api/users/me', (request) => {
        // At the moment the new access token goes out, the Keystore already has the new refresh.
        expect(s.store.value).toBe(rotated.refreshToken);
        expect(bearerOf(request)).toBe(`Bearer ${rotated.accessToken}`);
        return ok({ firstName: 'Anna' })();
      })
      .on('POST /api/auth/refresh', ok(rotated));

    await expect(s.manager.client.get('/api/users/me')).resolves.toEqual({ firstName: 'Anna' });
    expect(s.server.calls('POST /api/auth/refresh')).toHaveLength(1);
  });

  it('tells token listeners about a refresh of a signed-in session, not about the sign-in', async () => {
    const s = setup();
    const refreshed = jest.fn();
    const throwing = jest.fn(() => {
      throw new Error('listener bug');
    });
    s.manager.onTokenRefreshed(throwing);
    const unsubscribe = s.manager.onTokenRefreshed(refreshed);
    await signedIn(s);
    expect(refreshed).not.toHaveBeenCalled();

    const rotated = { accessToken: accessToken(), refreshToken: refreshToken() };
    s.server.once('POST /api/auth/refresh', ok(rotated));
    // A failing listener does not fail the refresh.
    await expect(s.manager.refreshSession()).resolves.toBe(rotated.accessToken);
    expect(refreshed).toHaveBeenCalledTimes(1);
    expect(throwing).toHaveBeenCalledTimes(1);

    unsubscribe();
    s.server.once(
      'POST /api/auth/refresh',
      ok({ accessToken: accessToken(), refreshToken: refreshToken() }),
    );
    await s.manager.refreshSession();
    expect(refreshed).toHaveBeenCalledTimes(1);
  });

  it('parallel 401s cause exactly one refresh, and all requests are retried with its token', async () => {
    const s = setup();
    await signedIn(s);
    const rotated = { accessToken: accessToken(), refreshToken: refreshToken() };
    s.server
      .on('GET /api/a', (r) =>
        bearerOf(r) === `Bearer ${rotated.accessToken}` ? ok('a')() : problem(401)(),
      )
      .on('GET /api/b', (r) =>
        bearerOf(r) === `Bearer ${rotated.accessToken}` ? ok('b')() : problem(401)(),
      )
      .on('GET /api/c', (r) =>
        bearerOf(r) === `Bearer ${rotated.accessToken}` ? ok('c')() : problem(401)(),
      )
      .on('POST /api/auth/refresh', ok(rotated));

    await expect(
      Promise.all([
        s.manager.client.get('/api/a'),
        s.manager.client.get('/api/b'),
        s.manager.client.get('/api/c'),
      ]),
    ).resolves.toEqual(['a', 'b', 'c']);
    expect(s.server.calls('POST /api/auth/refresh')).toHaveLength(1);
  });

  it.each([
    ['401 invalid-token', 401, PROBLEMS.invalidToken],
    ['403 account-disabled', 403, PROBLEMS.accountDisabled],
  ])('a refused refresh (%s) ends the session as in step 6', async (_name, status, body) => {
    const s = setup();
    await signedIn(s);
    s.voiceSession.remember('voice-token', Date.now() + 3_600_000);
    const unregister = jest.spyOn(s.voice, 'unregister');
    const wiped = jest.fn();
    s.cleanup.register(wiped);
    s.server
      .on('GET /api/a', problem(401))
      .on('GET /api/b', problem(401))
      .on('POST /api/auth/refresh', problem(status, body));

    const results = await Promise.allSettled([
      s.manager.client.get('/api/a'),
      s.manager.client.get('/api/b'),
    ]);

    // Every queued request is dropped with the session.
    for (const result of results) {
      expect(result.status).toBe('rejected');
      expect((result as PromiseRejectedResult).reason).toBeInstanceOf(SessionEndedError);
    }
    expect(s.manager.getState()).toEqual({ kind: 'signedOut', notice: 'sessionExpired' });
    await s.manager.settled();
    expect(s.store.value).toBeNull();
    expect(wiped).toHaveBeenCalledTimes(1);
    expect(unregister).toHaveBeenCalledWith('voice-token');
    expect(s.server.calls('POST /api/auth/refresh')).toHaveLength(1);
    // Nothing is sent with a dead token.
    expect(s.server.calls('POST /api/auth/logout')).toHaveLength(0);
    expect(s.server.requests.some((r) => r.method === 'DELETE')).toBe(false);
    // And later requests are not sent at all.
    await expect(s.manager.client.get('/api/a')).rejects.toBeInstanceOf(NoSessionError);
  });

  it('a refused refresh still ends the session when voice.unregister fails', async () => {
    const s = setup();
    await signedIn(s);
    s.voiceSession.remember('voice-token', Date.now() + 3_600_000);
    s.voice.failNext('unregister', new VoiceClientError('SDK failure', 31000));
    const unregister = jest.spyOn(s.voice, 'unregister');
    s.server
      .on('GET /api/a', problem(401))
      .on('POST /api/auth/refresh', problem(401, PROBLEMS.invalidToken));

    await expect(s.manager.client.get('/api/a')).rejects.toBeInstanceOf(SessionEndedError);
    await s.manager.settled();

    expect(unregister).toHaveBeenCalledTimes(1);
    expect(s.manager.getState()).toEqual({ kind: 'signedOut', notice: 'sessionExpired' });
    expect(s.store.value).toBeNull();
  });

  it('without a valid Voice token the unregister is skipped (it would not work, ADR-22)', async () => {
    const s = setup();
    await signedIn(s);
    s.voiceSession.remember('voice-token', Date.now() - 1);
    const unregister = jest.spyOn(s.voice, 'unregister');
    s.server.on('GET /api/a', problem(401)).on('POST /api/auth/refresh', problem(401));

    await expect(s.manager.client.get('/api/a')).rejects.toBeInstanceOf(SessionEndedError);
    await s.manager.settled();

    expect(unregister).not.toHaveBeenCalled();
    expect(s.manager.getState().kind).toBe('signedOut');
  });

  it.each([
    ['timeout', 'timeout'],
    ['network error', 'network'],
    ['HTTP 503', 503],
    ['HTTP 429', 429],
    // Not answers about the token (proxy, WAF, captive portal, half-deployed ingress): CR M2.
    ['HTTP 404', 404],
    ['HTTP 407', 407],
    // The backend gives these only for a malformed body, which this client never sends.
    ['HTTP 400', 400],
    ['HTTP 422', 422],
  ])('a refresh %s keeps the session (retried with backoff)', async (_name, failure) => {
    const s = setup({ refreshTimeoutMs: 20 });
    const tokens = await signedIn(s);
    s.server
      .on('GET /api/a', problem(401))
      .on('POST /api/auth/refresh', (request) =>
        failure === 'timeout'
          ? hangingResponse(request)
          : failure === 'network'
            ? networkDown()()
            : problem(failure as number)(),
      );

    const error = await s.manager.client.get('/api/a').catch((e: unknown) => e);

    if (failure === 'timeout') expect(error).toBeInstanceOf(TimeoutError);
    expect(error).not.toBeInstanceOf(SessionEndedError);
    // 1 + 2 retries, waiting 1-2 s, then 2-4 s (random = 0 here).
    expect(s.server.calls('POST /api/auth/refresh')).toHaveLength(3);
    expect(s.sleeps).toEqual([1000, 2000]);
    expect(s.manager.getState().kind).toBe('signedIn');
    expect(s.store.value).toBe(tokens.refreshToken);
  });

  it('403 MOBILE_APP_DISABLED signs the agent out with its own message', async () => {
    const s = setup();
    await signedIn(s);
    s.server
      .on('POST /api/telephony/voice-token/mobile', problem(403, { code: 'MOBILE_APP_DISABLED' }))
      .on('POST /api/auth/logout', noContent());

    await expect(
      s.manager.client.post('/api/telephony/voice-token/mobile', {}),
    ).rejects.toMatchObject({ status: 403 });
    await new Promise((resolve) => setTimeout(resolve, 0));

    expect(s.manager.getState()).toEqual({ kind: 'signedOut', notice: 'mobileAppDisabled' });
    expect(s.store.value).toBeNull();
  });

  it('403 MOBILE_ROLE_NOT_ALLOWED of the device PUT signs out with another message (MOB-010)', async () => {
    const s = setup();
    await signedIn(s);
    const device = 'PUT /api/agent/me/mobile-devices/0b6f6c2e-4f1e-4b8e-9d0a-0000000000aa';
    s.server
      .on(device, problem(403, { code: 'MOBILE_ROLE_NOT_ALLOWED' }))
      .on('POST /api/auth/logout', noContent());

    await expect(s.manager.client.put(device.replace('PUT ', ''), {})).rejects.toMatchObject({
      status: 403,
    });
    await new Promise((resolve) => setTimeout(resolve, 0));

    expect(s.manager.getState()).toEqual({ kind: 'signedOut', notice: 'mobileRoleNotAllowed' });
    // Once: no loop of sign-outs or registrations.
    expect(s.server.calls(device)).toHaveLength(1);
  });

  it('a 403 without a code is an answer about the request, not a sign-out', async () => {
    const s = setup();
    await signedIn(s);
    s.server.on('GET /api/agent/me/voice-endpoint', problem(403));

    await expect(s.manager.client.get('/api/agent/me/voice-endpoint')).rejects.toMatchObject({
      status: 403,
    });
    expect(s.manager.getState().kind).toBe('signedIn');
  });
});

describe('cold start', () => {
  it('a stored session is refreshed and becomes signed in', async () => {
    const s = setup();
    s.store.value = 'stored-refresh';
    const rotated = { accessToken: accessToken(), refreshToken: refreshToken() };
    s.server.on('POST /api/auth/refresh', ok(rotated));

    await s.manager.restore();

    expect(s.server.json(s.server.calls('POST /api/auth/refresh')[0]!)).toEqual({
      refreshToken: 'stored-refresh',
    });
    expect(s.store.value).toBe(rotated.refreshToken);
    expect(s.manager.getState().kind).toBe('signedIn');
  });

  it('concurrent restores share one refresh (a second one would present a rotated token)', async () => {
    const s = setup();
    s.store.value = 'stored-refresh';
    s.server.on(
      'POST /api/auth/refresh',
      ok({ accessToken: accessToken(), refreshToken: refreshToken() }),
    );

    await Promise.all([s.manager.restore(), s.manager.restore()]);

    expect(s.server.calls('POST /api/auth/refresh')).toHaveLength(1);
  });

  it('nothing stored: signed out without a message and without a request', async () => {
    const s = setup();

    await s.manager.restore();

    expect(s.manager.getState()).toEqual({ kind: 'signedOut', notice: null });
    expect(s.server.requests).toHaveLength(0);
  });

  it('a refused stored session (e.g. new JWT key, BE-385) shows "session expired"', async () => {
    const s = setup();
    s.store.value = 'stored-refresh';
    s.server.on('POST /api/auth/refresh', problem(401, PROBLEMS.invalidToken));

    await s.manager.restore();

    expect(s.manager.getState()).toEqual({ kind: 'signedOut', notice: 'sessionExpired' });
    expect(s.store.value).toBeNull();
  });

  it('server unreachable: the session is kept and retried later, or now on demand', async () => {
    const s = setup();
    s.store.value = 'stored-refresh';
    s.server.on('POST /api/auth/refresh', networkDown());

    await s.manager.restore();

    expect(s.manager.getState()).toMatchObject({ kind: 'unreachable' });
    expect(s.store.value).toBe('stored-refresh');
    // One attempt, then the reconnect schedule (5 s, 15 s, 30 s, 60 s) is the backoff.
    expect(s.server.calls('POST /api/auth/refresh')).toHaveLength(1);
    expect(s.sleeps).toEqual([]);
    expect(s.timers.map((t) => t.ms)).toEqual([5000]);
    s.timers[0]!.callback();
    await new Promise((resolve) => setTimeout(resolve, 0));
    expect(s.timers.map((t) => t.ms)).toEqual([5000, 15000]);

    const rotated = { accessToken: accessToken(), refreshToken: refreshToken() };
    s.server.once('POST /api/auth/refresh', ok(rotated));
    s.manager.retryNow();
    await new Promise((resolve) => setTimeout(resolve, 0));

    expect(s.manager.getState().kind).toBe('signedIn');
    expect(s.store.value).toBe(rotated.refreshToken);
  });

  it('a stored session that now needs MFA goes to the code step and is no longer stored', async () => {
    const s = setup();
    s.store.value = 'stored-refresh';
    s.server.on(
      'POST /api/auth/refresh',
      ok({
        accessToken: accessToken({ pending: 'MFA' }),
        refreshToken: refreshToken(),
        mfaRequired: true,
      }),
    );

    await s.manager.restore();

    expect(s.manager.getState()).toMatchObject({ kind: 'pending', step: 'mfa' });
    expect(s.store.value).toBeNull();
  });
});

describe('sign-out', () => {
  it('with a valid access token: Voice hook, POST /logout, then everything local is cleared', async () => {
    const s = setup();
    const tokens = await signedIn(s);
    s.voiceSession.remember('voice-token', Date.now() + 3_600_000);
    const unregister = jest.spyOn(s.voice, 'unregister');
    s.server.on('POST /api/auth/logout', noContent());

    await s.manager.signOut();

    const logout = s.server.calls('POST /api/auth/logout')[0]!;
    expect(bearerOf(logout)).toBe(`Bearer ${tokens.accessToken}`);
    expect(s.server.json(logout)).toEqual({ refreshToken: tokens.refreshToken });
    expect(unregister).toHaveBeenCalledWith('voice-token');
    expect(s.store.value).toBeNull();
    expect(s.manager.getState()).toEqual({ kind: 'signedOut', notice: 'signedOut' });
  });

  it('with an expired access token: refreshes first, logs out with the new one', async () => {
    const s = setup();
    s.server.once(
      'POST /api/auth/login',
      ok({ accessToken: accessToken({ expiresIn: 2 }), refreshToken: refreshToken() }),
    );
    await s.manager.signIn(LOGIN);
    const rotated = { accessToken: accessToken(), refreshToken: refreshToken() };
    s.server.on('POST /api/auth/refresh', ok(rotated)).on('POST /api/auth/logout', noContent());

    await s.manager.signOut();

    const logout = s.server.calls('POST /api/auth/logout')[0]!;
    expect(bearerOf(logout)).toBe(`Bearer ${rotated.accessToken}`);
    expect(s.server.json(logout)).toEqual({ refreshToken: rotated.refreshToken });
  });

  it('when that refresh is refused: no /logout, local state cleared (step 6)', async () => {
    const s = setup();
    s.server.once(
      'POST /api/auth/login',
      ok({ accessToken: accessToken({ expiresIn: 2 }), refreshToken: refreshToken() }),
    );
    await s.manager.signIn(LOGIN);
    s.server.on('POST /api/auth/refresh', problem(401, PROBLEMS.invalidToken));

    await s.manager.signOut();

    expect(s.server.calls('POST /api/auth/logout')).toHaveLength(0);
    expect(s.store.value).toBeNull();
    expect(s.manager.getState()).toEqual({ kind: 'signedOut', notice: 'signedOut' });
  });

  it('from the "unreachable" screen: signed out at once, one quick server attempt, else local', async () => {
    const s = setup();
    s.store.value = 'stored-refresh';
    s.server.on('POST /api/auth/refresh', networkDown());
    await s.manager.restore();
    expect(s.manager.getState().kind).toBe('unreachable');

    const done = s.manager.signOut();
    expect(s.manager.getState()).toEqual({ kind: 'signedOut', notice: 'signedOut' });
    await done;

    // Cold start + ONE attempt of the sign-out (5 s limit); still offline: nothing more is sent.
    expect(s.server.calls('POST /api/auth/refresh')).toHaveLength(2);
    expect(s.server.calls('POST /api/auth/logout')).toHaveLength(0);
    expect(s.store.value).toBeNull();
  });

  it('from the "unreachable" screen: when the network is back, the session is closed on the server', async () => {
    const s = setup();
    s.store.value = 'stored-refresh';
    s.server.once('POST /api/auth/refresh', networkDown());
    await s.manager.restore();
    const rotated = { accessToken: accessToken(), refreshToken: refreshToken() };
    s.server.on('POST /api/auth/refresh', ok(rotated)).on('POST /api/auth/logout', noContent());

    await s.manager.signOut();

    const logout = s.server.calls('POST /api/auth/logout')[0]!;
    expect(bearerOf(logout)).toBe(`Bearer ${rotated.accessToken}`);
    expect(s.server.json(logout)).toEqual({ refreshToken: rotated.refreshToken });
    // The rotated token of a session that is over is never stored.
    expect(s.store.value).toBeNull();
    expect(s.store.log).not.toContain('save');
  });

  it('offline: clears the local session even though the server cannot be told', async () => {
    const s = setup();
    s.server.once(
      'POST /api/auth/login',
      ok({ accessToken: accessToken({ expiresIn: 2 }), refreshToken: refreshToken() }),
    );
    await s.manager.signIn(LOGIN);
    s.server.on('POST /api/auth/refresh', networkDown());

    await s.manager.signOut();

    // One refresh attempt, no backoff: the agent is waiting for the sign-out.
    expect(s.server.calls('POST /api/auth/refresh')).toHaveLength(1);
    expect(s.sleeps).toEqual([]);
    expect(s.server.calls('POST /api/auth/logout')).toHaveLength(0);
    expect(s.store.value).toBeNull();
    expect(s.manager.getState().kind).toBe('signedOut');
  });
});

describe('lost and unreadable refresh answers (CR M1)', () => {
  it('server rotated, answer lost -> the retry gets the same successor and the session stays (BE-406 grace)', async () => {
    // The backend answers a replay of the just-rotated token within its grace window with the SAME successor,
    // so a lost answer no longer signs the agent out.
    const s = setup();
    const tokens = await signedIn(s);
    const refresh = rotatingRefresh({ loseAnswerOf: 1 });
    let authorized = false;
    s.server
      .on('GET /api/a', (request) =>
        authorized || bearerOf(request) !== `Bearer ${tokens.accessToken}`
          ? ok('a')()
          : problem(401)(),
      )
      .on('POST /api/auth/refresh', (request) => {
        const answer = refresh.handler(request);
        if (!(answer instanceof Error)) authorized = true;
        return answer;
      });

    await expect(s.manager.client.get('/api/a')).resolves.toBeDefined();
    await s.manager.settled();

    expect(s.server.calls('POST /api/auth/refresh')).toHaveLength(2);
    // both calls presented the SAME (old) token: the retry did not use anything else
    expect(s.server.calls('POST /api/auth/refresh').map((r) => s.server.json(r))).toEqual([
      { refreshToken: tokens.refreshToken },
      { refreshToken: tokens.refreshToken },
    ]);
    expect(refresh.rotations()).toBe(1);
    expect(s.manager.getState().kind).not.toBe('signedOut');
    expect(s.store.value).not.toBeNull();
    expect(s.store.value).not.toBe(tokens.refreshToken);
  });

  it('server rotated, answer lost, backend WITHOUT grace -> the retry gets 401 and the session ends', async () => {
    // What an older backend does (and what a retry after the window does): kept as the contrast of the test above.
    const s = setup();
    const tokens = await signedIn(s);
    const refresh = rotatingRefresh({ graceWindow: false, loseAnswerOf: 1 });
    s.server.on('GET /api/a', problem(401)).on('POST /api/auth/refresh', refresh.handler);

    await expect(s.manager.client.get('/api/a')).rejects.toBeInstanceOf(SessionEndedError);
    await s.manager.settled();

    expect(s.server.calls('POST /api/auth/refresh')).toHaveLength(2);
    expect(s.server.json(s.server.calls('POST /api/auth/refresh')[1]!)).toEqual({
      refreshToken: tokens.refreshToken,
    });
    expect(s.manager.getState()).toEqual({ kind: 'signedOut', notice: 'sessionExpired' });
    expect(s.store.value).toBeNull();
  });

  it.each([
    ['JSON without tokens', () => ok({ tokenType: 'Bearer' })()],
    ['an access token that is not a JWT', () => ok({ accessToken: 'x', refreshToken: 'y' })()],
    [
      'an HTML page',
      () =>
        new Response('<html></html>', { status: 200, headers: { 'Content-Type': 'text/html' } }),
    ],
  ])(
    'a 200 with %s is a lost answer: old token kept, session kept, not retried',
    async (_n, body) => {
      const s = setup();
      const tokens = await signedIn(s);
      s.server.on('GET /api/a', problem(401)).on('POST /api/auth/refresh', body);

      const error = await s.manager.client.get('/api/a').catch((e: unknown) => e);

      expect(error).toBeInstanceOf(InvalidResponseError);
      expect(s.server.calls('POST /api/auth/refresh')).toHaveLength(1);
      expect(s.manager.getState().kind).toBe('signedIn');
      expect(s.store.value).toBe(tokens.refreshToken);
    },
  );

  it('an unreadable 200 at cold start shows "unreachable" and keeps the stored token', async () => {
    const s = setup();
    s.store.value = 'stored-refresh';
    s.server.on('POST /api/auth/refresh', ok({}));

    await s.manager.restore();

    expect(s.manager.getState()).toMatchObject({ kind: 'unreachable' });
    expect(s.store.value).toBe('stored-refresh');
  });
});

describe('the pending claim is a source of truth too (CR S1)', () => {
  it.each([
    ['MFA', 'mfa'],
    ['PASSWORD_CHANGE', 'passwordChange'],
  ])('a %s token without the body flags is a pending step, never stored', async (pending, step) => {
    const s = setup();
    s.server.once(
      'POST /api/auth/login',
      ok({ accessToken: accessToken({ pending }), refreshToken: refreshToken() }),
    );

    await expect(s.manager.signIn(LOGIN)).resolves.toBe(step);

    expect(s.manager.getState()).toMatchObject({ kind: 'pending', step });
    expect(s.store.value).toBeNull();
    expect(s.store.log).not.toContain('save');
  });

  it('a refresh returning a pending token without flags goes to the step and clears the store', async () => {
    const s = setup();
    s.store.value = 'stored-refresh';
    s.server.on(
      'POST /api/auth/refresh',
      ok({ accessToken: accessToken({ pending: 'MFA' }), refreshToken: refreshToken() }),
    );

    await s.manager.restore();

    expect(s.manager.getState()).toMatchObject({ kind: 'pending', step: 'mfa' });
    expect(s.store.value).toBeNull();
  });

  it('a refresh with an unknown pending step ends the session (the server already rotated)', async () => {
    const s = setup();
    await signedIn(s);
    const rotated = {
      accessToken: accessToken({ pending: 'SOMETHING_NEW' }),
      refreshToken: refreshToken(),
    };
    s.server
      .on('GET /api/a', problem(401))
      .on('POST /api/auth/refresh', ok(rotated))
      .on('POST /api/auth/logout', noContent());
    const logBefore = s.store.log.length;

    await expect(s.manager.client.get('/api/a')).rejects.toBeInstanceOf(SessionEndedError);

    expect(s.manager.getState()).toEqual({ kind: 'signedOut', notice: 'sessionExpired' });
    await s.manager.settled();
    expect(s.store.value).toBeNull();
    expect(s.store.log.slice(logBefore)).toEqual(['clear']); // the unknown step was never stored
    // The new family is valid: it is closed on the server with its own tokens.
    const logout = s.server.calls('POST /api/auth/logout')[0]!;
    expect(bearerOf(logout)).toBe(`Bearer ${rotated.accessToken}`);
    expect(s.server.json(logout)).toEqual({ refreshToken: rotated.refreshToken });
  });

  it('an unknown pending step is refused: not stored, revoked on the server', async () => {
    const s = setup();
    const tokens = {
      accessToken: accessToken({ pending: 'SOMETHING_NEW' }),
      refreshToken: refreshToken(),
    };
    s.server.once('POST /api/auth/login', ok(tokens)).on('POST /api/auth/logout', noContent());

    await expect(s.manager.signIn(LOGIN)).rejects.toBeInstanceOf(InvalidResponseError);

    expect(s.manager.getState()).toEqual({ kind: 'signedOut', notice: null });
    expect(s.store.value).toBeNull();
    expect(s.server.json(s.server.calls('POST /api/auth/logout')[0]!)).toEqual({
      refreshToken: tokens.refreshToken,
    });
  });
});

describe('expiry does not depend on the phone clock (CR S2)', () => {
  const SERVER_NOW = Date.UTC(2026, 11, 24, 12, 0, 0);
  const MINUTE = 60_000;

  it('phone clock 15 min ahead: the unfinished login still works and no request refreshes', async () => {
    let device = SERVER_NOW + 15 * MINUTE;
    const s = setup({ now: () => device });
    s.server
      .once(
        'POST /api/auth/login',
        ok({
          accessToken: accessToken({ pending: 'MFA', now: SERVER_NOW }),
          refreshToken: refreshToken(),
          mfaRequired: true,
        }),
      )
      .once('POST /api/auth/mfa/verify', ok({ accessToken: accessToken({ now: SERVER_NOW }) }))
      .on('GET /api/a', ok('a'));

    await s.manager.signIn(LOGIN);
    device += MINUTE; // the agent opens the authenticator app
    await expect(s.manager.verifyMfa('123456')).resolves.toBe('signedIn');
    await expect(s.manager.client.get('/api/a')).resolves.toBe('a');

    expect(s.server.calls('POST /api/auth/refresh')).toHaveLength(0);
  });

  it('phone clock 15 min behind: the token is refreshed after its real lifetime, not 15 min later', async () => {
    let device = SERVER_NOW - 15 * MINUTE;
    const s = setup({ now: () => device });
    s.server
      .once(
        'POST /api/auth/login',
        ok({ accessToken: accessToken({ now: SERVER_NOW }), refreshToken: refreshToken() }),
      )
      .on('GET /api/a', ok('a'))
      .on(
        'POST /api/auth/refresh',
        ok({ accessToken: accessToken(), refreshToken: refreshToken() }),
      );
    await s.manager.signIn(LOGIN);
    const receivedAt = device;

    device = receivedAt + 869_000; // 900 s lifetime - 30 s margin, minus a second
    await s.manager.client.get('/api/a');
    expect(s.server.calls('POST /api/auth/refresh')).toHaveLength(0);

    device = receivedAt + 871_000;
    await s.manager.client.get('/api/a');
    expect(s.server.calls('POST /api/auth/refresh')).toHaveLength(1);
  });

  it('a pending token is timed out by its own lifetime on the phone clock', async () => {
    let device = SERVER_NOW + 15 * MINUTE;
    const s = setup({ now: () => device });
    s.server.once(
      'POST /api/auth/login',
      ok({
        accessToken: accessToken({ pending: 'MFA', now: SERVER_NOW }),
        refreshToken: refreshToken(),
        mfaRequired: true,
      }),
    );
    await s.manager.signIn(LOGIN);

    device += 15 * MINUTE - 10_000; // inside the 15 s margin of the 15 min pending lifetime

    await expect(s.manager.verifyMfa('123456')).rejects.toBeInstanceOf(SignInExpiredError);
    expect(s.server.calls('POST /api/auth/mfa/verify')).toHaveLength(0);
  });
});

describe('restore() runs once per app start (CR A1)', () => {
  it('a remount during the refresh joins it; later calls do nothing', async () => {
    const s = setup();
    s.store.value = 'stored-refresh';
    const rotated = { accessToken: accessToken(), refreshToken: refreshToken() };
    let answer: (response: Response) => void = () => undefined;
    s.server.on(
      'POST /api/auth/refresh',
      () =>
        new Promise<Response>((resolve) => {
          answer = resolve;
        }),
    );

    const first = s.manager.restore();
    const remount = s.manager.restore();
    await new Promise((resolve) => setTimeout(resolve, 0));
    answer(ok(rotated)());
    await Promise.all([first, remount]);
    await s.manager.restore();

    expect(s.server.calls('POST /api/auth/refresh')).toHaveLength(1);
    expect(s.manager.getState().kind).toBe('signedIn');
    expect(s.store.value).toBe(rotated.refreshToken);
  });

  it('a restore while signed in keeps the session and its token', async () => {
    const s = setup();
    const tokens = await signedIn(s);
    s.server.on('GET /api/a', ok('a'));

    await s.manager.restore();
    await s.manager.client.get('/api/a');

    expect(s.manager.getState().kind).toBe('signedIn');
    expect(s.store.log).not.toContain('load');
    expect(bearerOf(s.server.calls('GET /api/a')[0]!)).toBe(`Bearer ${tokens.accessToken}`);
  });
});

describe('end of session: state first, then the background work (CR A2)', () => {
  afterEach(() => {
    jest.useRealTimers();
  });

  async function settledWithin(s: Setup, ms: number): Promise<boolean> {
    let done = false;
    void s.manager.settled().then(() => {
      done = true;
    });
    await jest.advanceTimersByTimeAsync(ms);
    return done;
  }

  it('refused refresh: signed out at once; a hanging unregister ends at the 5 s Voice timeout', async () => {
    jest.useFakeTimers();
    // The hook limit is set far above, so the limit that bites is VoiceSession.withTimeout (5 s).
    const s = setup({ hookTimeoutMs: 60_000 });
    await signedIn(s);
    s.voiceSession.remember('voice-token', Date.now() + 3_600_000);
    const unregister = jest
      .spyOn(s.voice, 'unregister')
      .mockReturnValue(new Promise<void>(() => undefined));
    s.server
      .on('GET /api/a', problem(401))
      .on('POST /api/auth/refresh', problem(401, PROBLEMS.invalidToken));

    await expect(s.manager.client.get('/api/a')).rejects.toBeInstanceOf(SessionEndedError);

    expect(s.manager.getState()).toEqual({ kind: 'signedOut', notice: 'sessionExpired' });
    expect(await settledWithin(s, 4_000)).toBe(false);
    expect(s.store.value).toBeNull(); // the Keystore goes first, before the hook
    expect(unregister).toHaveBeenCalledWith('voice-token');
    expect(await settledWithin(s, 1_000)).toBe(true);
    expect(s.server.calls('POST /api/auth/logout')).toHaveLength(0);
  });

  it('conscious sign-out: signed out at once, /logout after the hung hook gave up', async () => {
    jest.useFakeTimers();
    const s = setup();
    await signedIn(s);
    s.voiceSession.remember('voice-token', Date.now() + 3_600_000);
    jest.spyOn(s.voice, 'unregister').mockReturnValue(new Promise<void>(() => undefined));
    s.server.on('POST /api/auth/logout', noContent());

    void s.manager.signOut();

    expect(s.manager.getState()).toEqual({ kind: 'signedOut', notice: 'signedOut' });
    expect(await settledWithin(s, 4_000)).toBe(false);
    expect(s.server.calls('POST /api/auth/logout')).toHaveLength(0);
    expect(await settledWithin(s, 1_000)).toBe(true);
    expect(s.server.calls('POST /api/auth/logout')).toHaveLength(1);
  });

  it('a sign-in right after a sign-out does not wait for a hanging /logout (only the local part)', async () => {
    jest.useFakeTimers();
    const s = setup();
    await signedIn(s);
    s.server.on('POST /api/auth/logout', (request) => hangingResponse(request)); // weak network
    void s.manager.signOut();
    const next = { accessToken: accessToken(), refreshToken: refreshToken() };
    s.server.once('POST /api/auth/login', ok(next));

    const signIn = s.manager.signIn(LOGIN);
    await jest.advanceTimersByTimeAsync(100);

    // Sent at once, not after the 5 s /logout timeout of the old session.
    expect(s.server.calls('POST /api/auth/login')).toHaveLength(2);
    await expect(signIn).resolves.toBe('signedIn');
    expect(await settledWithin(s, 100)).toBe(false); // the old /logout still hangs

    expect(await settledWithin(s, 5_000)).toBe(true);
    // The old session's background end left the new session alone.
    expect(s.store.value).toBe(next.refreshToken);
    expect(s.manager.getState().kind).toBe('signedIn');
  });

  it('a sign-in waits for the Keystore clear of the previous end (it cannot hit the new token)', async () => {
    const s = setup();
    await signedIn(s);
    s.server.on('POST /api/auth/logout', noContent());
    let clearDone: () => void = () => undefined;
    const clear = s.store.clear.bind(s.store);
    s.store.clear = () =>
      new Promise<void>((resolve) => {
        clearDone = () => void clear().then(resolve);
      });
    void s.manager.signOut();
    const next = { accessToken: accessToken(), refreshToken: refreshToken() };
    s.server.once('POST /api/auth/login', ok(next));

    const signIn = s.manager.signIn(LOGIN);
    await new Promise((resolve) => setTimeout(resolve, 0));
    expect(s.server.calls('POST /api/auth/login')).toHaveLength(1); // only the first login
    clearDone();

    await expect(signIn).resolves.toBe('signedIn');
    expect(s.store.value).toBe(next.refreshToken);
  });

  it('a hung Keystore clear does not keep personal data in memory (CR MOB-008 M1)', async () => {
    const s = setup();
    await signedIn(s);
    s.server.on('POST /api/auth/logout', noContent());
    const wiped = jest.fn();
    s.cleanup.register(wiped);
    let clearDone: () => void = () => undefined;
    const clear = s.store.clear.bind(s.store);
    s.store.clear = () =>
      new Promise<void>((resolve) => {
        clearDone = () => void clear().then(resolve);
      });

    void s.manager.signOut();

    // Synchronously, before the Keystore answers.
    expect(s.manager.getState()).toEqual({ kind: 'signedOut', notice: 'signedOut' });
    expect(wiped).toHaveBeenCalledTimes(1);

    // The local part is still not over: a new sign-in waits for the Keystore.
    s.server.once(
      'POST /api/auth/login',
      ok({ accessToken: accessToken(), refreshToken: refreshToken() }),
    );
    const signIn = s.manager.signIn(LOGIN);
    await new Promise((resolve) => setTimeout(resolve, 0));
    expect(s.server.calls('POST /api/auth/login')).toHaveLength(1);
    clearDone();
    await expect(signIn).resolves.toBe('signedIn');
    expect(wiped).toHaveBeenCalledTimes(1);
  });

  it('the old Voice hook is skipped once a new session started (it would unregister the new one)', async () => {
    jest.useFakeTimers();
    const s = setup();
    s.server.once(
      'POST /api/auth/login',
      ok({ accessToken: accessToken({ expiresIn: 2 }), refreshToken: refreshToken() }),
    );
    await s.manager.signIn(LOGIN);
    const unregister = jest.spyOn(s.voice, 'unregister');
    // Expired access token: the sign-out first tries one refresh, which hangs until its 5 s limit.
    s.server.on('POST /api/auth/refresh', (request) => hangingResponse(request));
    void s.manager.signOut();
    s.server.once(
      'POST /api/auth/login',
      ok({ accessToken: accessToken(), refreshToken: refreshToken() }),
    );
    await s.manager.signIn(LOGIN);
    s.voiceSession.remember('new-session-voice-token', Date.now() + 3_600_000);

    expect(await settledWithin(s, 6_000)).toBe(true);

    expect(unregister).not.toHaveBeenCalled();
    expect(s.manager.getState().kind).toBe('signedIn');
  });

  it('a fast sign-out and sign-in on the same phone leaves the new binding alone (MOB-010 S1)', async () => {
    const s = setup({ deviceHook: true });
    await signedIn(s);
    const unregister = jest.spyOn(s.voice, 'unregister');
    let answerToken: (response: Response) => void = () => undefined;
    s.server
      .once(
        'POST /api/telephony/voice-token/mobile',
        () =>
          new Promise<Response>((resolve) => {
            answerToken = resolve;
          }),
      )
      .on(`DELETE /api/agent/me/mobile-devices/${INSTALLATION_ID}`, noContent())
      .on('POST /api/auth/logout', noContent());

    void s.manager.signOut();
    await new Promise((resolve) => setTimeout(resolve, 0));
    expect(s.server.calls('POST /api/telephony/voice-token/mobile')).toHaveLength(1);
    // The agent signs in again before the old hook got its fresh Voice token.
    s.server.once(
      'POST /api/auth/login',
      ok({ accessToken: accessToken(), refreshToken: refreshToken() }),
    );
    await s.manager.signIn(LOGIN);
    s.voiceSession.remember('new-session-voice-token', Date.now() + 3_600_000);
    answerToken(
      ok({
        token: 'old-session-fresh-token',
        identity: 'agent',
        ttlSeconds: 3600,
        expiresAt: '2026-12-26T12:00:00Z',
      })(),
    );
    await s.manager.settled();

    expect(unregister).not.toHaveBeenCalled();
    expect(s.server.calls(`DELETE /api/agent/me/mobile-devices/${INSTALLATION_ID}`)).toHaveLength(
      0,
    );
    expect(s.voiceSession.validToken()).toBe('new-session-voice-token');
    expect(s.manager.getState().kind).toBe('signedIn');
  });

  it('a request answered after the session ended rejects with SessionEndedError', async () => {
    const s = setup();
    await signedIn(s);
    let answer: (response: Response) => void = () => undefined;
    s.server
      .on(
        'GET /api/slow',
        () =>
          new Promise<Response>((resolve) => {
            answer = resolve;
          }),
      )
      .on('POST /api/auth/logout', noContent());

    const request = s.manager.client.get('/api/slow');
    await new Promise((resolve) => setTimeout(resolve, 0));
    await s.manager.signOut();
    answer(problem(500)());

    await expect(request).rejects.toBeInstanceOf(SessionEndedError);
  });
});
