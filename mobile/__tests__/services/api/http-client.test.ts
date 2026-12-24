import {
  HttpError,
  InvalidResponseError,
  NetworkError,
  ProblemCode,
  RequestAbortedError,
  TimeoutError,
  createHttpClient,
  fieldErrors,
  hasProblemCode,
  isIncompleteAuthError,
  isTransientError,
  isValidationError,
  originOf,
  parseRetryAfter,
} from '@/services/api';

import {
  createFetchMock,
  hangingResponse,
  jsonResponse,
  problemResponse,
} from '../../support/fetch-mock';

const BASE = 'http://localhost:8080';

function client(fetchImpl: typeof fetch, token: string | null = null) {
  return createHttpClient({
    baseUrl: `${BASE}/`,
    fetch: fetchImpl,
    getAccessToken: () => token,
    getLanguage: () => 'pl',
    timeoutMs: 1_000,
  });
}

/** A response as fetch returns it after following redirects (`url` = final address). */
function redirectedTo(url: string, response: Response): Response {
  Object.defineProperty(response, 'url', { value: url });
  return response;
}

async function caught(promise: Promise<unknown>): Promise<unknown> {
  try {
    await promise;
  } catch (error) {
    return error;
  }
  throw new Error('Expected the request to fail');
}

describe('createHttpClient: requests', () => {
  it.each(['', 'localhost:8080', 'ws://localhost:8080', 'http://[::1]:8080'])(
    'refuses the base URL %p at creation',
    (baseUrl) => {
      const { fetch } = createFetchMock(jsonResponse(200, {}));
      expect(() => createHttpClient({ baseUrl, fetch })).toThrow(/http\(s\) origin/);
    },
  );

  it('sends JSON with the bearer token, Accept and Accept-Language, and parses the answer', async () => {
    const { fetch, requests } = createFetchMock(jsonResponse(200, { ok: true }));

    const result = await client(fetch, 'access-1').post<{ ok: boolean }>('/api/x', { a: 1 });

    expect(result).toEqual({ ok: true });
    expect(requests[0]).toMatchObject({
      url: `${BASE}/api/x`,
      method: 'POST',
      body: '{"a":1}',
      headers: {
        Accept: 'application/json, application/problem+json',
        'Accept-Language': 'pl',
        Authorization: 'Bearer access-1',
        'Content-Type': 'application/json',
      },
    });
  });

  it('omits the token for public endpoints and when there is none', async () => {
    const { fetch, requests } = createFetchMock(jsonResponse(200, {}), jsonResponse(200, {}));

    await client(fetch, 'access-1').get('/api/public/mobile/config', { auth: false });
    await client(fetch, null).get('/api/agent/me');

    expect(requests[0]?.headers.Authorization).toBeUndefined();
    expect(requests[1]?.headers.Authorization).toBeUndefined();
  });

  it('encodes the query and skips empty values', async () => {
    const { fetch, requests } = createFetchMock(jsonResponse(200, []));

    await client(fetch).get('/api/customers', {
      query: { search: 'Zażółć & co', limit: 20, page: undefined, agentId: null },
    });

    expect(requests[0]?.url).toBe(
      `${BASE}/api/customers?search=Za%C5%BC%C3%B3%C5%82%C4%87%20%26%20co&limit=20`,
    );
  });

  it('returns undefined for 204 and empty bodies', async () => {
    const { fetch } = createFetchMock(new Response(null, { status: 204 }));

    await expect(client(fetch).delete('/api/agent/me/mobile-devices/1')).resolves.toBeUndefined();
  });

  it.each(['api/x', '//evil.example/x', 'https://evil.example/x', '/api/x#frag'])(
    'refuses the path %s so the token never leaves the API host',
    async (path) => {
      const { fetch } = createFetchMock();

      await expect(client(fetch, 'access-1').get(path)).rejects.toThrow(TypeError);
      expect(fetch).not.toHaveBeenCalled();
    },
  );

  it('fails with InvalidResponseError when a 2xx body is not JSON', async () => {
    const { fetch } = createFetchMock(
      new Response('<html>portal</html>', {
        status: 200,
        headers: { 'Content-Type': 'text/html' },
      }),
    );

    const error = await caught(client(fetch).get('/api/x'));

    expect(error).toBeInstanceOf(InvalidResponseError);
    expect((error as InvalidResponseError).reason).toBe('body');
  });

  it('does not use an answer that a redirect brought from another origin', async () => {
    const { fetch } = createFetchMock(
      redirectedTo('https://portal.example/login', jsonResponse(200, { ok: true })),
      redirectedTo('http://LOCALHOST:8080/api/y', jsonResponse(200, { ok: true })),
    );

    const error = await caught(client(fetch, 'access-1').get('/api/x'));
    const sameOrigin = await client(fetch).get('/api/x');

    expect(error).toBeInstanceOf(InvalidResponseError);
    expect((error as InvalidResponseError).reason).toBe('origin');
    expect(sameOrigin).toEqual({ ok: true });
  });
});

describe('originOf', () => {
  it.each([
    ['http://localhost:8080/api/x', 'http://localhost:8080'],
    ['HTTPS://API.Example.com:443/x?y#z', 'https://api.example.com'],
    ['http://user@host:80', 'http://host'],
    ['https://host:8443', 'https://host:8443'],
    ['ftp://host/x', null],
    ['not a url', null],
  ])('%s -> %s', (url, origin) => {
    expect(originOf(url)).toBe(origin);
  });
});

