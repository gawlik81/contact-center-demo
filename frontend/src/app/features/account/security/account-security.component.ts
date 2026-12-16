import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  OnDestroy,
  OnInit,
  computed,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslocoModule, TranslocoService } from '@jsverse/transloco';
import { AuthService, SessionEndedError } from '../../../core/services/auth.service';
import { isIncompleteAuthError } from '../../../core/services/auth-incomplete';
import { MfaService } from '../../../core/services/mfa.service';
import { NotificationService } from '../../../core/services/notification.service';

/**
 * loading      reading GET /users/me
 * loadError    the state could not be read (retry offered)
 * disabled     MFA is off: "Enable" button
 * setup        secret + QR shown, waiting for the code
 * enabled      MFA is on
 */
export type AccountSecurityView = 'loading' | 'loadError' | 'disabled' | 'setup' | 'enabled';

/** Shape of the secret shown for manual entry: groups of four, easier to copy by eye. */
export function groupSecret(secret: string): string {
  return secret
    .replace(/\s+/g, '')
    .replace(/(.{4})/g, '$1 ')
    .trim();
}

/**
 * FE-204: "Account security" for every role. Shows the MFA state and lets the signed-in user turn
 * MFA on by themselves (setup -> QR and secret -> code -> verify). Turning it off is not possible
 * here: an administrator resets it (FE-205).
 *
 * The TOTP secret and the QR live ONLY in the `setup` signal: never in storage, never logged,
 * dropped on success, on cancel and when the page is left.
 */
@Component({
  selector: 'app-account-security',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, TranslocoModule],
  templateUrl: './account-security.component.html',
  styleUrl: './account-security.component.scss',
})
export class AccountSecurityComponent implements OnInit, OnDestroy {
  private readonly fb = inject(FormBuilder);
  private readonly mfa = inject(MfaService);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly notifications = inject(NotificationService);
  private readonly transloco = inject(TranslocoService);
  private readonly destroyRef = inject(DestroyRef);

  private readonly codeInput = viewChild<ElementRef<HTMLInputElement>>('codeInput');
  private readonly startButton = viewChild<ElementRef<HTMLButtonElement>>('startButton');
  private readonly retryButton = viewChild<ElementRef<HTMLButtonElement>>('retryButton');
  private readonly statusHeading = viewChild<ElementRef<HTMLElement>>('statusHeading');
  private readonly setupHeading = viewChild<ElementRef<HTMLElement>>('setupHeading');

  readonly view = signal<AccountSecurityView>('loading');
  /** Secret and QR of the running setup. Cleared by clearSecret(). */
  readonly setup = signal<{ secret: string; qrCodeUri: string } | null>(null);
  readonly starting = signal(false);
  readonly verifying = signal(false);
  /** Error of the current step (announced with role="alert"). */
  readonly errorMessage = signal<string | null>(null);
  /** Neutral notice (e.g. "MFA is already on"), announced politely. */
  readonly infoMessage = signal<string | null>(null);
  /** Polite live-region text: copy result. */
  readonly copyStatus = signal('');
  readonly justActivated = signal(false);

  readonly groupedSecret = computed(() => {
    const s = this.setup();
    return s ? groupSecret(s.secret) : '';
  });

  readonly codeForm = this.fb.group({
    code: ['', [Validators.required, Validators.pattern(/^\d{6}$/)]],
  });

  readonly codeControl = computed(() => this.codeForm.controls.code);
  /** Value / status / touched changes of the code field: the signal the computeds below depend on. */
  private readonly codeEvents = toSignal(this.codeForm.controls.code.events, {
    initialValue: null,
  });
  readonly codeInvalid = computed(() => {
    this.codeEvents();
    const ctrl = this.codeControl();
    return ctrl.invalid && (ctrl.dirty || ctrl.touched);
  });
  readonly codeErrorMessage = computed(() => {
    this.codeEvents();
    const ctrl = this.codeControl();
    if (!ctrl.invalid || !(ctrl.dirty || ctrl.touched)) return null;
    return this.transloco.translate(
      ctrl.hasError('required')
        ? 'auth.validation.mfaCodeRequired'
        : 'auth.validation.mfaCodeInvalid',
    );
  });

  private copyTimer: ReturnType<typeof setTimeout> | null = null;

  ngOnInit(): void {
    this.loadState();
  }

  ngOnDestroy(): void {
    this.clearSecret();
    if (this.copyTimer) clearTimeout(this.copyTimer);
  }

