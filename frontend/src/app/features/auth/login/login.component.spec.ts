import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { Subject, of, throwError } from 'rxjs';
import { HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { describe, expect, it, beforeEach, vi } from 'vitest';

import { LoginComponent } from './login.component';
import { AuthService, NoPendingMfaError } from '../../../core/services/auth.service';
import { PublicTenantService, TenantLookupError } from '../services/public-tenant.service';

const pl = {
  auth: {
    login: {
      title: 'Logowanie',
      mfaTitle: 'Weryfikacja dwuetapowa',
      mfaSubtitle: 'Podaj 6-cyfrowy kod.',
      mfaCodeLabel: 'Kod weryfikacyjny',
      mfaSubmitButton: 'Zweryfikuj',
      verifying: 'Weryfikacja...',
      backToLogin: 'Wróć',
      passwordLabel: 'Hasło',
      submitButton: 'Zaloguj',
      loggingIn: '...',
      emailLabel: 'E-mail',
      nextButton: 'Dalej',
      checking: '...',
      back: 'Wstecz',
      signedInAs: 'jako {{ email }}',
      retry: 'Ponów',
    },
    validation: { mfaCodeRequired: 'Kod jest wymagany.', mfaCodeInvalid: 'Kod ma 6 cyfr.' },
    errors: {
      invalidCredentials: 'Błędne dane.',
      serverError: 'Błąd serwera.',
      invalidMfaCode: 'Nieprawidłowy kod.',
      mfaFailed: 'Weryfikacja nie powiodła się.',
      mfaTooManyAttempts: 'Zbyt wiele prób.',
      mfaTooManyAttemptsWait: 'Zbyt wiele prób. Spróbuj za {{ minutes }} min.',
      mfaSessionLost: 'Logowanie wygasło.',
      tenantLookupFailed: 'Nie udało się pobrać organizacji.',
      tenantLookupRateLimited: 'Zbyt wiele prób. Spróbuj za chwilę.',
      tenantLookupRateLimitedSeconds: 'Zbyt wiele prób. Za {{ seconds }} s.',
      tenantLookupRateLimitedMinutes: 'Zbyt wiele prób. Za {{ minutes }} min.',
    },
  },
  common: { minimumChars: 'min 8' },
};

// Response shape exactly as the backend sends it for an MFA account.
const MFA_LOGIN_RESPONSE = {
  accessToken: 'pending-access',
  refreshToken: 'pending-refresh',
  tokenType: 'Bearer',
  expiresIn: 900,
  mfaRequired: true,
};

describe('LoginComponent (FE-200)', () => {
  let fixture: ComponentFixture<LoginComponent>;
  let component: LoginComponent;
  let auth: {
    login: ReturnType<typeof vi.fn>;
    processLoginResponse: ReturnType<typeof vi.fn>;
    verifyMfa: ReturnType<typeof vi.fn>;
    discardPendingMfa: ReturnType<typeof vi.fn>;
    isPendingMfaExpired: ReturnType<typeof vi.fn>;
    mfaPending: ReturnType<typeof vi.fn>;
    getUserRole: ReturnType<typeof vi.fn>;
    getRoleDefaultRoute: ReturnType<typeof vi.fn>;
  };
  let navigate: ReturnType<typeof vi.fn>;
  let pending: boolean;

  function enterMfaStep(): void {
    auth.login.mockReturnValue(of(MFA_LOGIN_RESPONSE));
    auth.processLoginResponse.mockImplementation(() => {
      pending = true;
      return 'mfa';
    });
    component.emailStepForm.setValue({ email: 'sup@test.com' });
    component.step.set('credentials');
    component.credentialsForm.patchValue({ password: 'Secret123!' });
    component.onSubmitCredentials();
    fixture.detectChanges();
  }

  function typeCode(value: string): HTMLInputElement {
    const input: HTMLInputElement = fixture.nativeElement.querySelector('#mfa-code');
    input.value = value;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    return input;
  }

  beforeEach(() => {
    pending = false;
    navigate = vi.fn();
    auth = {
      login: vi.fn(),
      processLoginResponse: vi.fn(),
      verifyMfa: vi.fn(),
      discardPendingMfa: vi.fn(() => {
        pending = false;
      }),
      isPendingMfaExpired: vi.fn(() => false),
      mfaPending: vi.fn(() => pending),
      getUserRole: vi.fn(() => 'SUPERVISOR'),
      getRoleDefaultRoute: vi.fn(() => '/supervisor'),
    };
    TestBed.configureTestingModule({
      imports: [
        LoginComponent,
        TranslocoTestingModule.forRoot({
          langs: { pl },
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [
        { provide: AuthService, useValue: auth },
        { provide: Router, useValue: { navigate } },
        { provide: PublicTenantService, useValue: { getTenantsByEmail: vi.fn() } },
      ],
    });
    fixture = TestBed.createComponent(LoginComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('shows the code step for a login response with mfaRequired, without entering the app', () => {
    enterMfaStep();

    expect(auth.processLoginResponse).toHaveBeenCalledWith(MFA_LOGIN_RESPONSE);
    expect(component.step()).toBe('mfa');
    expect(fixture.nativeElement.querySelector('#mfa-code')).not.toBeNull();
    expect(navigate).not.toHaveBeenCalled();
  });

  it('code field: one-time-code autocomplete, focused on entering the step', () => {
    enterMfaStep();
    const input: HTMLInputElement = fixture.nativeElement.querySelector('#mfa-code');

    expect(input.getAttribute('autocomplete')).toBe('one-time-code');
    expect(input.getAttribute('aria-describedby')).toContain('mfa-hint');
    expect(document.activeElement).toBe(input);
  });

  it('shows the local validation error and aria-invalid for a malformed code after submit', () => {
    enterMfaStep();
    typeCode('12');
    component.onSubmitMfa();
    fixture.detectChanges();

    const input: HTMLInputElement = fixture.nativeElement.querySelector('#mfa-code');
    expect(input.getAttribute('aria-invalid')).toBe('true');
    expect(fixture.nativeElement.querySelector('#code-error')?.textContent).toContain(
      'Kod ma 6 cyfr.',
    );
    expect(auth.verifyMfa).not.toHaveBeenCalled();
  });

  it('shows the email and password validation errors after a rejected submit', () => {
    component.emailStepForm.setValue({ email: 'not-an-email' });
    component.onSubmitEmail();
    fixture.detectChanges();
    expect(component.emailStepInvalid()).toBe(true);
    expect(component.emailStepErrorMessage()).not.toBeNull();

    component.step.set('credentials');
    component.credentialsForm.patchValue({ password: '' });
    component.onSubmitCredentials();
    fixture.detectChanges();
    expect(component.passwordInvalid()).toBe(true);
    expect(component.passwordErrorMessage()).not.toBeNull();
  });

  it('keeps only digits when a code is pasted with spaces', () => {
    enterMfaStep();
    const input = typeCode('123 456');
    expect(input.value).toBe('123456');
    expect(component.mfaForm.getRawValue().code).toBe('123456');
  });

  it('opens the code step at once when a pending login exists (after a forced password change)', () => {
    pending = true;
    const f = TestBed.createComponent(LoginComponent);
    f.detectChanges();
    expect(f.componentInstance.step()).toBe('mfa');
  });

  it('navigates to the dashboard after an accepted code', () => {
    enterMfaStep();
    auth.verifyMfa.mockReturnValue(of('authenticated'));
    typeCode('123456');
    component.onSubmitMfa();

    expect(auth.verifyMfa).toHaveBeenCalledWith('123456');
    expect(navigate).toHaveBeenCalledWith(['/supervisor']);
  });

  it('a wrong code (401): message announced, stays on the step, not logged out, field refocused', () => {
    enterMfaStep();
    auth.verifyMfa.mockReturnValue(
      throwError(() => new HttpErrorResponse({ status: 401, statusText: 'Unauthorized' })),
    );
    typeCode('000000');
    component.onSubmitMfa();
    fixture.detectChanges();

    const alert: HTMLElement = fixture.nativeElement.querySelector('[role="alert"]');
    expect(alert.textContent).toContain('Nieprawidłowy kod.');
    expect(component.step()).toBe('mfa');
    expect(auth.discardPendingMfa).not.toHaveBeenCalled();
    expect(navigate).not.toHaveBeenCalled();
    expect(document.activeElement).toBe(fixture.nativeElement.querySelector('#mfa-code'));
  });

  it('429 shows its own message', () => {
    enterMfaStep();
    auth.verifyMfa.mockReturnValue(
      throwError(() => new HttpErrorResponse({ status: 429, statusText: 'Too Many Requests' })),
    );
    typeCode('000000');
    component.onSubmitMfa();

    expect(component.errorMessage()).toBe('Zbyt wiele prób.');
    expect(component.step()).toBe('mfa');
  });

  it('429 with Retry-After names the wait in minutes (rounded up)', () => {
    enterMfaStep();
    auth.verifyMfa.mockReturnValue(
      throwError(
        () =>
          new HttpErrorResponse({
            status: 429,
            statusText: 'Too Many Requests',
            headers: new HttpHeaders({ 'Retry-After': '601' }),
          }),
      ),
    );
    typeCode('000000');
    component.onSubmitMfa();

    expect(component.errorMessage()).toBe('Zbyt wiele prób. Spróbuj za 11 min.');
  });

  it('a 401 on an expired pending token sends the user back to the start, not "invalid code"', () => {
    enterMfaStep();
    auth.isPendingMfaExpired.mockReturnValue(true);
    auth.verifyMfa.mockReturnValue(
      throwError(() => new HttpErrorResponse({ status: 401, statusText: 'Unauthorized' })),
    );
    typeCode('123456');
    component.onSubmitMfa();

    expect(auth.discardPendingMfa).toHaveBeenCalled();
    expect(component.step()).not.toBe('mfa');
    expect(component.errorMessage()).toBe('Logowanie wygasło.');
  });

  it('a verify that is still pending a password change goes to the password change step', () => {
    enterMfaStep();
    auth.verifyMfa.mockReturnValue(of('passwordChange'));
    typeCode('123456');
    component.onSubmitMfa();

    expect(navigate).toHaveBeenCalledWith(['/auth/change-password']);
    expect(navigate).not.toHaveBeenCalledWith(['/supervisor']);
  });

  it('a lost pending login sends the user back to the start with a message', () => {
    enterMfaStep();
    auth.verifyMfa.mockReturnValue(throwError(() => new NoPendingMfaError()));
    typeCode('123456');
    component.onSubmitMfa();

    expect(component.step()).not.toBe('mfa');
    expect(component.errorMessage()).toBe('Logowanie wygasło.');
  });

  it('does not send a second verify while one is in flight', () => {
    enterMfaStep();
    const answer = new Subject<string>();
    auth.verifyMfa.mockReturnValue(answer);
    typeCode('123456');
    component.onSubmitMfa();
    component.onSubmitMfa();

    expect(auth.verifyMfa).toHaveBeenCalledTimes(1);
  });

  it('leaving the step drops the pending login', () => {
    enterMfaStep();
    component.backToCredentials();

    expect(auth.discardPendingMfa).toHaveBeenCalled();
    expect(component.step()).toBe('credentials');
  });

  it('destroying the page while the code is pending drops the pending login', () => {
    enterMfaStep();
    fixture.destroy();
    expect(auth.discardPendingMfa).toHaveBeenCalled();
  });

  it('a forced password change still goes to change-password', () => {
    auth.login.mockReturnValue(
      of({ accessToken: 'a', refreshToken: 'r', passwordResetRequired: true }),
    );
    auth.processLoginResponse.mockReturnValue('passwordChange');
    component.step.set('credentials');
    component.credentialsForm.patchValue({ password: 'Secret123!' });
    component.onSubmitCredentials();

    expect(navigate).toHaveBeenCalledWith(['/auth/change-password']);
  });

  describe('organization lookup failures (FE-209)', () => {
    let lookupMock: ReturnType<typeof vi.fn>;

    function submitEmail(email: string): void {
      component.emailStepForm.setValue({ email });
      component.onSubmitEmail();
      fixture.detectChanges();
    }

    function alertText(): string {
      return (
        fixture.nativeElement.querySelector('.error-banner [role="alert"]')?.textContent ?? ''
      ).replace(/\s+/g, ' ');
    }

    beforeEach(() => {
      lookupMock = TestBed.inject(PublicTenantService).getTenantsByEmail as ReturnType<
        typeof vi.fn
      >;
    });

    it('429 with Retry-After >= 60 s: minutes rounded up, stays on the email step, no login', () => {
      lookupMock.mockReturnValue(throwError(() => new TenantLookupError('rate-limited', 601)));
      submitEmail('a@example.com');

      expect(alertText()).toContain('Zbyt wiele prób. Za 11 min.');
      expect(component.step()).toBe('email');
      expect(auth.login).not.toHaveBeenCalled();
      expect(fixture.nativeElement.querySelector('.error-retry')).toBeNull();
    });

    it('429 under a minute names the seconds; without a wait time a generic text', () => {
      lookupMock.mockReturnValue(throwError(() => new TenantLookupError('rate-limited', 30)));
      submitEmail('a@example.com');
      expect(alertText()).toContain('Za 30 s.');

      lookupMock.mockReturnValue(throwError(() => new TenantLookupError('rate-limited', null)));
      submitEmail('a@example.com');
      expect(alertText()).toContain('Zbyt wiele prób. Spróbuj za chwilę.');
    });

    it('the user can submit again after a 429 and proceeds when it succeeds', () => {
      lookupMock.mockReturnValueOnce(throwError(() => new TenantLookupError('rate-limited', 60)));
      submitEmail('a@example.com');
      expect(component.step()).toBe('email');

      lookupMock.mockReturnValue(
        of({ tenants: [{ id: 't1', name: 'Org' }], superAdminAccount: false }),
      );
      component.onSubmitEmail();
      expect(component.step()).toBe('credentials');
      expect(component.errorMessage()).toBeNull();
    });

    it('5xx / network: message with a Ponów button, no proceeding; retry works', () => {
      lookupMock.mockReturnValueOnce(throwError(() => new TenantLookupError('unavailable')));
      submitEmail('a@example.com');

      expect(alertText()).toContain('Nie udało się pobrać organizacji.');
      expect(component.step()).toBe('email');
      expect(auth.login).not.toHaveBeenCalled();
      const retry: HTMLButtonElement = fixture.nativeElement.querySelector('.error-retry');
      expect(retry.tagName).toBe('BUTTON');
      expect(retry.type).toBe('button');
      expect(retry.textContent).toContain('Ponów');

      lookupMock.mockReturnValue(
        of({
          tenants: [
            { id: 't1', name: 'A' },
            { id: 't2', name: 'B' },
          ],
          superAdminAccount: false,
        }),
      );
      retry.click();
      fixture.detectChanges();

      expect(lookupMock).toHaveBeenCalledTimes(2);
      expect(component.step()).toBe('credentials');
      expect(component.matchedTenants()).toHaveLength(2);
      expect(fixture.nativeElement.querySelector('.error-retry')).toBeNull();
    });

    it('focus stays in the form after an error and after Ponów (never <body>)', () => {
      lookupMock.mockReturnValueOnce(throwError(() => new TenantLookupError('unavailable')));
      submitEmail('a@example.com');
      const input: HTMLInputElement = fixture.nativeElement.querySelector('#email-step');
      expect(document.activeElement).toBe(input);
      expect(input.getAttribute('aria-describedby')).toBe('login-error-text');

      lookupMock.mockReturnValueOnce(throwError(() => new TenantLookupError('rate-limited', 60)));
      (fixture.nativeElement.querySelector('.error-retry') as HTMLButtonElement).click();
      fixture.detectChanges();
      expect(document.activeElement).toBe(input);
      expect(alertText()).toContain('Za 1 min.');
    });

    it('focus is not stolen when the user moved it elsewhere while waiting', () => {
      const other = document.createElement('button');
      document.body.appendChild(other);
      const pending = new Subject<never>();
      lookupMock.mockReturnValue(pending);
      submitEmail('a@example.com');
      other.focus();
      pending.error(new TenantLookupError('unavailable'));
      fixture.detectChanges();
      expect(document.activeElement).toBe(other);
      other.remove();
    });

    it('Ponów is outside the live region and keeps its description', () => {
      lookupMock.mockReturnValue(throwError(() => new TenantLookupError('unavailable')));
      submitEmail('a@example.com');
      const retry: HTMLElement = fixture.nativeElement.querySelector('.error-retry');
      expect(retry.closest('[role="alert"]')).toBeNull();
      expect(fixture.nativeElement.querySelector('[role="alert"]').textContent).not.toContain(
        'Ponów',
      );
      expect(retry.getAttribute('aria-describedby')).toBe('login-error-text');
    });

    it('editing the e-mail during a lookup that would succeed discards its result', () => {
      const first = new Subject<{ tenants: never[]; superAdminAccount: boolean }>();
      lookupMock.mockReturnValue(first);
      submitEmail('a@example.com');
      component.emailStepForm.controls.email.setValue('b@example.com');
      first.next({ tenants: [], superAdminAccount: false });
      expect(component.step()).toBe('email');
      expect(component.loading()).toBe(false);
    });

    it('Ponów is described by the error text', () => {
      lookupMock.mockReturnValue(throwError(() => new TenantLookupError('unavailable')));
      submitEmail('a@example.com');
      const retry: HTMLElement = fixture.nativeElement.querySelector('.error-retry');
      expect(retry.getAttribute('aria-describedby')).toBe('login-error-text');
      expect(fixture.nativeElement.querySelector('#login-error-text').textContent).toContain(
        'Nie udało się pobrać organizacji.',
      );
    });

    it('a second submit while the lookup is in flight is ignored', () => {
      const pending = new Subject<never>();
      lookupMock.mockReturnValue(pending);
      submitEmail('a@example.com');
      component.onSubmitEmail();
      component.retryLookup();
      expect(lookupMock).toHaveBeenCalledTimes(1);
    });

    it('a late error from a superseded lookup cannot overwrite the state', () => {
      const first = new Subject<never>();
      lookupMock.mockReturnValueOnce(first);
      submitEmail('a@example.com');
      // the user edits the e-mail: the in-flight lookup is dropped, the form is usable again
      component.emailStepForm.controls.email.setValue('b@example.com');
      expect(component.loading()).toBe(false);
      lookupMock.mockReturnValueOnce(of({ tenants: [], superAdminAccount: false }));
      component.onSubmitEmail();
      expect(component.step()).toBe('credentials');

      first.error(new TenantLookupError('rate-limited', 600));
      expect(component.errorMessage()).toBeNull();
      expect(component.step()).toBe('credentials');
    });

    it('destroying the page cancels the lookup in flight', () => {
      const pending = new Subject<never>();
      lookupMock.mockReturnValue(pending);
      submitEmail('a@example.com');
      expect(pending.observed).toBe(true);
      fixture.destroy();
      expect(pending.observed).toBe(false);
    });

    it('editing the e-mail clears the error banner and the Ponów button', () => {
      lookupMock.mockReturnValue(throwError(() => new TenantLookupError('unavailable')));
      submitEmail('a@example.com');
      expect(alertText()).not.toBe('');

      component.emailStepForm.controls.email.setValue('b@example.com');
      fixture.detectChanges();
      expect(fixture.nativeElement.querySelector('.error-banner')).toBeNull();
      expect(fixture.nativeElement.querySelector('.error-retry')).toBeNull();
    });

    it('the message is identical for different e-mails', () => {
      lookupMock.mockReturnValue(throwError(() => new TenantLookupError('unavailable')));
      submitEmail('known@example.com');
      const first = alertText();
      submitEmail('unknown@example.com');
      expect(alertText()).toBe(first);

      lookupMock.mockReturnValue(throwError(() => new TenantLookupError('rate-limited', 120)));
      submitEmail('known@example.com');
      const limited = alertText();
      submitEmail('unknown@example.com');
      expect(alertText()).toBe(limited);
    });
  });
});
