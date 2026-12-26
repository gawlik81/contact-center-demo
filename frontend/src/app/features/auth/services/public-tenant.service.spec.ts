import { TestBed } from '@angular/core/testing';
import {
  HttpClient,
  HttpErrorResponse,
  HttpHeaders,
  provideHttpClient,
} from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TranslocoService } from '@jsverse/transloco';
import { throwError } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { PublicTenantService, TenantLookupError } from './public-tenant.service';
import { SKIP_ERROR_TOAST } from '../../../core/interceptors/error-handler.interceptor';
import { NotificationService } from '../../../core/services/notification.service';

describe('PublicTenantService.getTenantsByEmail (FE-209)', () => {
  let service: PublicTenantService;
  let http: HttpTestingController;
  let notifications: { warning: ReturnType<typeof vi.fn>; error: ReturnType<typeof vi.fn> };

  /** Sends the request and returns what the caller got. */
  function lookup(): { value?: unknown; error?: unknown } {
    const result: { value?: unknown; error?: unknown } = {};
    service.getTenantsByEmail('agent@example.com').subscribe({
      next: (v) => (result.value = v),
      error: (e) => (result.error = e),
    });
    return result;
  }

  beforeEach(() => {
    notifications = { warning: vi.fn(), error: vi.fn() };
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: NotificationService, useValue: notifications },
        { provide: TranslocoService, useValue: { translate: (key: string) => key } },
      ],
    });
    service = TestBed.inject(PublicTenantService);
    http = TestBed.inject(HttpTestingController);
  });

  function respond(
    body: string | object | null,
    init: { status: number; statusText: string; headers?: Record<string, string> },
  ) {
    const req = http.expectOne((r) => r.url.endsWith('/public/tenants-by-email'));
    expect(req.request.context.get(SKIP_ERROR_TOAST)).toBe(true);
    req.flush(body, { ...init, headers: new HttpHeaders(init.headers ?? {}) });
  }

  it('200 returns the response unchanged', () => {
    const body = { tenants: [{ id: 't1', name: 'Org' }], superAdminAccount: false };
    const result = lookup();
    respond(body, { status: 200, statusText: 'OK' });
    expect(result.value).toEqual(body);
    expect(result.error).toBeUndefined();
  });

  it('429 with Retry-After header: rate-limited error with the seconds', () => {
    const result = lookup();
    respond(
      { retryAfterSeconds: 5 },
      {
        status: 429,
        statusText: 'Too Many Requests',
        headers: { 'Retry-After': '120' },
      },
    );
    expect(result.error).toBeInstanceOf(TenantLookupError);
    expect(result.error).toMatchObject({ kind: 'rate-limited', retryAfterSeconds: 120 });
    expect(notifications.warning).not.toHaveBeenCalled();
  });

  it('429 from the backend body only: uses retryAfterSeconds', () => {
    const result = lookup();
    respond(
      { title: 'Zbyt wiele żądań', retryAfterSeconds: 300 },
      { status: 429, statusText: 'Too Many Requests' },
    );
    expect(result.error).toMatchObject({ kind: 'rate-limited', retryAfterSeconds: 300 });
  });

  it('429 nginx style (HTML body, no header): rate-limited without a wait time', () => {
    const result = lookup();
    // Angular's shape for a body that fails JSON parsing: { error: SyntaxError, text }.
    respond(
      { error: new SyntaxError('Unexpected token <'), text: '<html>429</html>' },
      {
        status: 429,
        statusText: 'Too Many Requests',
      },
    );
    expect(result.error).toMatchObject({ kind: 'rate-limited', retryAfterSeconds: null });
  });

  it('429 with an unusable Retry-After (HTTP date, zero) ignores it', () => {
    const result = lookup();
    respond(null, {
      status: 429,
      statusText: 'Too Many Requests',
      headers: { 'Retry-After': 'Wed, 21 Oct 2026 07:28:00 GMT' },
    });
    expect(result.error).toMatchObject({ kind: 'rate-limited', retryAfterSeconds: null });
  });

  it('5xx: unavailable error, never an empty list', () => {
    const result = lookup();
    respond(null, { status: 503, statusText: 'Service Unavailable' });
    expect(result.error).toMatchObject({ kind: 'unavailable' });
    expect(result.value).toBeUndefined();
    expect(notifications.error).not.toHaveBeenCalled();
  });

  it('network error: unavailable error', () => {
    const result = lookup();
    http
      .expectOne((r) => r.url.endsWith('/public/tenants-by-email'))
      .error(new ProgressEvent('error'));
    expect(result.error).toMatchObject({ kind: 'unavailable' });
  });

  it('422: keeps the old behaviour (empty list, global warning)', () => {
    const result = lookup();
    respond({ detail: 'Nieprawidłowy e-mail' }, { status: 422, statusText: 'Unprocessable' });
    expect(result.value).toEqual({ tenants: [], superAdminAccount: false });
    expect(notifications.warning).toHaveBeenCalledTimes(1);
  });

  it('Retry-After above one day is ignored (generic text), exactly one day is kept', () => {
    let result = lookup();
    respond(null, {
      status: 429,
      statusText: 'Too Many Requests',
      headers: { 'Retry-After': '86401' },
    });
    expect(result.error).toMatchObject({ kind: 'rate-limited', retryAfterSeconds: null });

    result = lookup();
    respond({ retryAfterSeconds: 999999 }, { status: 429, statusText: 'Too Many Requests' });
    expect(result.error).toMatchObject({ kind: 'rate-limited', retryAfterSeconds: null });

    result = lookup();
    respond(null, {
      status: 429,
      statusText: 'Too Many Requests',
      headers: { 'Retry-After': '86400' },
    });
    expect(result.error).toMatchObject({ kind: 'rate-limited', retryAfterSeconds: 86400 });
  });
});

describe('PublicTenantService.getTenantsByEmail, non-JSON 2xx (FE-209)', () => {
  it('an HTML 200 (parse failure, status < 400) is unavailable, not an empty list', () => {
    const post = vi.fn(() =>
      throwError(
        () =>
          new HttpErrorResponse({
            status: 200,
            statusText: 'OK',
            url: '/api/public/tenants-by-email',
            error: { error: new SyntaxError('Unexpected token <'), text: '<html></html>' },
          }),
      ),
    );
    TestBed.configureTestingModule({
      providers: [
        { provide: HttpClient, useValue: { post } },
        { provide: NotificationService, useValue: { warning: vi.fn(), error: vi.fn() } },
        { provide: TranslocoService, useValue: { translate: (key: string) => key } },
      ],
    });
    const result: { value?: unknown; error?: unknown } = {};
    TestBed.inject(PublicTenantService)
      .getTenantsByEmail('agent@example.com')
      .subscribe({ next: (v) => (result.value = v), error: (e) => (result.error = e) });
    expect(result.error).toMatchObject({ kind: 'unavailable' });
    expect(result.value).toBeUndefined();
  });
});
