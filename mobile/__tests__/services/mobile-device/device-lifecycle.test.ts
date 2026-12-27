import { createHttpClient } from '@/services/api';
import { deviceSessionLifecycle } from '@/services/auth';
import { INSTALLATION_ID_KEY, createInstallationIdSource } from '@/services/mobile-device';
import { MockVoiceClient, VoiceClientError, VoiceSession } from '@/services/voice';

import { FakeServer, networkDown, noContent, ok, problem } from '../../support/fake-server';

const BASE = 'http://localhost:8080';
const ID = '0b6f6c2e-4f1e-4b8e-9d0a-0000000000aa';
const TOKEN_ROUTE = 'POST /api/telephony/voice-token/mobile';
const DEVICE_DELETE = `DELETE /api/agent/me/mobile-devices/${ID}`;
const ACCESS = 'access-of-the-ending-session';
const NOW = 1_000_000;

let server: FakeServer;
let voice: MockVoiceClient;
let voiceSession: VoiceSession;
let order: string[];

beforeEach(() => {
  server = new FakeServer();
  voice = new MockVoiceClient();
  voiceSession = new VoiceSession(voice, () => NOW);
  order = [];
  const unregister = voice.unregister.bind(voice);
  jest.spyOn(voice, 'unregister').mockImplementation(async (token) => {
    order.push(`unregister:${token}`);
    return unregister(token);
  });
});

function lifecycle() {
  return deviceSessionLifecycle({
    http: createHttpClient({ baseUrl: BASE, fetch: server.fetch }),
    voice: voiceSession,
    installationId: { get: async () => ID },
  });
}

const issued = (token: string) =>
  ok({ token, identity: 'agent', ttlSeconds: 3600, expiresAt: '2026-12-26T12:00:00Z' });

describe('deviceSessionLifecycle: conscious sign-out (MOB-010 step 7)', () => {
  it('fetches a FRESH Voice token right before unregister, then deletes the device', async () => {
    voiceSession.remember('old-voice-token', NOW + 60_000);
    server.on(TOKEN_ROUTE, (request) => {
      order.push('token');
      expect(request.headers.Authorization).toBe(`Bearer ${ACCESS}`);
      return issued('fresh-voice-token')();
    });
    server.on(DEVICE_DELETE, (request) => {
      order.push('delete');
      expect(request.headers.Authorization).toBe(`Bearer ${ACCESS}`);
      return noContent()();
    });

    await lifecycle().onSigningOut(ACCESS);

    expect(order).toEqual(['token', 'unregister:fresh-voice-token', 'delete']);
    expect(server.json(server.calls(TOKEN_ROUTE)[0]!)).toEqual({
      installationId: ID,
      platform: 'ANDROID',
    });
    expect(voiceSession.validToken()).toBeNull();
  });

  it('deletes the device also when the unregister failed (the server stops calling either way)', async () => {
    server.on(TOKEN_ROUTE, issued('fresh-voice-token')).on(DEVICE_DELETE, noContent());
    voice.failNext('unregister', new VoiceClientError('SDK failed', 31000));

    await expect(lifecycle().onSigningOut(ACCESS)).resolves.toBeUndefined();

    expect(server.calls(DEVICE_DELETE)).toHaveLength(1);
  });

  it('no fresh token: the last valid one is used, the device is still deleted', async () => {
    voiceSession.remember('old-voice-token', NOW + 60_000);
    server.on(TOKEN_ROUTE, problem(503)).on(DEVICE_DELETE, noContent());

    await lifecycle().onSigningOut(ACCESS);

    expect(order).toEqual(['unregister:old-voice-token']);
    expect(server.calls(DEVICE_DELETE)).toHaveLength(1);
  });

  it('an expired last token is never tried (its "success" proves nothing, spike W0)', async () => {
    voiceSession.remember('expired-voice-token', NOW - 1);
    server.on(TOKEN_ROUTE, networkDown()).on(DEVICE_DELETE, networkDown());

    await expect(lifecycle().onSigningOut(ACCESS)).resolves.toBeUndefined();

    expect(voice.unregister).not.toHaveBeenCalled();
  });

  it('without an access token: no request at all, only the best-effort unregister', async () => {
    voiceSession.remember('old-voice-token', NOW + 60_000);

    await lifecycle().onSigningOut(null);

    expect(server.requests).toHaveLength(0);
    expect(order).toEqual(['unregister:old-voice-token']);
  });

  it('a rejected refresh (step 6): no request, best-effort unregister only', async () => {
    voiceSession.remember('old-voice-token', NOW + 60_000);

    await lifecycle().onSessionRejected();

    expect(server.requests).toHaveLength(0);
    expect(order).toEqual(['unregister:old-voice-token']);
  });

  it('a new session that started while the token was fetched: no unregister, no DELETE (S1)', async () => {
    voiceSession.remember('old-voice-token', NOW + 60_000);
    let current = true;
    server
      .on(TOKEN_ROUTE, () => {
        current = false; // the agent signed in again meanwhile
        return issued('fresh-voice-token')();
      })
      .on(DEVICE_DELETE, noContent());

    await lifecycle().onSigningOut(ACCESS, () => current);

    expect(voice.unregister).not.toHaveBeenCalled();
    expect(server.calls(DEVICE_DELETE)).toHaveLength(0);
  });

  it('a new session that started during the unregister: no DELETE (S1)', async () => {
    let current = true;
    server.on(TOKEN_ROUTE, issued('fresh-voice-token')).on(DEVICE_DELETE, noContent());
    const unregister = voice.unregister as jest.Mock;
    const original = unregister.getMockImplementation()!;
    unregister.mockImplementationOnce(async (token: string) => {
      current = false;
      return original(token);
    });

    await lifecycle().onSigningOut(ACCESS, () => current);

    expect(order).toEqual(['unregister:fresh-voice-token']);
    expect(server.calls(DEVICE_DELETE)).toHaveLength(0);
  });

  it('a closed gate skips the unregister without an access token and after a refused refresh', async () => {
    voiceSession.remember('old-voice-token', NOW + 60_000);

    await lifecycle().onSigningOut(null, () => false);
    await lifecycle().onSessionRejected(() => false);

    expect(voice.unregister).not.toHaveBeenCalled();
  });

  it('an unregister waits for a register still running (no binding re-created after it)', async () => {
    let finish: () => void = () => undefined;
    jest
      .spyOn(voice, 'register')
      .mockImplementationOnce(() => new Promise<void>((resolve) => (finish = resolve)));
    const registering = voiceSession.register('late-voice-token', NOW + 60_000);
    const unregistering = voiceSession.unregisterBestEffort();
    await Promise.resolve();
    expect(voice.unregister).not.toHaveBeenCalled();

    finish();
    await registering;
    await expect(unregistering).resolves.toBe('unregistered');
    expect(order).toEqual(['unregister:late-voice-token']);
  });
});

