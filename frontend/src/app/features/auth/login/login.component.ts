import {
  Component,
  ChangeDetectionStrategy,
  DestroyRef,
  ElementRef,
  computed,
  effect,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { Subscription, merge } from 'rxjs';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';
import { Router } from '@angular/router';
import { TranslocoModule, TranslocoService } from '@jsverse/transloco';
import { AuthService, LoginResponse, NoPendingMfaError } from '../../../core/services/auth.service';
import {
  PublicTenantService,
  PublicTenant,
  TenantLookupError,
} from '../services/public-tenant.service';
import { BRAND } from '../../../core/brand';
import { LogoComponent } from '../../../shared/components/logo/logo.component';

type LoginStep = 'email' | 'credentials' | 'mfa';

@Component({
  selector: 'app-login',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, TranslocoModule, LogoComponent],
  templateUrl: './login.component.html',
  styleUrl: './login.component.scss',
})
export class LoginComponent {
  protected readonly brand = BRAND;
  private readonly fb = inject(FormBuilder);
  private readonly authService = inject(AuthService);
  private readonly router = inject(Router);
  private readonly publicTenantService = inject(PublicTenantService);
  private readonly transloco = inject(TranslocoService);
  private readonly destroyRef = inject(DestroyRef);

  /** The code input: focused when the step opens and again after a rejected code. */
  private readonly mfaCodeInput = viewChild<ElementRef<HTMLInputElement>>('mfaCodeInput');

  /** The e-mail input: focused after a failed lookup so focus never drops to <body>. */
  private readonly emailInput = viewChild<ElementRef<HTMLInputElement>>('emailInput');

  /** The organization lookup in flight; cancelled when superseded, edited away or destroyed. */
  private lookupSubscription: Subscription | null = null;

  readonly step = signal<LoginStep>('email');
  readonly matchedTenants = signal<PublicTenant[]>([]);
  readonly loading = signal(false);
  readonly errorMessage = signal<string | null>(null);
  /** True when the organization lookup failed for a retryable reason (5xx / no connection). */
  readonly canRetryLookup = signal(false);

  /** True when the entered email belongs to a global SUPER_ADMIN account (no tenant). */
  readonly isSuperAdminLogin = signal(false);

  readonly showTenantSelect = computed(
    () => !this.isSuperAdminLogin() && this.matchedTenants().length > 1,
  );
  readonly isMfaStep = computed(() => this.step() === 'mfa');

  /** Selected tenantId – set programmatically after email lookup */
  private resolvedTenantId = '';

  constructor() {
    // Arriving from the forced password change of an MFA account: the pending login is already in
    // AuthService, so the code step opens straight away.
    if (this.authService.mfaPending()) this.step.set('mfa');

    // Focus moves to the code field whenever the step is entered.
    effect(() => {
      const input = this.mfaCodeInput();
      if (input && this.isMfaStep()) input.nativeElement.focus();
    });

    // Editing the e-mail makes a lookup error (and a lookup still in flight) stale.
    this.emailStepForm.controls.email.valueChanges
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() => {
        if (this.step() !== 'email') return;
        this.cancelLookup();
        this.errorMessage.set(null);
        this.canRetryLookup.set(false);
      });
    this.destroyRef.onDestroy(() => this.lookupSubscription?.unsubscribe());

