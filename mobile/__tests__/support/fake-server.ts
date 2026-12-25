import { jsonResponse, problemResponse, type RecordedRequest } from './fetch-mock';
import { accessToken, refreshToken } from './tokens';

type Handler = (request: RecordedRequest) => Response | Error | Promise<Response>;

/**
 * A `fetch` double that answers by route (`METHOD /path`), so parallel requests need no fixed
 * order. Each route has a queue; the last handler of a queue answers again when it runs out
 * (use `once` for a single answer). Every request is recorded, with its headers and body.
 */
export class FakeServer {
  readonly requests: RecordedRequest[] = [];
  private readonly routes = new Map<string, { handler: Handler; once: boolean }[]>();

  readonly fetch = jest.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input);
    const request: RecordedRequest = {
      url,
      method: init?.method ?? 'GET',
      headers: { ...(init?.headers as Record<string, string> | undefined) },
      body: init?.body as string | undefined,
      signal: init?.signal ?? undefined,
    };
    this.requests.push(request);
    const key = `${request.method} ${pathOf(url)}`;
    const queue = this.routes.get(key);
    const entry = queue?.[0];
    if (!queue || !entry) throw new Error(`FakeServer: no handler for ${key}`);
    if (entry.once && queue.length > 1) queue.shift();
    else if (entry.once) this.routes.delete(key);
    const answer = await entry.handler(request);
    if (answer instanceof Error) throw answer;
    return answer;
  }) as unknown as jest.Mock<Promise<Response>, [RequestInfo | URL, RequestInit?]> & typeof fetch;

  /** Answers `route` with `handler` from now on (after the queued `once` answers). */
  on(route: string, handler: Handler): this {
    const queue = this.routes.get(route) ?? [];
    queue.push({ handler, once: false });
    this.routes.set(route, queue);
    return this;
  }

  /** Answers the next request of `route` once, before the standing answers. */
  once(route: string, handler: Handler): this {
    const queue = this.routes.get(route) ?? [];
    const firstStanding = queue.findIndex((entry) => !entry.once);
    queue.splice(firstStanding < 0 ? queue.length : firstStanding, 0, { handler, once: true });
    this.routes.set(route, queue);
    return this;
  }

  /** Requests of one route, in order. */
  calls(route: string): RecordedRequest[] {
    return this.requests.filter((r) => `${r.method} ${pathOf(r.url)}` === route);
  }

  json(request: RecordedRequest): unknown {
    return request.body ? JSON.parse(request.body) : undefined;
  }
}

export function pathOf(url: string): string {
  return url.replace(/^https?:\/\/[^/]+/, '').split('?')[0] ?? '';
}

export const ok = (body: unknown) => () => jsonResponse(200, body);
export const noContent = () => () => new Response(null, { status: 204 });
export const problem =
  (status: number, body: Record<string, unknown> = {}, headers: Record<string, string> = {}) =>
  () =>
    problemResponse(status, body, headers);
export const networkDown = () => () => new TypeError('Network request failed');

/** Problem bodies of the backend (GlobalExceptionHandler / UnauthorizedResponseWriter). */
export const PROBLEMS = {
  invalidCredentials: { type: 'https://contactcenter.io/errors/invalid-credentials' },
  invalidToken: { type: 'https://contactcenter.io/errors/invalid-token' },
  accountDisabled: { type: 'https://contactcenter.io/errors/account-disabled' },
  unauthorized: { type: 'https://contactcenter.io/errors/unauthorized' },
  mfaRequired: { type: 'https://contactcenter.io/errors/mfa-required', code: 'MFA_REQUIRED' },
  rateLimited: (seconds: number) => ({
    type: 'https://contactcenter.io/errors/rate-limit-exceeded',
    retryAfterSeconds: seconds,
  }),
};

/**
 * `POST /api/auth/refresh` of a backend with the rotation grace window (BE-406). The token presented first is the live
 * one; a successful call rotates it into a successor. Within the window the already rotated token is answered with the
 * SAME successor (no second rotation); with `graceWindow: false` it is a 401 `invalid-token` (the old backend).
 * `loseAnswerOf` loses the answer (network down) of the n-th rotation (1-based) AFTER the server processed it.
 */
export function rotatingRefresh(options: { graceWindow?: boolean; loseAnswerOf?: number } = {}): {
  handler: (request: RecordedRequest) => Response | Error;
  rotations: () => number;
} {
  const { graceWindow = true, loseAnswerOf } = options;
  const successors = new Map<string, { accessToken: string; refreshToken: string }>();
  let rotations = 0;
  const handler = (request: RecordedRequest): Response | Error => {
    const presented =
      (JSON.parse(request.body ?? '{}') as { refreshToken?: string }).refreshToken ?? '';
    const known = successors.get(presented);
    if (known) {
      return graceWindow
        ? jsonResponse(200, { ...known, tokenType: 'Bearer' })
        : problemResponse(401, PROBLEMS.invalidToken);
    }
    const successor = { accessToken: accessToken(), refreshToken: refreshToken() };
    successors.set(presented, successor);
    rotations += 1;
    if (rotations === loseAnswerOf) return new TypeError('Network request failed');
    return jsonResponse(200, { ...successor, tokenType: 'Bearer' });
  };
  return { handler, rotations: () => rotations };
}
