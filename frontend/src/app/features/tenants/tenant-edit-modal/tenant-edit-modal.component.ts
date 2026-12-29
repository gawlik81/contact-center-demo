import {
  AfterViewInit,
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  OnInit,
  inject,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import {
  AbstractControl,
  AsyncValidatorFn,
  FormBuilder,
  ReactiveFormsModule,
  ValidationErrors,
  Validators,
} from '@angular/forms';
import { Observable, catchError, map, of, switchMap, timer, EMPTY, take } from 'rxjs';
import { TenantAiAgentsToggleComponent } from '../tenant-ai-agents-toggle/tenant-ai-agents-toggle.component';
import { TenantService } from '../tenant.service';
import { MobileAppSettingsComponent } from '../mobile-app-settings/mobile-app-settings.component';
import { NotificationService } from '../../../core/services/notification.service';
import { Tenant, TenantStatus } from '../tenant.model';
import { TranslocoModule } from '@jsverse/transloco';
import { ConfirmDialogComponent } from '../../../shared/components/confirm-dialog/confirm-dialog.component';
import { TwilioConfigService } from '../../supervisor/services/twilio-config.service';

function nameAvailabilityForUpdateValidator(
  tenantService: TenantService,
  tenantId: string,
): AsyncValidatorFn {
  return (control: AbstractControl): Observable<ValidationErrors | null> => {
    const value: string = control.value?.trim() ?? '';
    if (!value || value.length < 2) {
      return of(null);
    }
    return timer(500).pipe(
      switchMap(() => tenantService.checkNameAvailabilityForUpdate(tenantId, value)),
      map((response) => (response.available ? null : { nameTaken: true })),
      catchError(() => of(null)),
    );
  };
}

@Component({
  selector: 'app-tenant-edit-modal',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    ReactiveFormsModule,
    TranslocoModule,
    ConfirmDialogComponent,
    TenantAiAgentsToggleComponent,
    MobileAppSettingsComponent,
  ],
  templateUrl: './tenant-edit-modal.component.html',
  styleUrl: './tenant-edit-modal.component.scss',
  host: {
    '(document:keydown.escape)': 'onEscapeKey($event)',
  },
})
export class TenantEditModalComponent implements OnInit, AfterViewInit {
  readonly tenant = input.required<Tenant>();

  readonly saved = output<void>();
  readonly cancelled = output<void>();

  private readonly tenantService = inject(TenantService);
  private readonly notifications = inject(NotificationService);
  private readonly fb = inject(FormBuilder);
  private readonly destroyRef = inject(DestroyRef);
  private readonly twilioConfigService = inject(TwilioConfigService);

  private readonly dialogRef = viewChild<ElementRef<HTMLDialogElement>>('dialogEl');

  readonly submitting = signal(false);
  readonly perTenantCallbackUrlEnabled = signal(false);
  readonly confirmingAiDisable = signal(false);
  readonly confirmingMobileDiscard = signal(false);

  private readonly mobileSettings = viewChild(MobileAppSettingsComponent);

  readonly statusOptions: { value: TenantStatus; label: string }[] = [
    { value: 'ACTIVE', label: 'Aktywny' },
    { value: 'INACTIVE', label: 'Nieaktywny' },
    { value: 'SUSPENDED', label: 'Zawieszony' },
  ];

  readonly form = this.fb.group({
    name: [
      '',
      {
        validators: [Validators.required, Validators.minLength(2), Validators.maxLength(255)],
        updateOn: 'blur',
      },
    ],
    status: ['ACTIVE' as TenantStatus, Validators.required],
    maxAgents: [
      10,
      [Validators.required, Validators.min(1), Validators.max(500), Validators.pattern(/^\d+$/)],
    ],
    maxQueues: [
      5,
      [Validators.required, Validators.min(1), Validators.max(100), Validators.pattern(/^\d+$/)],
    ],
    maxCampaigns: [
      3,
      [Validators.required, Validators.min(1), Validators.max(100), Validators.pattern(/^\d+$/)],
    ],
    twilioPhoneNumber: ['', [Validators.pattern(/^\+[1-9]\d{6,14}$/)]],
    twilioStatusCallbackUrl: ['', [Validators.maxLength(500)]],
    aiAgentsEnabled: [false],
  });

  ngOnInit(): void {
    this.twilioConfigService
      .getTelephonyFeatures()
      .pipe(take(1), takeUntilDestroyed(this.destroyRef))
      .subscribe((f) => this.perTenantCallbackUrlEnabled.set(f.perTenantCallbackUrlEnabled));

    const t = this.tenant();

    // Ustawiamy async validator dopiero po poznaniu ID tenanta
    this.form
      .get('name')
      ?.addAsyncValidators(nameAvailabilityForUpdateValidator(this.tenantService, t.id));
    this.form.get('name')?.updateValueAndValidity();

    this.form.patchValue({
      name: t.name,
      status: t.status,
      maxAgents: t.config.max_agents ?? 10,
      maxQueues: t.config.max_queues ?? 5,
      maxCampaigns: t.config.max_campaigns ?? 3,
      twilioPhoneNumber: t.config.twilio_phone_number ?? '',
      twilioStatusCallbackUrl: t.config.twilio_status_callback_url ?? '',
      aiAgentsEnabled: t.aiAgentsEnabled,
    });
  }

  ngAfterViewInit(): void {
    const dialog = this.dialogRef()?.nativeElement;
    if (dialog && !dialog.open) {
      dialog.showModal();
    }
  }

  onEscapeKey(event: Event): void {
    // Let Escape reach the confirmation's native `cancel`; preventDefault here would swallow it.
    if (this.confirmingAiDisable() || this.confirmingMobileDiscard()) return;
    event.preventDefault();
    this.onCancel();
  }

