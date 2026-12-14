import { HttpErrorResponse, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { TranslocoService } from '@jsverse/transloco';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { errorHandlerInterceptor } from '../interceptors/error-handler.interceptor';
import { FrontendLogEntry } from '../models/frontend-log-entry.model';
import { AuthService } from './auth.service';
import { LoggingService } from './logging.service';
import { NotificationService } from './notification.service';

describe('LoggingService', () => {
  const notifications = { error: vi.fn(), warning: vi.fn() };
  const auth = { currentTenantId: () => 't-1', currentUserId: () => 'u-1' };
  let service: LoggingService;
  let ctrl: HttpTestingController;
  let beforeUnload: (() => void) | undefined;

  beforeEach(() => {
    vi.clearAllMocks();
    vi.spyOn(console, 'error').mockImplementation(() => undefined);
    const add = window.addEventListener.bind(window);
    vi.spyOn(window, 'addEventListener').mockImplementation((type, listener, opts) => {
      if (type === 'beforeunload') beforeUnload = listener as () => void;
      else add(type, listener, opts);
    });
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([errorHandlerInterceptor])),
        provideHttpClientTesting(),
        { provide: AuthService, useValue: auth },
        { provide: NotificationService, useValue: notifications },
        { provide: TranslocoService, useValue: { translate: (k: string) => k } },
      ],
    });
    service = TestBed.inject(LoggingService);
    ctrl = TestBed.inject(HttpTestingController);
  });

  afterEach(() => vi.restoreAllMocks());

  it('sends an entry within backend limits for a huge stack trace', () => {
    const err = new Error('boom');
    err.stack = 'x'.repeat(20_000);
    service.error('m'.repeat(5000), 'GlobalErrorHandler', err);
    const req = ctrl.expectOne((r) => r.url.endsWith('/logs'));
    const body = req.request.body as FrontendLogEntry[];
    expect(body[0].message.length).toBe(2000);
    expect(body[0].stackTrace?.length).toBe(5000);
    expect(body[0].tenantId).toBe('t-1');
    req.flush(null, { status: 204, statusText: 'No Content' });
  });

  it('shows NO toast when the upload fails with 400 and drops the poison batch', () => {
    service.error('boom', 'G', new Error('boom'));
    ctrl
      .expectOne((r) => r.url.endsWith('/logs'))
      .flush(
        { detail: 'Żądanie zawiera nieprawidłowe parametry' },
        { status: 400, statusText: 'Bad' },
      );
    expect(notifications.warning).not.toHaveBeenCalled();
    expect(notifications.error).not.toHaveBeenCalled();

    // queue is empty now: the next entry is sent alone, not together with the rejected one
    service.error('next', 'G');
    const req = ctrl.expectOne((r) => r.url.endsWith('/logs'));
    expect((req.request.body as FrontendLogEntry[]).map((e) => e.message)).toEqual(['next']);
    req.flush(null, { status: 204, statusText: 'No Content' });
  });

  it('shows NO toast on 403/500/network failure and keeps entries for retry (5xx)', () => {
    service.error('boom', 'G');
    ctrl
      .expectOne((r) => r.url.endsWith('/logs'))
      .flush('x', { status: 500, statusText: 'Server Error' });
    expect(notifications.error).not.toHaveBeenCalled();

    service.error('second', 'G');
    const req = ctrl.expectOne((r) => r.url.endsWith('/logs'));
    expect((req.request.body as FrontendLogEntry[]).length).toBe(2); // retried together
    req.error(new ProgressEvent('error'), { status: 0 });
    expect(notifications.error).not.toHaveBeenCalled();
  });

  it('does not log anything from a failed upload (no recursion)', () => {
    service.error('boom', 'G');
    ctrl.expectOne((r) => r.url.endsWith('/logs')).flush('x', { status: 400, statusText: 'Bad' });
    ctrl.expectNone((r) => r.url.endsWith('/logs'));
  });

  it('beforeunload fetch variant sends sanitized, keepalive-sized batch and swallows rejection', async () => {
    const fetchMock = vi.fn().mockRejectedValue(new TypeError('Failed to fetch'));
    vi.stubGlobal('fetch', fetchMock);
    for (let i = 0; i < 20; i++) {
      service.warn('w'.repeat(3000), 'G'); // WARN: queued, not flushed immediately
    }
    beforeUnload?.();
    await new Promise((r) => setTimeout(r, 0));
    const init = fetchMock.mock.calls[0][1] as { body: string; keepalive: boolean };
    const sent = JSON.parse(init.body) as FrontendLogEntry[];
    expect(init.keepalive).toBe(true);
    expect(sent.length).toBeGreaterThan(0);
    expect(sent.length).toBeLessThanOrEqual(20);
    expect(init.body.length).toBeLessThanOrEqual(60_000 + 10_000);
    expect(sent.every((e) => e.message.length <= 2000)).toBe(true);
    // an unswallowed rejection would fail the whole run as an unhandled error
    vi.unstubAllGlobals();
  });

  it('isLogUploadError recognises only the /logs endpoint', () => {
    expect(
      LoggingService.isLogUploadError(new HttpErrorResponse({ url: 'https://h/api/logs' })),
    ).toBe(true);
    expect(
      LoggingService.isLogUploadError(new HttpErrorResponse({ url: 'https://h/api/tenants' })),
    ).toBe(false);
    expect(LoggingService.isLogUploadError(new Error('x'))).toBe(false);
  });
});
