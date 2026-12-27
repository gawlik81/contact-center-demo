import {
  HttpError,
  isHttpError,
  isValidationError,
  problemTypeSlug,
  RequestAbortedError,
} from '@/services/api';
import { NoSessionError, SessionEndedError, SignInExpiredError } from '@/services/auth';
import { describeApiError, type Message } from '@/shared/i18n/api-error-message';

/** What a sign-in screen shows after a failed call. */
export type AuthFailure =
  /** Nothing: the session screen already changed (or the call was abandoned). */
  | { kind: 'silent' }
  | { kind: 'message'; message: Message }
  /**
   * 429: message plus a countdown to `retryAt` (epoch ms) when the server said how long;
   * `waitSeconds` is that wait as first announced (the sentence does not change every second).
   */
  | { kind: 'rateLimited'; message: Message; retryAt: number | null; waitSeconds: number | null };

/**
 * Every 401 of the sign-in endpoints is about what the agent typed (MOB-006: never "session
 * expired"); the generic mapping (describeApiError) is used only for the rest.
 */
function common(error: unknown): AuthFailure | null {
  if (
    // The session (or the unfinished login) is already over: the state shows the right screen.
    error instanceof SessionEndedError ||
    error instanceof NoSessionError ||
    error instanceof SignInExpiredError ||
    error instanceof RequestAbortedError
  ) {
    return { kind: 'silent' };
  }
  return null;
}

/**
 * `defaultWaitMs`: without Retry-After the button is still locked this long (the wait sentence is
 * left out, the server named no time), so taps cannot pile up on the limiter (MOB-010 N12).
 */
function rateLimited(
  error: HttpError,
  key: string,
  now: number,
  defaultWaitMs: number | null = null,
): AuthFailure {
  const retryAt =
    error.retryAfterSeconds !== null
      ? now + error.retryAfterSeconds * 1000
      : defaultWaitMs !== null
        ? now + defaultWaitMs
        : null;
  return { kind: 'rateLimited', message: { key }, retryAt, waitSeconds: error.retryAfterSeconds };
}

/** Lock of the organization lookup after a 429 without Retry-After (nginx). */
export const LOOKUP_DEFAULT_WAIT_MS = 30_000;

function fallback(error: unknown): AuthFailure {
  return { kind: 'message', message: describeApiError(error) };
}

/**
 * `POST /api/public/tenants-by-email`. 429 comes from nginx (no ProblemDetail) or from the backend
 * limiter (BE-414: per address and per e-mail); only the status and Retry-After count, so the text
 * is the same whatever the e-mail and says nothing about whether it exists. Without Retry-After the
 * button stays locked {@link LOOKUP_DEFAULT_WAIT_MS}.
 */
export function emailLookupFailure(error: unknown, now: number): AuthFailure {
  const known = common(error);
  if (known) return known;
  if (isHttpError(error, 429)) {
    return rateLimited(error, 'auth.errors.tooManyLookups', now, LOOKUP_DEFAULT_WAIT_MS);
  }
  return fallback(error);
}

/** `POST /api/auth/login`: 401 bad credentials, 403 account-disabled, 429 (CGNAT-wide limiter). */
export function signInFailure(error: unknown, now: number): AuthFailure {
  const known = common(error);
  if (known) return known;
  if (isHttpError(error, 401)) {
    return { kind: 'message', message: { key: 'auth.errors.invalidCredentials' } };
  }
  if (isHttpError(error, 403) && problemTypeSlug(error.problem) === 'account-disabled') {
    return { kind: 'message', message: { key: 'auth.errors.accountDisabled' } };
  }
  if (isHttpError(error, 429)) return rateLimited(error, 'auth.errors.tooManySignIns', now);
  // 422: a value the client let through that the server refuses (e.g. password length).
  if (isValidationError(error)) {
    return { kind: 'message', message: { key: 'auth.errors.invalidCredentials' } };
  }
  return fallback(error);
}

/** `POST /api/auth/change-password`: 401 wrong current password, 422 weak new password. */
export function changePasswordFailure(error: unknown): AuthFailure {
  const known = common(error);
  if (known) return known;
  if (isHttpError(error, 401)) {
    return { kind: 'message', message: { key: 'auth.errors.wrongCurrentPassword' } };
  }
  if (isHttpError(error, 422)) {
    return { kind: 'message', message: { key: 'auth.changePassword.weak' } };
  }
  return fallback(error);
}

/** `POST /api/auth/mfa/verify`: 401 wrong code, 409 MFA unusable (BE-375), 429 + Retry-After. */
export function mfaFailure(error: unknown, now: number): AuthFailure {
  const known = common(error);
  if (known) return known;
  if (isHttpError(error, 401))
    return { kind: 'message', message: { key: 'auth.errors.wrongCode' } };
  if (isHttpError(error, 409)) {
    return { kind: 'message', message: { key: 'auth.errors.mfaUnavailable' } };
  }
  if (isHttpError(error, 422)) {
    return { kind: 'message', message: { key: 'auth.mfa.invalidFormat' } };
  }
  if (isHttpError(error, 429)) return rateLimited(error, 'auth.errors.tooManyCodes', now);
  return fallback(error);
}

/** Text of a wait: minutes (rounded up) from one minute on, else seconds; plural forms. */
export function retryInMessage(seconds: number): Message {
  return seconds >= 60
    ? { key: 'auth.retryInMinutes', params: { count: Math.ceil(seconds / 60) } }
    : { key: 'auth.retryInSeconds', params: { count: seconds } };
}
