import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { Subject, of, throwError } from 'rxjs';
import { HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { describe, expect, it, beforeEach, vi } from 'vitest';

import { LoginComponent } from './login.component';
import { AuthService, NoPendingMfaError } from '../../../core/services/auth.service';
import { PublicTenantService } from '../services/public-tenant.service';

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
});
