import { HttpErrorResponse } from '@angular/common/http';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  OnInit,
  computed,
  inject,
  input,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import {
  AbstractControl,
  FormControl,
  FormGroup,
  ReactiveFormsModule,
  ValidationErrors,
  Validators,
} from '@angular/forms';
import { TranslocoModule, TranslocoService } from '@jsverse/transloco';
import { usableServerText } from '../../../core/interceptors/error-handler.interceptor';
import { NotificationService } from '../../../core/services/notification.service';
import { MobileAppSettingField, MobileAppSettings } from '../tenant.model';
import { TenantService } from '../tenant.service';

interface SettingRow {
  field: MobileAppSettingField;
  /** i18n sub-key under `mobileApp` and DOM id suffix. */
  key: 'ring' | 'silence' | 'afterContact';
  unit: 's' | 'min';
  min: number;
  max: number;
  form: FormGroup<{ value: FormControl<number | null> }>;
  saved: ReturnType<typeof signal<number | null>>;
  saving: ReturnType<typeof signal<boolean>>;
  /** Server or transport error of the last save; cleared when the value is edited. */
  error: ReturnType<typeof signal<{ text?: string; key?: string } | null>>;
}

function integer(control: AbstractControl): ValidationErrors | null {
  return control.value === null || Number.isInteger(control.value) ? null : { integer: true };
}

function createRow(
  field: MobileAppSettingField,
  key: SettingRow['key'],
  unit: SettingRow['unit'],
  min: number,
  max: number,
): SettingRow {
  return {
    field,
    key,
    unit,
    min,
    max,
    form: new FormGroup({
      value: new FormControl<number | null>(null, [
        Validators.required,
        Validators.min(min),
        Validators.max(max),
        integer,
      ]),
    }),
    saved: signal<number | null>(null),
    saving: signal(false),
    error: signal(null),
  };
}

/**
 * Per-tenant mobile-app settings (FE-219): ADMIN for the own tenant, SUPER_ADMIN for any.
 * Every setting is saved on its own, through its own endpoint.
 */
@Component({
  selector: 'app-mobile-app-settings',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, TranslocoModule],
  templateUrl: './mobile-app-settings.component.html',
  styleUrl: './mobile-app-settings.component.scss',
})
export class MobileAppSettingsComponent implements OnInit {
  private readonly tenantService = inject(TenantService);
  private readonly notifications = inject(NotificationService);
  private readonly transloco = inject(TranslocoService);
  private readonly destroyRef = inject(DestroyRef);

  readonly tenantId = input.required<string>();
  /** Say that the app is off instead of rendering nothing (the standalone settings page). */
  readonly showDisabledNotice = input(false);
  /** Off when the host page already carries the heading. */
  readonly showTitle = input(true);
  /** The host is writing the same tenant row, so no setting may be saved meanwhile. */
  readonly locked = input(false);

  readonly state = signal<'loading' | 'ready' | 'disabled' | 'error'>('loading');
  readonly loadErrorKey = signal('mobileApp.errors.load');

  readonly rows: SettingRow[] = [
    createRow('mobileRingTimeoutSeconds', 'ring', 's', 10, 60),
    createRow('mobilePresenceMaxSilenceMinutes', 'silence', 'min', 15, 1440),
    createRow('mobileAfterContactSeconds', 'afterContact', 's', 0, 600),
  ];

  /**
   * One save at a time across all rows: the backend rewrites the whole tenant row, so overlapping
   * PATCHes could revert each other.
   */
  readonly busy = computed(() => this.locked() || this.rows.some((row) => row.saving()));

  /** A typed or in-flight value that would be lost if the component were destroyed now. */
  hasUnsavedChanges(): boolean {
    return (
      this.state() === 'ready' && this.rows.some((row) => row.saving() || !this.isUnchanged(row))
    );
  }

  ngOnInit(): void {
    for (const row of this.rows) {
      row.form.controls.value.valueChanges
        .pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe(() => row.error.set(null));
    }
    this.load();
  }

  load(): void {
    this.state.set('loading');
    this.tenantService
      .getMobileAppSettings(this.tenantId())
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (settings) => this.apply(settings),
        error: (error: HttpErrorResponse) => {
          this.loadErrorKey.set(this.transportErrorKey(error) ?? 'mobileApp.errors.load');
          this.state.set('error');
        },
      });
  }

  save(row: SettingRow): void {
    const control = row.form.controls.value;
    control.markAsTouched();
    const value = control.value;
    if (control.invalid || value === null || value === row.saved() || this.busy()) return;

    row.saving.set(true);
    row.error.set(null);
    this.tenantService
      .updateMobileAppSetting(this.tenantId(), row.field, value)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (settings) => {
          row.saving.set(false);
          row.saved.set(settings[row.field]);
          // A value typed while the request was in flight stays in the field.
          if (control.value === value) row.form.reset({ value: settings[row.field] });
          this.notifications.success(this.transloco.translate(`mobileApp.${row.key}.saved`));
        },
        error: (error: HttpErrorResponse) => {
          row.saving.set(false);
          // A 422 is about the sent value; do not pin it on one typed meanwhile.
          if (error.status === 422 && control.value !== value) return;
          row.error.set(this.describeSaveError(error, row.field));
        },
      });
  }

  isInvalid(row: SettingRow): boolean {
    const control = row.form.controls.value;
    return control.invalid && (control.dirty || control.touched);
  }

  isUnchanged(row: SettingRow): boolean {
    return row.form.controls.value.value === row.saved();
  }

  /** Readable form of a valid value, e.g. 480 min as "8 h"; null when it adds nothing. */
  preview(row: SettingRow): { key: string; params?: Record<string, number> } | null {
    const control = row.form.controls.value;
    const value = control.value;
    if (control.invalid || value === null) return null;
    if (row.field === 'mobileAfterContactSeconds' && value === 0) {
      return { key: 'mobileApp.afterContact.immediately' };
    }
    const size = 60;
    if (value < size) return null;
    const whole = Math.floor(value / size);
    const rest = value % size;
    const unit = row.unit === 'min' ? 'hours' : 'minutes';
    return rest === 0
      ? { key: `mobileApp.duration.${unit}`, params: { whole } }
      : { key: `mobileApp.duration.${unit}Rest`, params: { whole, rest } };
  }

  private apply(settings: MobileAppSettings): void {
    if (!settings.mobileAppEnabled) {
      this.state.set('disabled');
      return;
    }
    for (const row of this.rows) {
      row.saved.set(settings[row.field]);
      row.form.reset({ value: settings[row.field] });
    }
    this.state.set('ready');
  }

  private transportErrorKey(error: HttpErrorResponse): string | null {
    if (error.status === 0) return 'common.errorNetwork';
    if (error.status === 403) return 'common.errorForbidden';
    return null;
  }

  private describeSaveError(
    error: HttpErrorResponse,
    field: MobileAppSettingField,
  ): { text?: string; key?: string } {
    if (error.status === 422) {
      const body = error.error as { errors?: Record<string, unknown>; detail?: unknown } | null;
      const text = usableServerText(body?.errors?.[field]) ?? usableServerText(body?.detail);
      return text ? { text } : { key: 'mobileApp.errors.rejected' };
    }
    return { key: this.transportErrorKey(error) ?? 'mobileApp.errors.save' };
  }
}
