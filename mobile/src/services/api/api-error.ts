import { INCOMPLETE_AUTH_CODES, problemTypeSlug, type ProblemDetail } from './problem-detail';

/**
 * Base of every error the HTTP client throws. Messages never contain request bodies, headers or
 * tokens, so an error may be shown or reported as is.
 */
export abstract class ApiError extends Error {
  abstract readonly kind: 'http' | 'network' | 'timeout' | 'aborted' | 'invalid-response';

  protected constructor(
    message: string,
    readonly method: string,
    readonly path: string,
    options?: { cause?: unknown },
  ) {
    super(message, options);
  }
}

/** The server answered with a non-2xx status. */
export class HttpError extends ApiError {
  readonly kind = 'http';

  constructor(
    method: string,
    path: string,
    readonly status: number,
    /** Parsed body when it was JSON (`application/problem+json` or `application/json`). */
    readonly problem: ProblemDetail | null,
    /** From the `Retry-After` header, else from `problem.retryAfterSeconds` (429 and 503). */
    readonly retryAfterSeconds: number | null,
  ) {
    super(`HTTP ${status} for ${method} ${path}`, method, path);
    this.name = 'HttpError';
  }

  get code(): string | null {
    return this.problem?.code ?? null;
  }
}

/** No response: offline, DNS, TLS or connection refused (e.g. missing `adb reverse`). */
export class NetworkError extends ApiError {
  readonly kind = 'network';

  constructor(method: string, path: string, cause: unknown) {
    super(`Network error for ${method} ${path}`, method, path, { cause });
    this.name = 'NetworkError';
  }
}

/** The client gave up waiting for the response. */
export class TimeoutError extends ApiError {
  readonly kind = 'timeout';

  constructor(
    method: string,
    path: string,
    readonly timeoutMs: number,
  ) {
    super(`Timeout after ${timeoutMs} ms for ${method} ${path}`, method, path);
    this.name = 'TimeoutError';
  }
}

/** The caller aborted the request (screen left, newer request started). Not a failure to show. */
export class RequestAbortedError extends ApiError {
  readonly kind = 'aborted';

  constructor(method: string, path: string) {
    super(`Request aborted: ${method} ${path}`, method, path);
    this.name = 'RequestAbortedError';
  }
}

/**
 * An answer the client does not trust: a 2xx body that is not JSON (`body`), or a response that
 * came from another origin after a redirect (`origin`, e.g. a captive portal or a proxy).
 */
export class InvalidResponseError extends ApiError {
  readonly kind = 'invalid-response';

  constructor(
    method: string,
    path: string,
    readonly status: number,
    readonly reason: 'body' | 'origin' = 'body',
  ) {
    super(
      reason === 'origin'
        ? `Response from another origin (HTTP ${status}) for ${method} ${path}`
        : `Invalid response body (HTTP ${status}) for ${method} ${path}`,
      method,
      path,
    );
    this.name = 'InvalidResponseError';
  }
}

export function isHttpError(error: unknown, status?: number): error is HttpError {
  return error instanceof HttpError && (status === undefined || error.status === status);
}

/**
 * An HTTP error whose ProblemDetail `code` is one of `codes`. The predicates below return a plain
 * boolean, not a type guard: a false result must not narrow an HttpError away.
 */
export function hasProblemCode(error: unknown, ...codes: string[]): boolean {
  return error instanceof HttpError && error.code !== null && codes.includes(error.code);
}

/**
 * 403 `MFA_REQUIRED` / `PASSWORD_CHANGE_REQUIRED`: the session is pending. Not a reason to refresh
 * the token (that would be a 401); the login flow must finish first (MOB-006).
 */
export function isIncompleteAuthError(error: unknown): boolean {
  return isHttpError(error, 403) && hasProblemCode(error, ...INCOMPLETE_AUTH_CODES);
}

/**
 * 422 of request validation (BE-273): type `validation-failed` or a non-empty `errors` map. Other
 * 422 answers (e.g. `resource-limit-exceeded`, business rules) have no fields to highlight.
 */
export function isValidationError(error: unknown): boolean {
  if (!isHttpError(error, 422)) return false;
  const errors = error.problem?.errors;
  return (
    problemTypeSlug(error.problem) === 'validation-failed' ||
    (errors !== undefined && Object.keys(errors).length > 0)
  );
}

/** Field -> message of a 422 response; empty when there are none. */
export function fieldErrors(error: unknown): Readonly<Record<string, string>> {
  return error instanceof HttpError && isValidationError(error)
    ? (error.problem?.errors ?? {})
    : {};
}

/**
 * Worth retrying later without changing anything: no response, a timeout, 5xx, or 429. These never
 * end a session (R36-10); 401/403 do (MOB-006).
 */
export function isTransientError(error: unknown): boolean {
  if (error instanceof NetworkError || error instanceof TimeoutError) return true;
  return error instanceof HttpError && (error.status >= 500 || error.status === 429);
}
