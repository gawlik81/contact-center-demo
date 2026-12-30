import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { NavigationEnd, Router, provideRouter } from '@angular/router';
import { TranslocoService } from '@jsverse/transloco';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { routes } from '../../app.routes';
import { environment } from '../../../environments/environment';
import { UserRole } from '../models/jwt-payload.model';
import {
  AuthService,
  REFRESH_MAX_RETRIES,
  REFRESH_RETRY_BASE_DELAY_MS,
} from '../services/auth.service';
import { NotificationService } from '../services/notification.service';
import { TokenService } from '../services/token.service';

const REFRESH_URL = `${environment.apiUrl}/auth/refresh`;

function jwt(role?: UserRole): string {
  const exp = Math.floor(Date.now() / 1000) + 900;
  const payload = btoa(JSON.stringify({ exp, role, user_id: 'u', tenant_id: 't' }));
  return `h.${payload.replace(/=+$/, '')}.s`;
}

/**
 * FE-222: route guards against the real route table. No router-outlet is rendered, so no page
 * component is created; only the guards and the lazy route loading run.
 */
// The first case pays for the first lazy route import, which can be slow on a loaded machine: the
// test timeout must stay above the pendingRefresh() wait.
describe('route guards during session restore (FE-222)', { timeout: 20_000 }, () => {
  const notifications = { warning: vi.fn() };
  let router: Router;
  let http: HttpTestingController;
  let tokens: TokenService;
  /** Completed navigations, to catch a second (duplicate) redirect. */
  let visited: string[];

  beforeEach(() => {
    vi.clearAllMocks();
    sessionStorage.clear();
    TestBed.configureTestingModule({
      providers: [
        provideRouter(routes),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: NotificationService, useValue: notifications },
        { provide: TranslocoService, useValue: { translate: (key: string) => key } },
      ],
    });
    router = TestBed.inject(Router);
    http = TestBed.inject(HttpTestingController);
    tokens = TestBed.inject(TokenService);
    visited = [];
    router.events.subscribe((event) => {
      if (event instanceof NavigationEnd) visited.push(event.urlAfterRedirects);
    });
  });

  afterEach(() => {
    vi.useRealTimers();
    http.verify();
    sessionStorage.clear();
  });

  /** Lazy routes load before the guards run, so the refresh request appears asynchronously. */
  function pendingRefresh(): Promise<TestRequest> {
    return vi.waitFor(() => http.expectOne(REFRESH_URL), { timeout: 10_000 });
  }

  /** Hard reload: only the refresh token survives, and the refresh answers after the guards ran. */
  async function reload(url: string, role?: UserRole): Promise<void> {
    tokens.setRefreshToken('r-1');
    const navigation = router.navigateByUrl(url);
    const request = await pendingRefresh();
    // Still waiting: no guard may have decided the navigation yet.
    await new Promise((resolve) => setTimeout(resolve));
    expect(router.url).toBe('/');
    request.flush({ accessToken: jwt(role), refreshToken: 'r-2' });
    await navigation;
  }

  it.each<[UserRole, string]>([
    ['AGENT', '/agent/desktop'],
    ['AGENT', '/agent/customers'],
    ['SUPERVISOR', '/supervisor/queues'],
    ['ADMIN', '/supervisor/settings/mobile-app'],
    ['SUPER_ADMIN', '/admin/users'],
  ])('a reload keeps the %s on %s after a delayed refresh', async (role, url) => {
    await reload(url, role);
    expect(router.url).toBe(url);
  });

  it.each<[UserRole, string]>([
    ['AGENT', '/admin/users'],
    ['SUPERVISOR', '/agent/desktop'],
    ['SUPERVISOR', '/supervisor/settings/mobile-app'],
  ])('a reload sends the %s from %s to /forbidden', async (role, url) => {
    await reload(url, role);
    expect(router.url).toBe('/forbidden');
  });

  it.each<[UserRole, string]>([
    ['AGENT', '/agent'],
    ['SUPERVISOR', '/supervisor'],
    ['ADMIN', '/supervisor'],
    ['SUPER_ADMIN', '/admin'],
  ])('a reload on / restores the session and sends the %s to %s', async (role, home) => {
    await reload('/', role);
    expect(router.url.startsWith(`${home}/`)).toBe(true);
    expect(visited).toEqual([router.url]);
  });

  it('a restored session with no role goes from / to /forbidden in one navigation', async () => {
    await reload('/');
    expect(router.url).toBe('/forbidden');
    expect(visited).toEqual(['/forbidden']);
  });

  it('an active session goes from / straight to the role home, with no refresh call', async () => {
    TestBed.inject(AuthService).processLoginResponse({
      accessToken: jwt('AGENT'),
      refreshToken: 'r-1',
    });

    await router.navigateByUrl('/');

    http.expectNone(REFRESH_URL);
    expect(visited).toEqual(['/agent/desktop']);
  });

  it('a reload on an unknown URL restores the session and opens the role home', async () => {
    await reload('/no/such/page', 'AGENT');
    expect(router.url).toBe('/agent/desktop');
    expect(visited).toEqual(['/agent/desktop']);
  });

  it.each([
    [401, '/agent/desktop'],
    [403, '/agent/desktop'],
    [401, '/'],
    [401, '/no/such/page'],
  ])('a refresh refused with %i on %s leads to login', async (status, url) => {
    tokens.setRefreshToken('r-1');
    const navigation = router.navigateByUrl(url);
    (await pendingRefresh()).flush({}, { status, statusText: 'x' });
    await navigation;
    await vi.waitFor(() => expect(router.url).toBe('/auth/login'));
    expect(tokens.getRefreshToken()).toBeNull();
    expect(notifications.warning).toHaveBeenCalledTimes(1);
    expect(visited).toEqual(['/auth/login']);
  });

  it.each([
    [0, '/agent/desktop'],
    [503, '/agent/desktop'],
    [0, '/'],
    [503, '/'],
  ])('a refresh failing with %i on %s opens login without logging out', async (status, url) => {
    // Skips the retry backoff of AuthService.refresh().
    vi.useFakeTimers();
    tokens.setRefreshToken('r-1');
    const navigation = router.navigateByUrl(url);
    for (let attempt = 0; attempt <= REFRESH_MAX_RETRIES; attempt++) {
      const request = await pendingRefresh();
      if (status === 0) request.error(new ProgressEvent('error'));
      else request.flush({}, { status, statusText: 'x' });
      // Longest possible backoff before the next attempt (base * 2^attempt, plus 100% jitter).
      if (attempt < REFRESH_MAX_RETRIES) {
        await vi.advanceTimersByTimeAsync(REFRESH_RETRY_BASE_DELAY_MS * 2 ** (attempt + 1));
      }
    }
    await navigation;

    expect(router.url).toBe('/auth/login');
    expect(tokens.getRefreshToken()).toBe('r-1');
    expect(notifications.warning).not.toHaveBeenCalled();
    expect(visited).toEqual(['/auth/login']);
  });

  it.each(['/supervisor/queues', '/', '/no/such/page'])(
    'without any token %s leads to login, with no refresh call',
    async (url) => {
      await router.navigateByUrl(url);
      expect(router.url).toBe('/auth/login');
    },
  );

  it('in-app navigation with a known role needs no refresh', async () => {
    TestBed.inject(AuthService).processLoginResponse({
      accessToken: jwt('SUPERVISOR'),
      refreshToken: 'r-1',
    });

    await router.navigateByUrl('/supervisor/dashboard');
    expect(router.url).toBe('/supervisor/dashboard');
    // Child routes are guarded by roleGuard alone.
    await router.navigateByUrl('/supervisor/campaigns');
    expect(router.url).toBe('/supervisor/campaigns');
    await router.navigateByUrl('/supervisor/settings/plugins');
    expect(router.url).toBe('/forbidden');
  });
});
