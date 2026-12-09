import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  AfterViewInit,
  inject,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { TranslocoModule, TranslocoService } from '@jsverse/transloco';
import { copyToClipboard } from './copy-to-clipboard';

/**
 * Shows a freshly rotated tool secret exactly once. The secret lives only in the `secret` input of
 * this short-lived component (the parent drops it when `closed` fires); nothing is persisted and the
 * dialog cannot be dismissed by accident (Esc and backdrop clicks are ignored): the administrator
 * closes it with the explicit button after copying.
 */
@Component({
  selector: 'app-voicebot-tool-secret-dialog',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [TranslocoModule],
  template: `
    <dialog
      #dialogEl
      class="secret-dialog"
      aria-labelledby="secret-dialog-title"
      aria-describedby="secret-dialog-warning"
      (cancel)="$event.preventDefault()"
      (close)="onNativeClose()"
    >
      <h2 id="secret-dialog-title" class="secret-dialog__title">
        {{ 'voicebotConfig.secretDialog.title' | transloco }}
      </h2>
      <p id="secret-dialog-warning" class="secret-dialog__warning" role="note">
        {{ 'voicebotConfig.secretDialog.warning' | transloco }}
      </p>
      <label class="secret-dialog__label" for="secret-dialog-value">
        {{ 'voicebotConfig.secretDialog.valueLabel' | transloco }}
      </label>
      <div class="secret-dialog__row">
        <input
          #valueEl
          id="secret-dialog-value"
          class="secret-dialog__value"
          type="text"
          readonly
          autocomplete="off"
          spellcheck="false"
          [value]="secret()"
          (focus)="valueEl.select()"
        />
        <button type="button" class="btn btn-outline" (click)="copy()">
          {{ 'voicebotConfig.copy' | transloco }}
        </button>
      </div>
      @if (headerName()) {
        <p class="secret-dialog__hint">
          {{ 'voicebotConfig.secretDialog.headerHint' | transloco: { header: headerName() } }}
        </p>
      }
      @if (previousValidUntil()) {
        <p class="secret-dialog__hint">
          {{
            'voicebotConfig.secretDialog.previousHint'
              | transloco: { until: formatDateTime(previousValidUntil()) }
          }}
        </p>
      }
      <p class="sr-only" role="status" aria-live="polite">{{ announcement() }}</p>
      @if (copyFailed()) {
        <p class="secret-dialog__error" role="alert">
          {{ 'voicebotConfig.copyFailed' | transloco }}
        </p>
      }
      <div class="secret-dialog__actions">
        <button type="button" class="btn btn-primary" (click)="closed.emit()">
          {{ 'voicebotConfig.secretDialog.done' | transloco }}
        </button>
      </div>
    </dialog>
  `,
  styleUrl: './voicebot-tool-secret-dialog.component.scss',
})
export class VoicebotToolSecretDialogComponent implements AfterViewInit {
  readonly secret = input.required<string>();
  readonly headerName = input<string | null>(null);
  readonly previousValidUntil = input<string | null>(null);
  readonly closed = output<void>();

  private readonly transloco = inject(TranslocoService);

  readonly announcement = signal('');
  readonly copyFailed = signal(false);

  private readonly dialogRef = viewChild.required<ElementRef<HTMLDialogElement>>('dialogEl');

  ngAfterViewInit(): void {
    const dialog = this.dialogRef().nativeElement;
    if (typeof dialog.showModal === 'function') dialog.showModal();
    // The value is the first thing the administrator needs; selecting it makes manual copy one keystroke.
    dialog.querySelector<HTMLInputElement>('#secret-dialog-value')?.focus();
  }

  /**
   * The browser can close a modal dialog natively (a repeated Esc, a platform close request) even
   * though `cancel` is prevented. The secret must not survive that: tell the parent to drop it.
   */
  onNativeClose(): void {
    this.closed.emit();
  }

  async copy(): Promise<void> {
    const ok = await copyToClipboard(this.secret());
    this.copyFailed.set(!ok);
    // Clear first so a repeated copy is announced again by the live region.
    this.announcement.set('');
    queueMicrotask(() =>
      this.announcement.set(ok ? this.transloco.translate('voicebotConfig.copied') : ''),
    );
  }

  formatDateTime(iso: string | null): string {
    return iso ? new Date(iso).toLocaleString(this.transloco.getActiveLang()) : '';
  }
}
