import {
  HttpError,
  InvalidResponseError,
  NetworkError,
  RequestAbortedError,
  TimeoutError,
} from './api-error';
import { parseProblemDetail } from './problem-detail';

export type HttpMethod = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';

export type QueryValue = string | number | boolean | null | undefined;

export interface RequestOptions {
  /** Serialized as JSON. */
  body?: unknown;
  /** `null` / `undefined` values are skipped. */
  query?: Readonly<Record<string, QueryValue>>;
  headers?: Readonly<Record<string, string>>;
  signal?: AbortSignal;
  /** Send the access token when there is one (default true). Public endpoints pass false. */
  auth?: boolean;
  timeoutMs?: number;
}

export interface HttpClientOptions {
  /** Origin of the API, e.g. `https://api.example.com` (no trailing path). */
  baseUrl: string;
  /** Access token for the `Authorization` header (the session client passes it per request). */
  getAccessToken?: () => string | null;
  /** Value of `Accept-Language` (backend messages follow the app language). */
  getLanguage?: () => string | null;
  /** Defaults to the global `fetch`, read at request time (tests replace it). */
  fetch?: typeof fetch;
  timeoutMs?: number;
}

export interface HttpClient {
  request<T>(method: HttpMethod, path: string, options?: RequestOptions): Promise<T>;
  get<T>(path: string, options?: Omit<RequestOptions, 'body'>): Promise<T>;
  post<T>(path: string, body?: unknown, options?: Omit<RequestOptions, 'body'>): Promise<T>;
  put<T>(path: string, body?: unknown, options?: Omit<RequestOptions, 'body'>): Promise<T>;
  delete<T = void>(path: string, options?: Omit<RequestOptions, 'body'>): Promise<T>;
}

export const DEFAULT_TIMEOUT_MS = 15_000;

const ACCEPT = 'application/json, application/problem+json';

/**
 * Small fetch-based client for the backend REST API. Errors are typed (see api-error.ts) and
 * ProblemDetail bodies are parsed; nothing is logged, so tokens and personal data stay out of logs.
 */
export function createHttpClient(options: HttpClientOptions): HttpClient {
  const baseUrl = options.baseUrl.replace(/\/+$/, '');
  const baseOrigin = originOf(baseUrl);
  if (baseOrigin === null) {
    // Fail at start-up, not on the first request; IPv6 literals are unsupported (app-variant.js).
    throw new Error(`createHttpClient: baseUrl must be an http(s) origin, got "${baseUrl}"`);
  }
  const defaultTimeoutMs = options.timeoutMs ?? DEFAULT_TIMEOUT_MS;

  async function request<T>(
    method: HttpMethod,
    path: string,
    requestOptions: RequestOptions = {},
  ): Promise<T> {
    const url = buildUrl(baseUrl, path, requestOptions.query);
    const headers: Record<string, string> = { Accept: ACCEPT, ...requestOptions.headers };
    const language = options.getLanguage?.();
    if (language) headers['Accept-Language'] = language;
    if (requestOptions.auth !== false) {
      const token = options.getAccessToken?.();
      if (token) headers.Authorization = `Bearer ${token}`;
    }
    let body: string | undefined;
    if (requestOptions.body !== undefined) {
      headers['Content-Type'] = 'application/json';
      body = JSON.stringify(requestOptions.body);
    }

    const timeoutMs = requestOptions.timeoutMs ?? defaultTimeoutMs;
    const controller = new AbortController();
    let timedOut = false;
    const timer = setTimeout(() => {
      timedOut = true;
      controller.abort();
    }, timeoutMs);
    const callerSignal = requestOptions.signal;
    const onCallerAbort = () => controller.abort();
    if (callerSignal?.aborted) controller.abort();
    else callerSignal?.addEventListener('abort', onCallerAbort);

    try {
      const fetchImpl = options.fetch ?? globalThis.fetch;
      let response: Response;
      try {
        response = await fetchImpl(url, { method, headers, body, signal: controller.signal });
      } catch (error) {
        throw failure(error);
      }
      // fetch follows redirects; an answer from another origin is never used (empty url: the
      // platform did not report it, nothing to compare). This check only stops the app from
      // trusting such a response. It does not keep the token from the other host: on Android,
      // OkHttp (under RN fetch) drops the Authorization header when a redirect changes host or
      // scheme.
      if (response.url && originOf(response.url) !== baseOrigin) {
        throw new InvalidResponseError(method, path, response.status, 'origin');
      }

      let text: string;
      try {
        text = await response.text();
      } catch (error) {
        throw failure(error);
      }

      if (!response.ok) {
        // A non-JSON error body is typically an HTML page of a proxy: never shown, never parsed.
        const problem = isJson(response) ? parseProblemDetail(safeParse(text)) : null;
        const retryAfter =
          parseRetryAfter(response.headers.get('Retry-After')) ??
          problem?.retryAfterSeconds ??
          null;
        throw new HttpError(method, path, response.status, problem, retryAfter);
      }
      if (text.trim() === '') return undefined as T;
      const parsed = safeParse(text);
      if (parsed === INVALID_JSON) throw new InvalidResponseError(method, path, response.status);
      return parsed as T;
    } finally {
      clearTimeout(timer);
      callerSignal?.removeEventListener('abort', onCallerAbort);
    }

    function failure(error: unknown): Error {
      if (timedOut) return new TimeoutError(method, path, timeoutMs);
      if (callerSignal?.aborted) return new RequestAbortedError(method, path);
      return new NetworkError(method, path, error);
    }
  }

  return {
    request,
    get: (path, opts) => request('GET', path, opts),
    post: (path, body, opts) => request('POST', path, { ...opts, body }),
    put: (path, body, opts) => request('PUT', path, { ...opts, body }),
    delete: (path, opts) => request('DELETE', path, opts),
  };
}

