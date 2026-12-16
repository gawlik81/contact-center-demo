import { TestBed } from '@angular/core/testing';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideHttpClient } from '@angular/common/http';
import { Router, provideRouter } from '@angular/router';
import { TranslocoService } from '@jsverse/transloco';
import { firstValueFrom } from 'rxjs';
import { describe, expect, it, beforeEach, afterEach, vi } from 'vitest';

import {
  AuthService,
  IncompleteSessionError,
  NoPendingMfaError,
  SessionEndedError,
} from './auth.service';
import { NotificationService } from './notification.service';
import { TokenService } from './token.service';

function jwt(extra: object = {}): string {
  const exp = Math.floor(Date.now() / 1000) + 900;
  const payload = btoa(
    JSON.stringify({ exp, role: 'SUPERVISOR', user_id: 'u', tenant_id: 't', ...extra }),
  );
  return `h.${payload.replace(/=+$/, '')}.s`;
}

// Response shapes exactly as the backend sends them (LoginResponse, MFA contract).
const PENDING_LOGIN = {
  accessToken: jwt({ mfaVerified: false }),
  refreshToken: 'refresh-pending',
  tokenType: 'Bearer',
  expiresIn: 900,
  mfaRequired: true,
};

describe('AuthService: MFA enforcement (FE-200)', () => {
  let service: AuthService;
  let http: HttpTestingController;
  let tokens: TokenService;
  let router: Router;
  const warning = vi.fn();

  beforeEach(() => {
    sessionStorage.clear();
    warning.mockReset();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([{ path: '**', children: [] }]),
        { provide: TranslocoService, useValue: { translate: (k: string) => k } },
        { provide: NotificationService, useValue: { warning, error: vi.fn() } },
      ],
    });
    service = TestBed.inject(AuthService);
    http = TestBed.inject(HttpTestingController);
    tokens = TestBed.inject(TokenService);
    router = TestBed.inject(Router);
    vi.spyOn(router, 'navigate').mockResolvedValue(true);
  });

  afterEach(() => {
    http.verify();
    sessionStorage.clear();
  });

  it('login response with mfaRequired=true does not store tokens or authenticate', () => {
    // Fails on the old code, which read requiresMfa and stored the tokens of this response.
    expect(service.processLoginResponse(PENDING_LOGIN)).toBe('mfa');

    expect(tokens.getAccessToken()).toBeNull();
    expect(tokens.getRefreshToken()).toBeNull();
    expect(sessionStorage.length).toBe(0);
    expect(service.isAuthenticated()).toBe(false);
    expect(service.mfaPending()).toBe(true);
  });

  it('verifyMfa sends the pending token as Bearer with body {code} and stores the result', async () => {
    service.processLoginResponse(PENDING_LOGIN);
    const final = jwt({ mfaVerified: true });

    const result = firstValueFrom(service.verifyMfa('123456'));
    const req = http.expectOne('/api/auth/mfa/verify');
    expect(req.request.headers.get('Authorization')).toBe(`Bearer ${PENDING_LOGIN.accessToken}`);
    expect(req.request.body).toEqual({ code: '123456' });
    req.flush({ accessToken: final, tokenType: 'Bearer' });

    await result;
    expect(tokens.getAccessToken()).toBe(final);
    expect(tokens.getRefreshToken()).toBe('refresh-pending');
    expect(service.isAuthenticated()).toBe(true);
    expect(service.mfaPending()).toBe(false);
  });

  it('verify returning passwordResetRequired is not a session: password change step, nothing stored', async () => {
    service.processLoginResponse(PENDING_LOGIN);
    const pendingPwd = jwt({ pending: 'PASSWORD_CHANGE' });

    const result = firstValueFrom(service.verifyMfa('123456'));
    http
      .expectOne('/api/auth/mfa/verify')
      .flush({ accessToken: pendingPwd, tokenType: 'Bearer', passwordResetRequired: true });

    await expect(result).resolves.toBe('passwordChange');
    // same state as a login with passwordResetRequired: access token only, no refresh token
    expect(tokens.getAccessToken()).toBe(pendingPwd);
    expect(tokens.getRefreshToken()).toBe('');
    expect(service.mfaPending()).toBe(false);
  });

  it('isPendingMfaExpired reflects the exp of the pending token', () => {
    expect(service.isPendingMfaExpired()).toBe(false); // nothing pending
    service.processLoginResponse(PENDING_LOGIN);
    expect(service.isPendingMfaExpired()).toBe(false);
    service.discardPendingMfa();
    http.expectOne('/api/auth/logout').flush(null);

    service.processLoginResponse({ ...PENDING_LOGIN, accessToken: jwt({ exp: 1 }) });
    expect(service.isPendingMfaExpired()).toBe(true);
    service.discardPendingMfa();
    http.expectOne('/api/auth/logout').flush(null);
  });

  it('a wrong code (401) keeps the pending login and stores nothing', async () => {
    service.processLoginResponse(PENDING_LOGIN);

    const result = firstValueFrom(service.verifyMfa('000000'));
    http.expectOne('/api/auth/mfa/verify').flush({}, { status: 401, statusText: 'Unauthorized' });

    await expect(result).rejects.toMatchObject({ status: 401 });
    expect(service.mfaPending()).toBe(true);
    expect(service.isAuthenticated()).toBe(false);
    expect(tokens.getAccessToken()).toBeNull();
  });

  it('verifyMfa without a pending login fails without any request', async () => {
    await expect(firstValueFrom(service.verifyMfa('123456'))).rejects.toBeInstanceOf(
      NoPendingMfaError,
    );
  });

  it('discardPendingMfa drops the tokens and revokes them with the pending Bearer', () => {
    service.processLoginResponse(PENDING_LOGIN);

    service.discardPendingMfa();

    const req = http.expectOne('/api/auth/logout');
    expect(req.request.headers.get('Authorization')).toBe(`Bearer ${PENDING_LOGIN.accessToken}`);
    expect(req.request.body).toEqual({ refreshToken: 'refresh-pending' });
    req.flush(null);
    expect(service.mfaPending()).toBe(false);
  });

  it('change-password answering mfaRequired stores nothing and keeps the pending login', async () => {
    // Forced password change in progress: access token in memory, as today.
    service.processLoginResponse({
      accessToken: jwt(),
      refreshToken: 'x',
      passwordResetRequired: true,
    });
    expect(service.isAuthenticated()).toBe(true);

    const result = firstValueFrom(service.changePassword('old', 'NewPassw0rd!'));
    http.expectOne('/api/auth/change-password').flush(PENDING_LOGIN);
    await result;

    expect(tokens.getAccessToken()).toBeNull();
    expect(tokens.getRefreshToken()).toBeNull();
    expect(service.isAuthenticated()).toBe(false);
    expect(service.mfaPending()).toBe(true);
  });

  it('change-password without MFA stores the new tokens as before', async () => {
    const access = jwt();
    const result = firstValueFrom(service.changePassword('old', 'NewPassw0rd!'));
    http.expectOne('/api/auth/change-password').flush({
      accessToken: access,
      refreshToken: 'r-new',
      tokenType: 'Bearer',
      expiresIn: 900,
    });
    await result;

    expect(tokens.getAccessToken()).toBe(access);
    expect(tokens.getRefreshToken()).toBe('r-new');
  });

  it('a refresh answered with mfaRequired is not stored: one notice, login page', async () => {
    tokens.setAccessToken(jwt({ mfaVerified: true }));
    tokens.setRefreshToken('old-refresh');

    const result = firstValueFrom(service.refresh());
    http.expectOne('/api/auth/refresh').flush(PENDING_LOGIN);

    await expect(result).rejects.toBeInstanceOf(IncompleteSessionError);
    // the pending tokens are revoked, not kept
    const logout = http.expectOne('/api/auth/logout');
    expect(logout.request.headers.get('Authorization')).toBe(`Bearer ${PENDING_LOGIN.accessToken}`);
    logout.flush(null);

    expect(tokens.getAccessToken()).toBeNull();
    expect(tokens.getRefreshToken()).toBeNull();
    expect(service.isAuthenticated()).toBe(false);
    expect(warning).toHaveBeenCalledTimes(1);
    expect(warning).toHaveBeenCalledWith('auth.sessionIncomplete');
    expect(router.navigate).toHaveBeenCalledWith(['/auth/login']);
  });

  it('a refresh answered with passwordResetRequired ends the session the same way', async () => {
    tokens.setRefreshToken('old-refresh');

    const result = firstValueFrom(service.refresh());
    http
      .expectOne('/api/auth/refresh')
      .flush({ ...PENDING_LOGIN, mfaRequired: undefined, passwordResetRequired: true });

    await expect(result).rejects.toBeInstanceOf(IncompleteSessionError);
    http.expectOne('/api/auth/logout').flush(null);
    expect(tokens.getAccessToken()).toBeNull();
    expect(warning).toHaveBeenCalledTimes(1);
  });

  it('endIncompleteSession is idempotent: parallel 403s give one notice', () => {
    tokens.setAccessToken(jwt());
    tokens.setRefreshToken('r');

    service.endIncompleteSession();
    service.endIncompleteSession();
    service.endIncompleteSession();

    http.expectOne('/api/auth/logout').flush(null);
    expect(warning).toHaveBeenCalledTimes(1);
  });
});

