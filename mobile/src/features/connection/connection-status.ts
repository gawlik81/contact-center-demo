import { HttpError, InvalidResponseError, NetworkError } from '@/services/api';
import { describeApiError, type ErrorMessage, type Message } from '@/shared/i18n/api-error-message';

export type ConnectionStatus =
  | { state: 'checking' }
  | { state: 'ok' }
  | { state: 'failed'; message: ConnectionMessage; unreachable: boolean };

export type ConnectionMessage =
  ErrorMessage | Message<'connection.unexpected' | 'connection.invalid'>;

/**
 * What the server check tells the agent. A 4xx on a public endpoint means a wrong address (another
 * server, a proxy page), not a session problem, so it gets its own wording.
 */
export function connectionFailure(error: unknown): Extract<ConnectionStatus, { state: 'failed' }> {
  const unreachable = error instanceof NetworkError;
  if (error instanceof InvalidResponseError) {
    return { state: 'failed', message: { key: 'connection.invalid' }, unreachable };
  }
  if (error instanceof HttpError && error.status < 500 && error.status !== 429) {
    return {
      state: 'failed',
      message: { key: 'connection.unexpected', params: { status: error.status } },
      unreachable,
    };
  }
  return { state: 'failed', message: describeApiError(error), unreachable };
}