/**
 * Only paths of this API: a relative path starting with a single `/`, without a fragment. An
 * absolute or protocol-relative URL would send the access token to another host.
 */
function buildUrl(
  baseUrl: string,
  path: string,
  query: Readonly<Record<string, QueryValue>> | undefined,
): string {
  if (!path.startsWith('/') || path.startsWith('//')) {
    throw new TypeError(`API path must start with a single "/": "${path}"`);
  }
  if (path.includes('#')) {
    throw new TypeError(`API path must not contain a fragment: "${path}"`);
  }
  const params = Object.entries(query ?? {})
    .filter((entry): entry is [string, string | number | boolean] => entry[1] != null)
    .map(([key, value]) => `${encodeURIComponent(key)}=${encodeURIComponent(String(value))}`);
  const separator = path.includes('?') ? '&' : '?';
  return `${baseUrl}${path}${params.length > 0 ? separator + params.join('&') : ''}`;
}

/**
 * `scheme://host[:port]` in lower case without the default port, or null. Own parser: the URL
 * class of React Native is regex-based and does not normalize, Node's does; this behaves the same
 * on both.
 */
export function originOf(url: string): string | null {
  const match = /^(https?):\/\/(?:[^@/?#]*@)?([^/?#:]+)(?::(\d+))?(?:[/?#]|$)/i.exec(url.trim());
  if (!match) return null;
  const scheme = match[1]!.toLowerCase();
  const host = match[2]!.toLowerCase();
  const port = match[3];
  const defaultPort = scheme === 'https' ? '443' : '80';
  return port && port !== defaultPort ? `${scheme}://${host}:${port}` : `${scheme}://${host}`;
}

function isJson(response: Response): boolean {
  const contentType = response.headers.get('Content-Type') ?? '';
  return /^application\/([\w.+-]+\+)?json\b/i.test(contentType.trim());
}

const INVALID_JSON = Symbol('invalid-json');

function safeParse(text: string): unknown {
  if (text.trim() === '') return null;
  try {
    return JSON.parse(text) as unknown;
  } catch {
    return INVALID_JSON;
  }
}

/**
 * Seconds from a `Retry-After` header: delta-seconds or an HTTP date (RFC 9110 §10.2.3). Null when
 * absent or unreadable.
 */
export function parseRetryAfter(value: string | null, now: number = Date.now()): number | null {
  if (value === null) return null;
  const trimmed = value.trim();
  if (/^\d+$/.test(trimmed)) return Number(trimmed);
  const date = Date.parse(trimmed);
  if (Number.isNaN(date)) return null;
  return Math.max(0, Math.ceil((date - now) / 1000));
}
