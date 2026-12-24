import { createHttpClient } from '@/services/api';
import {
  REFRESH_TOKEN_KEY,
  SessionManager,
  secureRefreshTokenStore,
  voiceSessionLifecycle,
} from '@/services/auth';
import { MockVoiceClient, VoiceSession } from '@/services/voice';

import { FakeServer, noContent, ok } from '../../support/fake-server';
import { secureStoreValues } from '../../support/secure-store';
import { accessToken, refreshToken } from '../../support/tokens';

import packageJson from '../../../package.json';

const LOGIN = { tenantId: 't', email: 'a@b.pl', password: 'Secret123' };

function manager(server: FakeServer) {
  return new SessionManager({
    http: createHttpClient({ baseUrl: 'http://localhost:8080', fetch: server.fetch }),
    store: secureRefreshTokenStore,
    lifecycle: voiceSessionLifecycle(new VoiceSession(new MockVoiceClient())),
    sleep: async () => undefined,
  });
}

beforeEach(() => secureStoreValues().clear());

describe('where tokens live (ADR-22)', () => {
  it('the Keystore holds only the refresh token of a finished login, never an access token', async () => {
    const server = new FakeServer();
    const pending = { accessToken: accessToken({ pending: 'MFA' }), refreshToken: refreshToken() };
    const full = accessToken();
    const rotated = { accessToken: accessToken(), refreshToken: refreshToken() };
    server
      .once('POST /api/auth/login', ok({ ...pending, mfaRequired: true }))
      .once('POST /api/auth/mfa/verify', ok({ accessToken: full }))
      .once('POST /api/auth/refresh', ok(rotated));
    const session = manager(server);

    await session.signIn(LOGIN);
    // Pending: nothing at all is stored.
    expect([...secureStoreValues().keys()]).toEqual([]);

    await session.verifyMfa('123456');
    await session.refreshSession();

    expect([...secureStoreValues().entries()]).toEqual([[REFRESH_TOKEN_KEY, rotated.refreshToken]]);
    const stored = [...secureStoreValues().values()].join('|');
    for (const token of [pending.accessToken, full, rotated.accessToken]) {
      expect(stored).not.toContain(token);
    }
  });

  it('sign-out removes the stored refresh token', async () => {
    const server = new FakeServer();
    server
      .once(
        'POST /api/auth/login',
        ok({ accessToken: accessToken(), refreshToken: refreshToken() }),
      )
      .on('POST /api/auth/logout', noContent());
    const session = manager(server);
    await session.signIn(LOGIN);
    expect(secureStoreValues().has(REFRESH_TOKEN_KEY)).toBe(true);

    await session.signOut();

    expect(secureStoreValues().has(REFRESH_TOKEN_KEY)).toBe(false);
  });

  it('the app has no AsyncStorage (plain-text storage) dependency at all', () => {
    const dependencies = {
      ...packageJson.dependencies,
      ...(packageJson as { devDependencies?: Record<string, string> }).devDependencies,
    };
    expect(Object.keys(dependencies).filter((name) => /async-storage|mmkv/i.test(name))).toEqual(
      [],
    );
  });
});
