import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideHttpClient } from '@angular/common/http';
import { describe, expect, it, beforeEach, afterEach } from 'vitest';

import { MfaService, canResetMfa, classifyMfaResetFailure } from './mfa.service';

describe('MfaService (FE-204 / FE-205)', () => {
  let service: MfaService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(MfaService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('reads mfaEnabled from GET /users/me', () => {
    let result: boolean | undefined;
    service.getMyMfaEnabled().subscribe((v) => (result = v));
    http.expectOne('/api/users/me').flush({ id: 'u', mfaEnabled: true });
    expect(result).toBe(true);
  });

  it('setup GETs /auth/mfa/setup', () => {
    let secret: string | undefined;
    service.setup().subscribe((r) => (secret = r.secret));
    const req = http.expectOne('/api/auth/mfa/setup');
    expect(req.request.method).toBe('GET');
    req.flush({ secret: 'S', qrCodeUri: 'data:image/png;base64,AA' });
    expect(secret).toBe('S');
  });

  it('reset POSTs /auth/mfa/reset/{id} and completes on 204', () => {
    let done = false;
    service.resetUserMfa('u-1').subscribe({ complete: () => (done = true) });
    const req = http.expectOne('/api/auth/mfa/reset/u-1');
    expect(req.request.method).toBe('POST');
    req.flush(null, { status: 204, statusText: 'No Content' });
    expect(done).toBe(true);
  });

  it('classifies reset failures', () => {
    const err = (status: number, code?: string) =>
      new HttpErrorResponse({ status, error: code ? { code } : null });
    expect(classifyMfaResetFailure(err(409, 'MFA_NOT_ENABLED'))).toBe('notEnabled');
    expect(classifyMfaResetFailure(err(409, 'MFA_RESET_SELF'))).toBe('self');
    expect(classifyMfaResetFailure(err(409))).toBe('error');
    expect(classifyMfaResetFailure(err(403))).toBe('forbidden');
    expect(classifyMfaResetFailure(err(404))).toBe('notFound');
    expect(classifyMfaResetFailure(err(422))).toBe('notFound');
    expect(classifyMfaResetFailure(err(500))).toBe('error');
    expect(classifyMfaResetFailure(new Error('x'))).toBe('error');
  });

  describe('canResetMfa', () => {
    const target = (over: Partial<{ id: string; role: string; mfaEnabled: boolean }> = {}) => ({
      id: 'other',
      role: 'AGENT',
      mfaEnabled: true,
      ...over,
    });

    it('requires MFA on the target', () => {
      expect(canResetMfa(target({ mfaEnabled: false }), 'me', 'ADMIN')).toBe(false);
      expect(canResetMfa(target(), 'me', 'ADMIN')).toBe(true);
    });

    it('never for the own account', () => {
      expect(canResetMfa(target({ id: 'me' }), 'me', 'SUPER_ADMIN')).toBe(false);
    });

    it('ADMIN does not reset a SUPER_ADMIN, SUPER_ADMIN does', () => {
      expect(canResetMfa(target({ role: 'SUPER_ADMIN' }), 'me', 'ADMIN')).toBe(false);
      expect(canResetMfa(target({ role: 'SUPER_ADMIN' }), 'me', 'SUPER_ADMIN')).toBe(true);
    });

    it('SUPERVISOR and AGENT never see it', () => {
      expect(canResetMfa(target(), 'me', 'SUPERVISOR')).toBe(false);
      expect(canResetMfa(target(), 'me', 'AGENT')).toBe(false);
      expect(canResetMfa(target(), 'me', null)).toBe(false);
    });
  });
});