  get nameCtrl() {
    return this.form.get('name')!;
  }

  get nameValidating(): boolean {
    return this.nameCtrl.pending;
  }

  get nameError(): string | null {
    const ctrl = this.nameCtrl;
    if (!ctrl.invalid || (!ctrl.dirty && !ctrl.touched)) return null;
    if (ctrl.hasError('required')) return 'Nazwa jest wymagana.';
    if (ctrl.hasError('minlength')) return 'Nazwa musi miec co najmniej 2 znaki.';
    if (ctrl.hasError('maxlength')) return 'Nazwa nie moze przekraczac 255 znakow.';
    if (ctrl.hasError('nameTaken')) return 'Ta nazwa jest juz zajeta.';
    return null;
  }

  get maxAgentsError(): string | null {
    const ctrl = this.form.get('maxAgents')!;
    if (!ctrl.invalid || (!ctrl.dirty && !ctrl.touched)) return null;
    if (ctrl.hasError('required')) return 'Pole jest wymagane.';
    if (ctrl.hasError('min')) return 'Minimalna wartosc to 1.';
    if (ctrl.hasError('max')) return 'Maksymalna wartosc to 500.';
    if (ctrl.hasError('pattern')) return 'Podaj liczbe calkowita.';
    return null;
  }

  get maxQueuesError(): string | null {
    const ctrl = this.form.get('maxQueues')!;
    if (!ctrl.invalid || (!ctrl.dirty && !ctrl.touched)) return null;
    if (ctrl.hasError('required')) return 'Pole jest wymagane.';
    if (ctrl.hasError('min')) return 'Minimalna wartosc to 1.';
    if (ctrl.hasError('max')) return 'Maksymalna wartosc to 100.';
    if (ctrl.hasError('pattern')) return 'Podaj liczbe calkowita.';
    return null;
  }

  get maxCampaignsError(): string | null {
    const ctrl = this.form.get('maxCampaigns')!;
    if (!ctrl.invalid || (!ctrl.dirty && !ctrl.touched)) return null;
    if (ctrl.hasError('required')) return 'Pole jest wymagane.';
    if (ctrl.hasError('min')) return 'Minimalna wartosc to 1.';
    if (ctrl.hasError('max')) return 'Maksymalna wartosc to 100.';
    if (ctrl.hasError('pattern')) return 'Podaj liczbe calkowita.';
    return null;
  }

  get isSaveDisabled(): boolean {
    return this.form.invalid || this.form.pending || this.submitting();
  }

  onSubmit(): void {
    this.form.markAllAsTouched();
    if (this.form.invalid || this.form.pending || this.submitting()) return;

    // Saving the tenant closes the modal, which would silently drop the mobile-app values.
    if (this.mobileSettings()?.hasUnsavedChanges()) {
      this.confirmingMobileDiscard.set(true);
      return;
    }
    this.confirmAiDisableOrSave();
  }

  onMobileDiscardConfirmed(): void {
    this.confirmingMobileDiscard.set(false);
    this.confirmAiDisableOrSave();
  }

  private confirmAiDisableOrSave(): void {
    if (this.tenant().aiAgentsEnabled && this.form.controls.aiAgentsEnabled.value === false) {
      this.confirmingAiDisable.set(true);
      return;
    }
    this.save();
  }

  onAiDisableConfirmed(): void {
    this.confirmingAiDisable.set(false);
    this.save();
  }

  onAiDisableCancelled(): void {
    this.confirmingAiDisable.set(false);
    this.form.controls.aiAgentsEnabled.setValue(true);
  }

  private save(): void {
    this.submitting.set(true);
    const raw = this.form.getRawValue();
    const tenantId = this.tenant().id;
    const aiAgentsEnabled = raw.aiAgentsEnabled === true;

    this.tenantService
      .updateTenant(tenantId, {
        name: raw.name!.trim(),
        status: raw.status as TenantStatus,
        limits: {
          max_agents: Number(raw.maxAgents),
          max_queues: Number(raw.maxQueues),
          max_campaigns: Number(raw.maxCampaigns),
        },
        // Sent only when changed, so a stale list row cannot overwrite another admin's change.
        ...(aiAgentsEnabled !== this.tenant().aiAgentsEnabled && { aiAgentsEnabled }),
      })
      .pipe(
        switchMap((updated) =>
          this.twilioConfigService
            .updateTwilioConfig(tenantId, {
              twilioPhoneNumber: raw.twilioPhoneNumber?.trim() || null,
              twilioStatusCallbackUrl: this.perTenantCallbackUrlEnabled()
                ? raw.twilioStatusCallbackUrl?.trim() || null
                : null,
            })
            .pipe(
              map(() => updated),
              catchError(() => {
                this.notifications.error(
                  'Tenant zaktualizowany, ale nie udalo sie zapisac konfiguracji Twilio.',
                );
                return of(updated);
              }),
            ),
        ),
        catchError(() => {
          this.submitting.set(false);
          this.notifications.error('Nie udalo sie zaktualizowac tenanta. Sprobuj ponownie.');
          return EMPTY;
        }),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((updated) => {
        this.submitting.set(false);
        this.notifications.success(`Tenant "${updated.name}" zostal zaktualizowany.`);
        this.saved.emit();
      });
  }

  get twilioPhoneNumberError(): string | null {
    const ctrl = this.form.get('twilioPhoneNumber')!;
    if (!ctrl.invalid || (!ctrl.dirty && !ctrl.touched)) return null;
    if (ctrl.hasError('pattern')) return 'Podaj numer w formacie E.164, np. +48123456789.';
    return null;
  }

  onCancel(): void {
    this.cancelled.emit();
  }
}
