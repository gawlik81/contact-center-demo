/** A `fetch` double returning queued responses and recording the requests. */
export interface RecordedRequest {
  url: string;
  method: string;
  headers: Record<string, string>;
  body: string | undefined;
  signal: AbortSignal | undefined;
}

export function jsonResponse(
  status: number,
  body: unknown,
  headers: Record<string, string> = {},
  contentType = 'application/json',
): Response {
  return new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: { 'Content-Type': contentType, ...headers },
  });
}

export function problemResponse(
  status: number,
  problem: Record<string, unknown>,
  headers: Record<string, string> = {},
): Response {
  return jsonResponse(status, { status, ...problem }, headers, 'application/problem+json');
}

export function createFetchMock(
  ...responses: (Response | Error | ((req: RecordedRequest) => Promise<Response>))[]
) {
  const requests: RecordedRequest[] = [];
  const fetchMock = jest.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const request: RecordedRequest = {
      url: String(input),
      method: init?.method ?? 'GET',
      headers: { ...(init?.headers as Record<string, string> | undefined) },
      body: init?.body as string | undefined,
      signal: init?.signal ?? undefined,
    };
    requests.push(request);
    const next = responses.shift();
    if (next === undefined) throw new Error('No response queued');
    if (next instanceof Error) throw next;
    if (typeof next === 'function') return next(request);
    return next;
  });
  return { fetch: fetchMock as unknown as typeof fetch, requests };
}

/** Never answers; rejects with an AbortError when the request signal aborts (like fetch). */
export function hangingResponse(request: RecordedRequest): Promise<Response> {
  return new Promise((_, reject) => {
    request.signal?.addEventListener('abort', () => {
      const error = new Error('Aborted');
      error.name = 'AbortError';
      reject(error);
    });
  });
}
