import { TestBed } from '@angular/core/testing';
import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Router, provideRouter } from '@angular/router';
import { TranslocoService } from '@jsverse/transloco';
import { describe, expect, it, vi, beforeEach, afterEach } from 'vitest';
import { NotificationService } from '../services/notification.service';
import { TokenService } from '../services/token.service';
import { authInterceptor } from './auth.interceptor';
import { errorHandlerInterceptor } from './error-handler.interceptor';

function jwt(): string {
  const exp = Math.floor(Date.now() / 1000) + 900;
  return `h.${btoa(JSON.stringify({ exp, role: 'AGENT', user_id: 'u', tenant_id: 't' })).replace(/=+$/, '')}.s`;
}

// application/problem+json body as the backend sends it for a pending session.
const mfaRequired = {
  type: 'about:blank',
  title: 'Forbidden',
  status: 403,
  code: 'MFA_REQUIRED',
};

describe('403 MFA_REQUIRED / PASSWORD_CHANGE_REQUIRED (FE-200)', () => {
  const warning = vi.fn();
  const error = vi.fn();
  let http: HttpClient;
  let mock: HttpTestingController;
  let tokens: TokenService;

  beforeEach(() => {
    sessionStorage.clear();
    warning.mockReset();
    error.mockReset();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([authInterceptor, errorHandlerInterceptor])),
        provideHttpClientTesting(),
        provideRouter([{ path: '**', children: [] }]),
        { provide: TranslocoService, useValue: { translate: (k: string) => k } },
        { provide: NotificationService, useValue: { warning, error } },
      ],
    });
    http = TestBed.inject(HttpClient);
    mock = TestBed.inject(HttpTestingController);
    tokens = TestBed.inject(TokenService);
    vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    tokens.setAccessToken(jwt());
    tokens.setRefreshToken('r');
  });

  afterEach(() => sessionStorage.clear());

  it.each(['MFA_REQUIRED', 'PASSWORD_CHANGE_REQUIRED'])(
    'three parallel requests refused with %s end the session once, with one notice and no toast',
    (code) => {
      for (const url of ['/api/a', '/api/b', '/api/c']) http.get(url).subscribe();
      for (const url of ['/api/a', '/api/b', '/api/c']) {
        mock
          .expectOne(url)
          .flush({ ...mfaRequired, code }, { status: 403, statusText: 'Forbidden' });
      }

      expect(warning).toHaveBeenCalledTimes(1);
      expect(warning).toHaveBeenCalledWith('auth.sessionIncomplete');
      expect(error).not.toHaveBeenCalled();
      expect(tokens.getAccessToken()).toBeNull();
      // no token refresh was attempted
      mock.expectOne('/api/auth/logout').flush(null);
      mock.verify();
    },
  );

  it('an ordinary 403 still shows the forbidden toast and keeps the session', () => {
    http.get('/api/a').subscribe({ error: () => undefined });
    mock.expectOne('/api/a').flush({ code: 'OTHER' }, { status: 403, statusText: 'Forbidden' });

    expect(error).toHaveBeenCalledWith('common.errorForbidden');
    expect(warning).not.toHaveBeenCalled();
    expect(tokens.getAccessToken()).not.toBeNull();
  });

  it('a 401 whose refresh returns a pending session is abandoned: no raw error, one notice', async () => {
    const onError = vi.fn();
    const onComplete = vi.fn();
    http.get('/api/a').subscribe({ error: onError, complete: onComplete });
    mock.expectOne('/api/a').flush({}, { status: 401, statusText: 'Unauthorized' });
    mock.expectOne('/api/auth/refresh').flush({
      accessToken: jwt(),
      refreshToken: 'p',
      tokenType: 'Bearer',
      expiresIn: 900,
      mfaRequired: true,
    });
    mock.expectOne('/api/auth/logout').flush(null);

    expect(onError).not.toHaveBeenCalled();
    expect(onComplete).toHaveBeenCalled();
    expect(warning).toHaveBeenCalledTimes(1);
  });

  it('a 401 from change-password (wrong current password) reaches the caller: no refresh, no logout', () => {
    const onError = vi.fn();
    http.post('/api/auth/change-password', {}).subscribe({ error: onError });
    mock
      .expectOne('/api/auth/change-password')
      .flush({}, { status: 401, statusText: 'Unauthorized' });

    expect(onError).toHaveBeenCalledWith(expect.objectContaining({ status: 401 }));
    expect(warning).not.toHaveBeenCalled();
    expect(tokens.getAccessToken()).not.toBeNull();
    mock.verify(); // no /auth/refresh, no /auth/logout
  });
});