describe('AuthService.completeMfaSetup (FE-204)', () => {
  let service: AuthService;
  let http: HttpTestingController;
  let tokens: TokenService;

  beforeEach(() => {
    sessionStorage.clear();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([{ path: '**', children: [] }]),
        { provide: TranslocoService, useValue: { translate: (k: string) => k } },
        { provide: NotificationService, useValue: { warning: vi.fn(), error: vi.fn() } },
      ],
    });
    service = TestBed.inject(AuthService);
    http = TestBed.inject(HttpTestingController);
    tokens = TestBed.inject(TokenService);
    tokens.setAccessToken(jwt({ mfaVerified: false }));
    tokens.setRefreshToken('refresh-1');
  });

  afterEach(() => {
    http.verify();
    sessionStorage.clear();
  });

  it('posts the code with the current token and swaps the access token, keeping the refresh', async () => {
    const before = tokens.getAccessToken();
    const fresh = jwt({ mfaVerified: true });
    const result = firstValueFrom(service.completeMfaSetup('123456'));
    const req = http.expectOne('/api/auth/mfa/verify');
    expect(req.request.body).toEqual({ code: '123456' });
    expect(req.request.headers.get('Authorization')).toBe(`Bearer ${before}`);
    req.flush({ accessToken: fresh, tokenType: 'Bearer' });
    expect(await result).toBe('authenticated');
    expect(tokens.getAccessToken()).toBe(fresh);
    expect(tokens.getRefreshToken()).toBe('refresh-1');
  });

  it('a wrong code (401) with a live session leaves the session untouched', async () => {
    const before = tokens.getAccessToken();
    const result = firstValueFrom(service.completeMfaSetup('000000'));
    http.expectOne('/api/auth/mfa/verify').flush({}, { status: 401, statusText: 'Unauthorized' });
    http.expectOne('/api/users/me').flush({ id: 'u', mfaEnabled: false });
    await expect(result).rejects.toMatchObject({ status: 401 });
    expect(tokens.getAccessToken()).toBe(before);
    expect(tokens.getRefreshToken()).toBe('refresh-1');
  });

  it('a 401 from a dead session is reported as an ended session, not a wrong code', async () => {
    const result = firstValueFrom(service.completeMfaSetup('123456'));
    http.expectOne('/api/auth/mfa/verify').flush({}, { status: 401, statusText: 'Unauthorized' });
    http.expectOne('/api/users/me').flush({}, { status: 401, statusText: 'Unauthorized' });
    await expect(result).rejects.toBeInstanceOf(SessionEndedError);
  });

  it('a token refreshed during the 401 check means the code was not judged: it is retried', async () => {
    const fresh = jwt({ mfaVerified: true });
    const activated = jwt({ mfaVerified: true, v: 2 });
    const result = firstValueFrom(service.completeMfaSetup('123456'));
    http.expectOne('/api/auth/mfa/verify').flush({}, { status: 401, statusText: 'Unauthorized' });
    // Stands in for the interceptor's silent refresh.
    tokens.setAccessToken(fresh);
    http.expectOne('/api/users/me').flush({ id: 'u' });
    const retry = http.expectOne('/api/auth/mfa/verify');
    expect(retry.request.headers.get('Authorization')).toBe(`Bearer ${fresh}`);
    retry.flush({ accessToken: activated, tokenType: 'Bearer' });
    expect(await result).toBe('authenticated');
    expect(tokens.getAccessToken()).toBe(activated);
  });

  it('refreshes first when the token is about to expire (30 s skew)', async () => {
    const almost = jwt({ exp: Math.floor(Date.now() / 1000) + 10 });
    tokens.setAccessToken(almost);
    const refreshed = jwt({ mfaVerified: false, v: 3 });
    const result = firstValueFrom(service.completeMfaSetup('123456'));
    const refresh = http.expectOne('/api/auth/refresh');
    refresh.flush({ accessToken: refreshed, refreshToken: 'refresh-2' });
    const verify = http.expectOne('/api/auth/mfa/verify');
    expect(verify.request.headers.get('Authorization')).toBe(`Bearer ${refreshed}`);
    verify.flush({ accessToken: jwt({ mfaVerified: true }), tokenType: 'Bearer' });
    await result;
  });

  it('a pending password-change token keeps the existing refresh token (nothing orphaned)', async () => {
    const pending = jwt({ passwordChangeRequired: true });
    const result = firstValueFrom(service.completeMfaSetup('123456'));
    http
      .expectOne('/api/auth/mfa/verify')
      .flush({ accessToken: pending, tokenType: 'Bearer', passwordResetRequired: true });
    expect(await result).toBe('passwordChange');
    expect(tokens.getAccessToken()).toBe(pending);
    expect(tokens.getRefreshToken()).toBe('refresh-1');
  });
});