    // Leaving the login page without a verified code drops the pending tokens (they live in memory
    // only and are revoked server-side). A successful verify has already cleared them.
    this.destroyRef.onDestroy(() => {
      if (this.authService.mfaPending()) this.authService.discardPendingMfa();
    });
  }

  // ── Step 1: Email form ────────────────────────────────────────────────────

  readonly emailStepForm = this.fb.group({
    email: ['', [Validators.required, Validators.email]],
  });

  // ── Step 2: Credentials form ──────────────────────────────────────────────

  readonly credentialsForm = this.fb.group({
    tenantId: [''],
    password: ['', [Validators.required, Validators.minLength(8)]],
  });

  // ── Step 3: MFA form ──────────────────────────────────────────────────────

  readonly mfaForm = this.fb.group({
    code: ['', [Validators.required, Validators.pattern(/^\d{6}$/)]],
  });

  /**
   * Value / status / touched changes of every form. Reactive-forms state is not a signal, so the
   * validation computeds below read this one to be re-evaluated when a field changes or is touched.
   */
  private readonly formEvents = toSignal(
    merge(this.emailStepForm.events, this.credentialsForm.events, this.mfaForm.events),
    { initialValue: null },
  );

  // ── Computed helpers: email step ──────────────────────────────────────────

  readonly emailStepControl = computed(() => this.emailStepForm.get('email')!);

  readonly emailStepInvalid = computed(() => {
    this.formEvents();
    const ctrl = this.emailStepControl();
    return ctrl.invalid && (ctrl.dirty || ctrl.touched);
  });

  readonly emailStepErrorMessage = computed(() => {
    this.formEvents();
    const ctrl = this.emailStepControl();
    if (!ctrl.invalid || !(ctrl.dirty || ctrl.touched)) return null;
    if (ctrl.hasError('required')) return this.transloco.translate('auth.validation.emailRequired');
    if (ctrl.hasError('email')) return this.transloco.translate('auth.validation.emailInvalid');
    return null;
  });

  // ── Computed helpers: credentials step ───────────────────────────────────

  readonly tenantIdControl = computed(() => this.credentialsForm.get('tenantId')!);
  readonly passwordControl = computed(() => this.credentialsForm.get('password')!);

  readonly tenantIdInvalid = computed(() => {
    this.formEvents();
    const ctrl = this.tenantIdControl();
    return ctrl.invalid && (ctrl.dirty || ctrl.touched);
  });

  readonly passwordInvalid = computed(() => {
    this.formEvents();
    const ctrl = this.passwordControl();
    return ctrl.invalid && (ctrl.dirty || ctrl.touched);
  });

  readonly passwordErrorMessage = computed(() => {
    this.formEvents();
    const ctrl = this.passwordControl();
    if (!ctrl.invalid || !(ctrl.dirty || ctrl.touched)) return null;
    if (ctrl.hasError('required'))
      return this.transloco.translate('auth.validation.passwordRequired');
    if (ctrl.hasError('minlength'))
      return this.transloco.translate('auth.validation.passwordTooShort');
    return null;
  });

  // ── Computed helpers: MFA step ────────────────────────────────────────────

  readonly codeControl = computed(() => this.mfaForm.get('code')!);

  readonly codeInvalid = computed(() => {
    this.formEvents();
    const ctrl = this.codeControl();
    return ctrl.invalid && (ctrl.dirty || ctrl.touched);
  });

  readonly codeErrorMessage = computed(() => {
    this.formEvents();
    const ctrl = this.codeControl();
    if (!ctrl.invalid || !(ctrl.dirty || ctrl.touched)) return null;
    if (ctrl.hasError('required'))
      return this.transloco.translate('auth.validation.mfaCodeRequired');
    if (ctrl.hasError('pattern')) return this.transloco.translate('auth.validation.mfaCodeInvalid');
    return null;
  });

  // ── Convenience getter for the entered email ──────────────────────────────

  get emailValue(): string {
    return this.emailStepForm.getRawValue().email ?? '';
  }

  // ── Submit handlers ───────────────────────────────────────────────────────

  /** "Ponów": same lookup, focus kept in the form while the button disappears. */
  retryLookup(): void {
    if (this.loading()) return;
    this.focusEmailInput();
    this.onSubmitEmail();
  }

  onSubmitEmail(): void {
    if (this.loading()) return;
    this.emailStepForm.markAllAsTouched();
    if (this.emailStepForm.invalid) return;

    this.loading.set(true);
    this.errorMessage.set(null);
    this.canRetryLookup.set(false);

    const email = this.emailValue;

    this.lookupSubscription = this.publicTenantService.getTenantsByEmail(email).subscribe({
      next: ({ tenants, superAdminAccount }) => {
        this.loading.set(false);
        this.isSuperAdminLogin.set(superAdminAccount);

        if (superAdminAccount) {
          // Global SUPER_ADMIN account has no tenant – skip tenant matching
          // entirely, even if the (unlikely) response also contained tenants.
          this.matchedTenants.set([]);
          this.resolvedTenantId = '';
          this.credentialsForm.patchValue({ tenantId: '' });
          this.step.set('credentials');
          return;
        }

        this.matchedTenants.set(tenants);

        if (tenants.length === 1) {
          // Auto-select the single matching tenant
          this.resolvedTenantId = tenants[0].id;
          this.credentialsForm.patchValue({ tenantId: tenants[0].id });
        } else if (tenants.length === 0) {
          // Security: do not reveal that the email is unknown – proceed normally
          this.resolvedTenantId = '';
          this.credentialsForm.patchValue({ tenantId: '' });
        }
        // >1 tenant: user will choose from dropdown in step 2

        this.step.set('credentials');
      },
      error: (err: unknown) => {
        // Never continue with an empty organization list after a failed lookup: a user with
        // several organizations would not get the choice and would see a misleading 401.
        // The text does not depend on the e-mail (no account enumeration).
        this.loading.set(false);
        this.focusEmailInput();
        if (err instanceof TenantLookupError && err.kind === 'rate-limited') {
          this.errorMessage.set(this.rateLimitedMessage(err.retryAfterSeconds));
        } else {
          this.errorMessage.set(this.transloco.translate('auth.errors.tenantLookupFailed'));
          this.canRetryLookup.set(true);
        }
      },
    });
  }

  private cancelLookup(): void {
    this.lookupSubscription?.unsubscribe();
    this.lookupSubscription = null;
    this.loading.set(false);
  }

  /**
   * Puts focus on the e-mail input, but only when it is not somewhere the user moved it on purpose
   * while waiting (e.g. the language switcher): body, the submit / "Ponów" buttons or the input.
   */
  private focusEmailInput(): void {
    const input = this.emailInput()?.nativeElement;
    if (!input) return;
    const active = document.activeElement;
    if (!active || active === document.body || active.matches('.btn-primary, .error-retry')) {
      input.focus();
    }
  }

  /** Names the wait: seconds below a minute, minutes (rounded up) from 60 s, else a generic text. */
  private rateLimitedMessage(seconds: number | null): string {
    if (seconds === null) return this.transloco.translate('auth.errors.tenantLookupRateLimited');
    if (seconds < 60) {
      return this.transloco.translate('auth.errors.tenantLookupRateLimitedSeconds', { seconds });
    }
    return this.transloco.translate('auth.errors.tenantLookupRateLimitedMinutes', {
      minutes: Math.ceil(seconds / 60),
    });
  }

  onSubmitCredentials(): void {
    this.credentialsForm.markAllAsTouched();
    if (this.credentialsForm.invalid) return;

    this.loading.set(true);
    this.errorMessage.set(null);

    // When >1 tenants are shown the user picks from the dropdown;
    // otherwise use the programmatically resolved tenantId.
    const tenantId = this.showTenantSelect()
      ? (this.credentialsForm.getRawValue().tenantId ?? '')
      : this.resolvedTenantId;

    const password = this.credentialsForm.getRawValue().password!;

    this.authService.login({ tenantId, email: this.emailValue, password }).subscribe({
      next: (response: LoginResponse) => {
        this.loading.set(false);
        this.handleLoginResponse(response);
      },
      error: (err) => {
        this.loading.set(false);
        const status = err?.status;
        if (status === 401) {
          this.errorMessage.set(this.transloco.translate('auth.errors.invalidCredentials'));
        } else {
          this.errorMessage.set(this.transloco.translate('auth.errors.serverError'));
        }
      },
    });
  }

  onSubmitMfa(): void {
    if (this.loading()) return;
    this.mfaForm.markAllAsTouched();
    if (this.mfaForm.invalid) {
      this.mfaCodeInput()?.nativeElement.focus();
      return;
    }

    this.loading.set(true);
    this.errorMessage.set(null);

    const code = this.mfaForm.getRawValue().code!;

    this.authService.verifyMfa(code).subscribe({
      next: (outcome) => {
        this.loading.set(false);
        if (outcome === 'passwordChange') {
          // An admin forced a password reset after this login started.
          this.router.navigate(['/auth/change-password']);
          return;
        }
        this.navigateToDashboard();
      },
      error: (err) => {
        this.loading.set(false);
        // 401 on an expired pending token is not a wrong code: nothing can be accepted any more.
        if (
          err instanceof NoPendingMfaError ||
          (err?.status === 401 && this.authService.isPendingMfaExpired())
        ) {
          // The pending login is gone (left the step, or revoked): start over.
          this.backToCredentials();
          this.errorMessage.set(this.transloco.translate('auth.errors.mfaSessionLost'));
          return;
        }
        // 401: wrong code, the user stays on the step (the pending login is still valid).
        const status = err?.status;
        if (status === 401) {
          this.errorMessage.set(this.transloco.translate('auth.errors.invalidMfaCode'));
        } else if (status === 429) {
          this.errorMessage.set(this.tooManyAttemptsMessage(err));
        } else {
          this.errorMessage.set(this.transloco.translate('auth.errors.mfaFailed'));
        }
        this.mfaForm.reset();
        this.mfaCodeInput()?.nativeElement.focus();
      },
    });
  }

  /** Names the wait in minutes when the server sent Retry-After (seconds), else a generic text. */
  private tooManyAttemptsMessage(err: HttpErrorResponse): string {
    const seconds = Number.parseInt(err.headers?.get('Retry-After') ?? '', 10);
    if (Number.isFinite(seconds) && seconds > 0) {
      const minutes = Math.max(1, Math.ceil(seconds / 60));
      return this.transloco.translate('auth.errors.mfaTooManyAttemptsWait', { minutes });
    }
    return this.transloco.translate('auth.errors.mfaTooManyAttempts');
  }

  /** Keeps only digits, so a pasted "123 456" or "123-456" is accepted. */
  onCodeInput(event: Event): void {
    const input = event.target as HTMLInputElement;
    const digits = input.value.replace(/\D/g, '').slice(0, 6);
    if (digits !== input.value) this.codeControl().setValue(digits);
  }

  backToEmail(): void {
    this.errorMessage.set(null);
    this.canRetryLookup.set(false);
    this.credentialsForm.reset();
    this.isSuperAdminLogin.set(false);
    this.step.set('email');
  }

  backToCredentials(): void {
    this.authService.discardPendingMfa();
    this.mfaForm.reset();
    this.errorMessage.set(null);
    // After a forced password change there is no email entered on this page: start from the top.
    this.step.set(this.emailValue ? 'credentials' : 'email');
  }

  // ── Private helpers ───────────────────────────────────────────────────────

  private handleLoginResponse(response: LoginResponse): void {
    switch (this.authService.processLoginResponse(response)) {
      case 'passwordChange':
        this.router.navigate(['/auth/change-password']);
        return;
      case 'mfa':
        this.mfaForm.reset();
        this.step.set('mfa');
        return;
      case 'authenticated':
        this.navigateToDashboard();
        return;
    }
  }

  private navigateToDashboard(): void {
    const role = this.authService.getUserRole();
    if (role) {
      this.router.navigate([this.authService.getRoleDefaultRoute(role)]);
    } else {
      this.router.navigate(['/forbidden']);
    }
  }
}