describe('createHttpClient: ProblemDetail errors', () => {
  it('exposes status and code of a 403 problem+json (pending MFA session)', async () => {
    const { fetch } = createFetchMock(
      problemResponse(403, {
        type: 'https://contactcenter.io/errors/access-denied',
        title: 'Brak dostępu',
        code: ProblemCode.MFA_REQUIRED,
      }),
    );

    const error = await caught(client(fetch, 'pending').get('/api/agent/me'));

    expect(error).toBeInstanceOf(HttpError);
    expect((error as HttpError).status).toBe(403);
    expect((error as HttpError).code).toBe('MFA_REQUIRED');
    expect(isIncompleteAuthError(error)).toBe(true);
    expect(isTransientError(error)).toBe(false);
  });

  it.each([
    ProblemCode.MOBILE_DEVICE_NOT_ACTIVE,
    ProblemCode.MOBILE_DEVICE_SESSION_MISMATCH,
    ProblemCode.MOBILE_APP_DISABLED,
  ])('keeps the mobile code %s of the Voice token endpoint (BE-352)', async (code) => {
    const { fetch } = createFetchMock(problemResponse(403, { code }));

    const error = await caught(client(fetch, 'a').post('/api/telephony/voice-token/mobile', {}));

    expect(hasProblemCode(error, code)).toBe(true);
    expect(isIncompleteAuthError(error)).toBe(false);
  });

  it('reads field errors of a 422 validation failure', async () => {
    const { fetch } = createFetchMock(
      problemResponse(422, {
        type: 'https://contactcenter.io/errors/validation-failed',
        errors: { email: 'must not be blank', ignored: 42 },
      }),
    );

    const error = await caught(client(fetch).post('/api/public/tenants-by-email', {}));

    expect(isValidationError(error)).toBe(true);
    expect(fieldErrors(error)).toEqual({ email: 'must not be blank' });
  });

  it('takes Retry-After from the header, then from the body', async () => {
    const { fetch } = createFetchMock(
      problemResponse(429, { retryAfterSeconds: 99 }, { 'Retry-After': '30' }),
      problemResponse(429, { retryAfterSeconds: 45 }),
    );

    const fromHeader = (await caught(client(fetch).post('/api/auth/mfa/verify', {}))) as HttpError;
    const fromBody = (await caught(client(fetch).post('/api/auth/mfa/verify', {}))) as HttpError;

    expect(fromHeader.retryAfterSeconds).toBe(30);
    expect(fromBody.retryAfterSeconds).toBe(45);
    expect(isTransientError(fromHeader)).toBe(true);
  });

  it('does not parse a non-JSON error body (proxy HTML page)', async () => {
    const { fetch } = createFetchMock(
      new Response('<html>Bad gateway</html>', {
        status: 502,
        headers: { 'Content-Type': 'text/html' },
      }),
    );

    const error = (await caught(client(fetch).get('/api/x'))) as HttpError;

    expect(error.status).toBe(502);
    expect(error.problem).toBeNull();
    expect(isTransientError(error)).toBe(true);
  });

  it('never puts the token or the body into the error message', async () => {
    const { fetch } = createFetchMock(problemResponse(401, { detail: 'x' }));

    const error = (await caught(
      client(fetch, 'secret-token').post('/api/auth/refresh', { refreshToken: 'secret-refresh' }),
    )) as HttpError;

    expect(error.message).toBe('HTTP 401 for POST /api/auth/refresh');
    expect(JSON.stringify({ ...error, message: error.message })).not.toMatch(/secret/);
  });
});

describe('createHttpClient: no response', () => {
  it('maps a failed fetch to NetworkError (transient)', async () => {
    const { fetch } = createFetchMock(new TypeError('Network request failed'));

    const error = await caught(client(fetch).get('/api/x'));

    expect(error).toBeInstanceOf(NetworkError);
    expect(isTransientError(error)).toBe(true);
  });

  it('gives up after the timeout with TimeoutError', async () => {
    jest.useFakeTimers();
    try {
      const { fetch } = createFetchMock(hangingResponse);
      const pending = caught(client(fetch).get('/api/x'));

      jest.advanceTimersByTime(1_000);

      const error = await pending;
      expect(error).toBeInstanceOf(TimeoutError);
      expect((error as TimeoutError).timeoutMs).toBe(1_000);
    } finally {
      jest.useRealTimers();
    }
  });

  it('reports a caller abort as RequestAbortedError, not as a failure', async () => {
    const { fetch } = createFetchMock(hangingResponse);
    const controller = new AbortController();
    const pending = caught(client(fetch).get('/api/x', { signal: controller.signal }));

    controller.abort();

    const error = await pending;
    expect(error).toBeInstanceOf(RequestAbortedError);
    expect(isTransientError(error)).toBe(false);
  });
});

describe('parseRetryAfter', () => {
  it('reads delta-seconds and HTTP dates', () => {
    const now = Date.parse('2026-12-24T10:00:00Z');

    expect(parseRetryAfter('120', now)).toBe(120);
    expect(parseRetryAfter('Thu, 24 Dec 2026 10:00:30 GMT', now)).toBe(30);
    expect(parseRetryAfter('Thu, 24 Dec 2026 09:00:00 GMT', now)).toBe(0);
    expect(parseRetryAfter('soon', now)).toBeNull();
    expect(parseRetryAfter(null, now)).toBeNull();
  });
});
