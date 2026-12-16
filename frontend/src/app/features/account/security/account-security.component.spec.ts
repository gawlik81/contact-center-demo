import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { Router } from '@angular/router';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { of, throwError } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { AccountSecurityComponent, groupSecret } from './account-security.component';
import { AuthService } from '../../../core/services/auth.service';
import { MfaService } from '../../../core/services/mfa.service';
import { NotificationService } from '../../../core/services/notification.service';

// Response shape exactly as the backend sends it (MfaSetupResponse).
const SETUP = {
  secret: 'JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP',
  qrCodeUri: 'data:image/png;base64,AAAA',
};

describe('AccountSecurityComponent (FE-204)', () => {
  let fixture: ComponentFixture<AccountSecurityComponent>;
  let component: AccountSecurityComponent;
  let mfa: {
    getMyMfaEnabled: ReturnType<typeof vi.fn>;
    setup: ReturnType<typeof vi.fn>;
  };
  let auth: {
    completeMfaSetup: ReturnType<typeof vi.fn>;
    endIncompleteSession: ReturnType<typeof vi.fn>;
  };
  let navigate: ReturnType<typeof vi.fn>;
  let success: ReturnType<typeof vi.fn>;
  let setItem: ReturnType<typeof vi.spyOn>;

  function el(): HTMLElement {
    return fixture.nativeElement;
  }

  async function create(enabled: boolean): Promise<void> {
    mfa.getMyMfaEnabled.mockReturnValue(of(enabled));
    fixture = TestBed.createComponent(AccountSecurityComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function startSetup(): Promise<void> {
    mfa.setup.mockReturnValue(of(SETUP));
    component.startSetup();
    fixture.detectChanges();
    await fixture.whenStable();
  }

  function typeCode(value: string): void {
    const input = el().querySelector<HTMLInputElement>('#mfa-setup-code')!;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  function httpError(status: number, headers?: Record<string, string>): HttpErrorResponse {
    return new HttpErrorResponse({ status, headers: new HttpHeaders(headers) });
  }

  beforeEach(() => {
    mfa = { getMyMfaEnabled: vi.fn(), setup: vi.fn() };
    auth = { completeMfaSetup: vi.fn(), endIncompleteSession: vi.fn() };
    navigate = vi.fn().mockResolvedValue(true);
    success = vi.fn();
    setItem = vi.spyOn(Storage.prototype, 'setItem');
    TestBed.configureTestingModule({
      imports: [
        AccountSecurityComponent,
        TranslocoTestingModule.forRoot({
          langs: { pl: {} },
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [
        { provide: MfaService, useValue: mfa },
        { provide: AuthService, useValue: auth },
        { provide: Router, useValue: { navigate } },
        { provide: NotificationService, useValue: { success } },
      ],
    });
  });

  afterEach(() => {
    setItem.mockRestore();
  });

  it('shows the enabled state and no enable button when MFA is on', async () => {
    await create(true);
    expect(component.view()).toBe('enabled');
    expect(el().textContent).toContain('account.security.statusOn');
    expect(el().textContent).toContain('account.security.disableInfo');
    expect(el().querySelector('button.btn-primary')).toBeNull();
  });

  it('shows the enable button when MFA is off', async () => {
    await create(false);
    expect(component.view()).toBe('disabled');
    expect(el().querySelector('button.btn-primary')).not.toBeNull();
  });

  it('offers a retry when the state cannot be read', async () => {
    mfa.getMyMfaEnabled.mockReturnValue(throwError(() => httpError(500)));
    fixture = TestBed.createComponent(AccountSecurityComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
    expect(component.view()).toBe('loadError');
    expect(el().querySelector('[role="alert"]')).not.toBeNull();
    mfa.getMyMfaEnabled.mockReturnValue(of(false));
    component.loadState();
    expect(component.view()).toBe('disabled');
  });

  it('setup shows the QR with alt text, the grouped secret and a one-time-code input', async () => {
    await create(false);
    await startSetup();
    fixture.detectChanges();
    expect(component.view()).toBe('setup');
    const img = el().querySelector<HTMLImageElement>('img.setup__qr')!;
    expect(img.getAttribute('src')).toBe(SETUP.qrCodeUri);
    expect(img.getAttribute('alt')).toBe('account.security.qrAlt');
    expect(el().querySelector('code.setup__secret')!.textContent).toContain('JBSW Y3DP');
    const input = el().querySelector<HTMLInputElement>('#mfa-setup-code')!;
    expect(input.getAttribute('autocomplete')).toBe('one-time-code');
    expect(input.getAttribute('inputmode')).toBe('numeric');
  });

  it('activates MFA: sends the digits, clears the secret and shows the enabled state', async () => {
    await create(false);
    await startSetup();
    fixture.detectChanges();
    auth.completeMfaSetup.mockReturnValue(of('authenticated'));
    typeCode('123 456');
    component.submitCode();
    fixture.detectChanges();
    expect(auth.completeMfaSetup).toHaveBeenCalledWith('123456');
    expect(component.view()).toBe('enabled');
    expect(component.setup()).toBeNull();
    expect(el().innerHTML).not.toContain(SETUP.secret.slice(0, 8));
    expect(success).toHaveBeenCalled();
  });

  it('goes to the password change when the new token is pending one', async () => {
    await create(false);
    await startSetup();
    auth.completeMfaSetup.mockReturnValue(of('passwordChange'));
    typeCode('123456');
    component.submitCode();
    expect(navigate).toHaveBeenCalledWith(['/auth/change-password']);
    expect(component.setup()).toBeNull();
  });

  it('409 on setup shows the enabled state, not an error', async () => {
    await create(false);
    mfa.setup.mockReturnValue(throwError(() => httpError(409)));
    component.startSetup();
    fixture.detectChanges();
    expect(component.view()).toBe('enabled');
    expect(component.errorMessage()).toBeNull();
    expect(component.infoMessage()).toBe('account.security.alreadyEnabled');
  });

  it('a wrong code (401) keeps the user in the setup and does not log out', async () => {
    await create(false);
    await startSetup();
    auth.completeMfaSetup.mockReturnValue(throwError(() => httpError(401)));
    typeCode('000000');
    component.submitCode();
    fixture.detectChanges();
    expect(component.view()).toBe('setup');
    expect(component.errorMessage()).toBe('auth.errors.invalidMfaCode');
    expect(component.setup()).not.toBeNull();
    expect(el().querySelector('#mfa-setup-error[role="alert"]')).not.toBeNull();
  });

  it('429 with Retry-After names the wait in minutes', async () => {
    await create(false);
    await startSetup();
    auth.completeMfaSetup.mockReturnValue(
      throwError(() => httpError(429, { 'Retry-After': '120' })),
    );
    typeCode('000000');
    component.submitCode();
    expect(component.errorMessage()).toBe('auth.errors.mfaTooManyAttemptsWait');
  });

  it('429 without Retry-After uses the generic message', async () => {
    await create(false);
    await startSetup();
    auth.completeMfaSetup.mockReturnValue(throwError(() => httpError(429)));
    typeCode('000000');
    component.submitCode();
    expect(component.errorMessage()).toBe('auth.errors.mfaTooManyAttempts');
  });

  it('shows the format error and aria-invalid after typing a short code and submitting', async () => {
    await create(false);
    await startSetup();
    fixture.detectChanges();
    typeCode('12');
    component.submitCode();
    fixture.detectChanges();
    const input = el().querySelector<HTMLInputElement>('#mfa-setup-code')!;
    expect(input.getAttribute('aria-invalid')).toBe('true');
    expect(input.getAttribute('aria-describedby')).toBe('mfa-setup-code-error');
    expect(el().querySelector('#mfa-setup-code-error')?.textContent).toContain(
      'auth.validation.mfaCodeInvalid',
    );
  });

  it('shows the required error after submitting an empty code', async () => {
    await create(false);
    await startSetup();
    fixture.detectChanges();
    component.submitCode();
    fixture.detectChanges();
    expect(el().querySelector('#mfa-setup-code-error')?.textContent).toContain(
      'auth.validation.mfaCodeRequired',
    );
  });

  it('an invalid format is rejected locally without a request', async () => {
    await create(false);
    await startSetup();
    typeCode('12');
    component.submitCode();
    expect(auth.completeMfaSetup).not.toHaveBeenCalled();
  });

  it('cancel drops the secret and returns to the disabled state', async () => {
    await create(false);
    await startSetup();
    component.cancelSetup();
    fixture.detectChanges();
    expect(component.setup()).toBeNull();
    expect(component.view()).toBe('disabled');
  });

  it('leaving the page clears the secret', async () => {
    await create(false);
    await startSetup();
    expect(component.setup()).not.toBeNull();
    fixture.destroy();
    expect(component.setup()).toBeNull();
  });

  it('never writes the secret or the QR to any storage', async () => {
    await create(false);
    await startSetup();
    auth.completeMfaSetup.mockReturnValue(of('authenticated'));
    typeCode('123456');
    component.submitCode();
    const written = setItem.mock.calls.map((c: unknown[]) => String(c[1])).join('|');
    expect(written).not.toContain(SETUP.secret);
    expect(written).not.toContain(SETUP.qrCodeUri);
    expect(JSON.stringify(sessionStorage)).not.toContain(SETUP.secret);
    expect(JSON.stringify(localStorage)).not.toContain(SETUP.secret);
  });

  it('copies the raw secret and announces the result', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
    await create(false);
    await startSetup();
    await component.copySecret();
    expect(writeText).toHaveBeenCalledWith(SETUP.secret);
    expect(component.copyStatus()).toBe('account.security.copied');
  });

  it('reports a failed copy', async () => {
    Object.defineProperty(navigator, 'clipboard', {
      value: { writeText: vi.fn().mockRejectedValue(new Error('denied')) },
      configurable: true,
    });
    await create(false);
    await startSetup();
    await component.copySecret();
    expect(component.copyStatus()).toBe('account.security.copyFailed');
  });

  it('groupSecret splits into groups of four', () => {
    expect(groupSecret('ABCDEFGHIJ')).toBe('ABCD EFGH IJ');
  });
});
