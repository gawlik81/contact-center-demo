import type { TFunction } from 'i18next';

import {
  HttpError,
  InvalidResponseError,
  NetworkError,
  ProblemCode,
  TimeoutError,
  isValidationError,
} from '@/services/api';

/** A text to show later: an i18n key and its parameters. */
export interface Message<K extends string = string> {
  key: K;
  params?: Record<string, string | number>;
}

/**
 * Text of a {@link Message}. One cast for all callers: the typed `t` cannot resolve a union of keys
 * with optional parameters. The keys of every Message type are literal unions of keys that exist
 * (missing ones fail the i18n tests through describeApiError / the screens).
 */
export function messageText(t: TFunction, message: Message): string {
  return String(t(message.key as never, (message.params ?? {}) as never));
}

/** i18n key (under `errors.`) and its parameters. */
export type ErrorMessage = Message<ErrorKey>;

type ErrorKey =
  | 'errors.network'
  | 'errors.timeout'
  | 'errors.server'
  | 'errors.forbidden'
  | 'errors.notFound'
  | 'errors.validation'
  | 'errors.rateLimited'
  | 'errors.rateLimitedLater'
  | 'errors.sessionExpired'
  | 'errors.mobileAppDisabled'
  | 'errors.unexpected';

/**
 * Generic user message for an API error. Screens with their own wording (login, Voice
 * registration) check codes first and fall back to this. Server `detail` texts are not shown: they
 * are Polish only.
 */
export function describeApiError(error: unknown): ErrorMessage {
  if (error instanceof NetworkError) return { key: 'errors.network' };
  if (error instanceof TimeoutError) return { key: 'errors.timeout' };
  if (error instanceof InvalidResponseError) return { key: 'errors.unexpected' };
  if (!(error instanceof HttpError)) return { key: 'errors.unexpected' };
  if (error.code === ProblemCode.MOBILE_APP_DISABLED) {
    return { key: 'errors.mobileAppDisabled' };
  }
  if (error.status === 401) return { key: 'errors.sessionExpired' };
  if (error.status === 403) return { key: 'errors.forbidden' };
  if (error.status === 404) return { key: 'errors.notFound' };
  if (isValidationError(error)) return { key: 'errors.validation' };
  if (error.status === 429) {
    return error.retryAfterSeconds !== null
      ? { key: 'errors.rateLimited', params: { seconds: error.retryAfterSeconds } }
      : { key: 'errors.rateLimitedLater' };
  }
  if (error.status >= 500) return { key: 'errors.server' };
  return { key: 'errors.unexpected' };
}