describe('installation id', () => {
  function memoryStore(initial: string | null = null) {
    const values = new Map<string, string>();
    if (initial !== null) values.set(INSTALLATION_ID_KEY, initial);
    return {
      values,
      getItemAsync: jest.fn(async (key: string) => values.get(key) ?? null),
      setItemAsync: jest.fn(async (key: string, value: string) => {
        values.set(key, value);
      }),
    };
  }

  it('is made once, kept in the Keystore and reused', async () => {
    const store = memoryStore();
    const newId = jest.fn(() => 'AAAAAAAA-BBBB-4CCC-8DDD-EEEEEEEEEEEE');
    const source = createInstallationIdSource(store, newId);

    const [first, second] = await Promise.all([source.get(), source.get()]);

    expect(first).toBe('aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee');
    expect(second).toBe(first);
    expect(newId).toHaveBeenCalledTimes(1);
    expect(store.values.get(INSTALLATION_ID_KEY)).toBe(first);
    // A later start reads it back.
    await expect(createInstallationIdSource(store, newId).get()).resolves.toBe(first);
    expect(newId).toHaveBeenCalledTimes(1);
  });

  it('a stored value that is not a UUID is replaced', async () => {
    const store = memoryStore('not-a-uuid');
    const source = createInstallationIdSource(store, () => ID);
    await expect(source.get()).resolves.toBe(ID);
    expect(store.values.get(INSTALLATION_ID_KEY)).toBe(ID);
  });

  it('an unavailable Keystore keeps the id for this process', async () => {
    const store = {
      getItemAsync: jest.fn(async () => {
        throw new Error('keystore');
      }),
      setItemAsync: jest.fn(async () => {
        throw new Error('keystore');
      }),
    };
    const source = createInstallationIdSource(store, () => ID);
    await expect(source.get()).resolves.toBe(ID);
    await expect(source.get()).resolves.toBe(ID);
  });
});