  loadState(): void {
    this.view.set('loading');
    this.errorMessage.set(null);
    this.mfa
      .getMyMfaEnabled()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (enabled) => {
          this.view.set(enabled ? 'enabled' : 'disabled');
          this.focusAfterRender(() => this.statusHeading()?.nativeElement);
        },
        error: () => {
          this.view.set('loadError');
          this.focusAfterRender(() => this.retryButton()?.nativeElement);
        },
      });
  }

  startSetup(): void {
    if (this.starting() || this.verifying()) return;
    this.starting.set(true);
    this.errorMessage.set(null);
    this.infoMessage.set(null);
    this.mfa
      .setup()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (res) => {
          this.starting.set(false);
          this.codeForm.reset();
          this.setup.set({ secret: res.secret, qrCodeUri: res.qrCodeUri });
          this.view.set('setup');
          this.focusAfterRender(() => this.setupHeading()?.nativeElement);
        },
        error: (err: unknown) => {
          this.starting.set(false);
          if (err instanceof HttpErrorResponse && err.status === 409) {
            // Already active (another tab / device): that is the state, not an error.
            this.view.set('enabled');
            this.infoMessage.set(this.transloco.translate('account.security.alreadyEnabled'));
            this.focusAfterRender(() => this.statusHeading()?.nativeElement);
            return;
          }
          this.errorMessage.set(this.messageForFailure(err, 'account.security.errors.setupFailed'));
          this.focusAfterRender(() => this.startButton()?.nativeElement);
        },
      });
  }

  cancelSetup(): void {
    if (this.verifying()) return;
    this.clearSecret();
    this.errorMessage.set(null);
    this.view.set('disabled');
    this.focusAfterRender(() => this.startButton()?.nativeElement);
  }

  onCodeInput(event: Event): void {
    const input = event.target as HTMLInputElement;
    const digits = input.value.replace(/\D/g, '').slice(0, 6);
    if (digits !== input.value) this.codeControl().setValue(digits);
  }

  submitCode(): void {
    if (this.verifying()) return;
    this.codeForm.markAllAsTouched();
    if (this.codeForm.invalid) {
      this.codeInput()?.nativeElement.focus();
      return;
    }
    this.verifying.set(true);
    this.errorMessage.set(null);

    const code = this.codeControl().value ?? '';
    this.auth
      .completeMfaSetup(code)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (outcome) => {
          this.verifying.set(false);
          this.clearSecret();
          if (outcome === 'passwordChange') {
            // An administrator forced a password change meanwhile: finish it first.
            void this.router.navigate(['/auth/change-password']);
            return;
          }
          this.justActivated.set(true);
          this.infoMessage.set(null);
          this.view.set('enabled');
          this.notifications.success(this.transloco.translate('account.security.activated'));
          this.focusAfterRender(() => this.statusHeading()?.nativeElement);
        },
        error: (err: unknown) => {
          this.verifying.set(false);
          if (err instanceof SessionEndedError) return;
          if (isIncompleteAuthError(err)) {
            this.clearSecret();
            this.auth.endIncompleteSession();
            return;
          }
          this.errorMessage.set(this.messageForCodeFailure(err));
          this.codeForm.reset();
          this.focusAfterRender(() => this.codeInput()?.nativeElement);
        },
      });
  }

  async copySecret(): Promise<void> {
    const secret = this.setup()?.secret;
    if (!secret) return;
    try {
      await navigator.clipboard.writeText(secret);
      this.copyStatus.set(this.transloco.translate('account.security.copied'));
    } catch {
      this.copyStatus.set(this.transloco.translate('account.security.copyFailed'));
    }
    if (this.copyTimer) clearTimeout(this.copyTimer);
    this.copyTimer = setTimeout(() => this.copyStatus.set(''), 4000);
  }

  /** Drops the secret and the QR from memory and resets the code field. */
  private clearSecret(): void {
    this.setup.set(null);
    this.codeForm.reset();
    this.copyStatus.set('');
  }

  private messageForCodeFailure(err: unknown): string {
    if (err instanceof HttpErrorResponse) {
      // 401 (and 400 on a code the server rejects): wrong code, the session is untouched.
      if (err.status === 401 || err.status === 400) {
        return this.transloco.translate('auth.errors.invalidMfaCode');
      }
    }
    return this.messageForFailure(err, 'auth.errors.mfaFailed');
  }

  private messageForFailure(err: unknown, fallbackKey: string): string {
    if (err instanceof HttpErrorResponse && err.status === 429) {
      const seconds = Number.parseInt(err.headers?.get('Retry-After') ?? '', 10);
      if (Number.isFinite(seconds) && seconds > 0) {
        const minutes = Math.max(1, Math.ceil(seconds / 60));
        return this.transloco.translate('auth.errors.mfaTooManyAttemptsWait', { minutes });
      }
      return this.transloco.translate('auth.errors.mfaTooManyAttempts');
    }
    return this.transloco.translate(fallbackKey);
  }

  /** Moves focus once the view for the new state is rendered (a timeout runs after change detection). */
  private focusAfterRender(target: () => HTMLElement | undefined): void {
    setTimeout(() => target()?.focus());
  }
}
