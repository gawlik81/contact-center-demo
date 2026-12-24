import type * as SessionModule from '@/services/auth/session';
import { SessionManager, secureRefreshTokenStore, voiceSessionLifecycle } from '@/services/auth';
import { apiClient } from '@/services/api/client';

/**
 * The app's session is a singleton that restores once per start (`restore()` is idempotent), so
 * screen tests swap in a fresh SessionManager per test, as if the app was started again:
 *
 *   jest.mock('@/services/auth/session', () =>
 *     require('../support/app-session').sessionModuleWithFreshSessions(),
 *   );
 *   beforeEach(() => resetAppSession());
 */
let reset: (() => void) | null = null;

export function sessionModuleWithFreshSessions(): typeof SessionModule {
  const actual = jest.requireActual<typeof SessionModule>('@/services/auth/session');
  const create = () =>
    new SessionManager({
      http: apiClient,
      store: secureRefreshTokenStore,
      lifecycle: voiceSessionLifecycle(actual.voiceSession),
      cleanup: actual.sessionCleanup,
    });
  let current = create();
  reset = () => {
    current = create();
  };
  const session = new Proxy({} as SessionManager, {
    get: (_target, property) => {
      const value: unknown = Reflect.get(current, property);
      return typeof value === 'function' ? value.bind(current) : value;
    },
  });
  return { ...actual, session };
}

/** A new session, as after a fresh app start (call before rendering). */
export function resetAppSession(): void {
  // Loading the (mocked) module runs the jest.mock factory, which installs `reset`.
  // eslint-disable-next-line @typescript-eslint/no-require-imports -- the mock registry, at runtime.
  if (!reset) require('@/services/auth/session');
  if (!reset) throw new Error('jest.mock the session module with sessionModuleWithFreshSessions');
  reset();
}
