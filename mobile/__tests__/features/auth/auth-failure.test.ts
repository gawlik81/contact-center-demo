import { HttpError, NetworkError, RequestAbortedError } from '@/services/api';
import { NoSessionError, SessionEndedError, SignInExpiredError } from '@/services/auth';
import {
  LOOKUP_DEFAULT_WAIT_MS,
  changePasswordFailure,
  emailLookupFailure,
  mfaFailure,
  retryInMessage,
  signInFailure,
} from '@/features/auth/auth-failure';
import i18n from '@/shared/i18n';
import { messageText } from '@/shared/i18n/api-error-message';

const NOW = 1_000_000;
const http = (
  status: number,
  problem: Record<string, unknown> | null = null,
  retry: number | null = null,
) => new HttpError('POST', '/api/auth/login', status, problem, retry);
const slug = (name: string) => ({ type: `https://contactcenter.io/errors/${name}` });

describe('signInFailure', () => {
  it('401 is "wrong e-mail or password", never "session expired"', () => {
    expect(signInFailure(http(401, slug('invalid-credentials')), NOW)).toEqual({
      kind: 'message',
      message: { key: 'auth.errors.invalidCredentials' },
    });
  });

  it('403 account-disabled has its own message', () => {
    expect(signInFailure(http(403, slug('account-disabled')), NOW)).toEqual({
      kind: 'message',
      message: { key: 'auth.errors.accountDisabled' },
    });
  });

  it('429 counts down from Retry-After', () => {
    expect(signInFailure(http(429, slug('rate-limit-exceeded'), 840), NOW)).toEqual({
      kind: 'rateLimited',
      message: { key: 'auth.errors.tooManySignIns' },
      retryAt: NOW + 840_000,
      waitSeconds: 840,
    });
  });

  it('429 without a wait still says "too many attempts"', () => {
    expect(signInFailure(http(429), NOW)).toMatchObject({ kind: 'rateLimited', retryAt: null });
  });

  it('422 (password the server refuses) reads as bad credentials', () => {
    expect(signInFailure(http(422, slug('validation-failed')), NOW)).toMatchObject({
      message: { key: 'auth.errors.invalidCredentials' },
    });
  });

  it('other errors use the generic messages (offline, server)', () => {
    const offline = signInFailure(
      new NetworkError('POST', '/api/auth/login', new TypeError()),
      NOW,
    );
    expect(offline).toMatchObject({ kind: 'message' });
    expect(offline).not.toMatchObject({ message: { key: 'auth.errors.invalidCredentials' } });
  });

  it.each([
    ['a session that ended meanwhile', new SessionEndedError()],
    ['a session that is already gone', new NoSessionError()],
    ['an expired unfinished login', new SignInExpiredError()],
    ['an abandoned request', new RequestAbortedError('POST', '/api/auth/login')],
  ])('is silent for %s (the screen already changed)', (_name, error) => {
    expect(signInFailure(error, NOW)).toEqual({ kind: 'silent' });
    expect(emailLookupFailure(error, NOW)).toEqual({ kind: 'silent' });
  });
});

describe('emailLookupFailure (tenants-by-email, BE-414)', () => {
  it('429 from the backend limiter counts down from Retry-After', () => {
    expect(emailLookupFailure(http(429, slug('rate-limit-exceeded'), 120), NOW)).toEqual({
      kind: 'rateLimited',
      message: { key: 'auth.errors.tooManyLookups' },
      retryAt: NOW + 120_000,
      waitSeconds: 120,
    });
  });

  it('429 from nginx (no ProblemDetail, with or without Retry-After) reads the same', () => {
    expect(emailLookupFailure(http(429, null, 1), NOW)).toEqual({
      kind: 'rateLimited',
      message: { key: 'auth.errors.tooManyLookups' },
      retryAt: NOW + 1000,
      waitSeconds: 1,
    });
    // Without a header: the generic text (no wait sentence) and a short lock of the button (N12).
    expect(emailLookupFailure(http(429), NOW)).toEqual({
      kind: 'rateLimited',
      message: { key: 'auth.errors.tooManyLookups' },
      retryAt: NOW + LOOKUP_DEFAULT_WAIT_MS,
      waitSeconds: null,
    });
  });

  it('the text names no e-mail and says to wait even without a header', () => {
    const text = messageText(i18n.t, { key: 'auth.errors.tooManyLookups' });
    expect(text).not.toMatch(/@|\{\{/);
    expect(text.length).toBeGreaterThan(10);
  });

  it('other errors keep the generic messages', () => {
    const offline = emailLookupFailure(
      new NetworkError('POST', '/api/public/tenants-by-email', new TypeError()),
      NOW,
    );
    expect(offline).toMatchObject({ kind: 'message' });
  });
});

describe('changePasswordFailure / mfaFailure', () => {
  it('maps the codes of change-password', () => {
    expect(changePasswordFailure(http(401))).toMatchObject({
      message: { key: 'auth.errors.wrongCurrentPassword' },
    });
    expect(changePasswordFailure(http(422))).toMatchObject({
      message: { key: 'auth.changePassword.weak' },
    });
  });

  it('maps the codes of mfa/verify', () => {
    expect(mfaFailure(http(401), NOW)).toMatchObject({ message: { key: 'auth.errors.wrongCode' } });
    expect(mfaFailure(http(409), NOW)).toMatchObject({
      message: { key: 'auth.errors.mfaUnavailable' },
    });
    expect(mfaFailure(http(422), NOW)).toMatchObject({
      message: { key: 'auth.mfa.invalidFormat' },
    });
    expect(mfaFailure(http(429, null, 30), NOW)).toMatchObject({
      kind: 'rateLimited',
      message: { key: 'auth.errors.tooManyCodes' },
      retryAt: NOW + 30_000,
    });
  });

  it('every message key exists in Polish', () => {
    for (const key of [
      'auth.errors.invalidCredentials',
      'auth.errors.accountDisabled',
      'auth.errors.tooManySignIns',
      'auth.errors.tooManyCodes',
      'auth.errors.wrongCurrentPassword',
      'auth.errors.wrongCode',
      'auth.errors.mfaUnavailable',
      'auth.changePassword.weak',
      'auth.mfa.invalidFormat',
    ]) {
      expect(i18n.exists(key, { lng: 'pl' })).toBe(true);
    }
  });
});

describe('retryInMessage', () => {
  const pl = (seconds: number) => messageText(i18n.getFixedT('pl'), retryInMessage(seconds));

  it('uses minutes (rounded up) from one minute and the Polish plural forms', () => {
    expect(pl(60)).toBe('Spróbuj ponownie za 1 minutę.');
    expect(pl(61)).toBe('Spróbuj ponownie za 2 minuty.');
    expect(pl(840)).toBe('Spróbuj ponownie za 14 minut.');
    expect(pl(1320)).toBe('Spróbuj ponownie za 22 minuty.');
  });

  it('uses seconds below a minute', () => {
    expect(pl(1)).toBe('Spróbuj ponownie za 1 sekundę.');
    expect(pl(3)).toBe('Spróbuj ponownie za 3 sekundy.');
    expect(pl(45)).toBe('Spróbuj ponownie za 45 sekund.');
  });
});
