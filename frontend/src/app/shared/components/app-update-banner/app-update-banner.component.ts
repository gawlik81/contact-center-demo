import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { TranslocoPipe } from '@jsverse/transloco';
import { AppUpdateService } from '../../../core/services/app-update.service';

/** Non-blocking notice shown when an automatic reload cannot (or no longer should) happen. */
@Component({
  selector: 'cc-app-update-banner',
  imports: [TranslocoPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { role: 'status', 'aria-live': 'polite' },
  template: `
    @if (update.updateAvailable()) {
      <div class="banner">
        <p class="banner__text">
          {{
            (update.confirmingReload()
              ? 'common.appUpdate.confirmMessage'
              : 'common.appUpdate.message'
            ) | transloco
          }}
        </p>
        <button type="button" class="banner__action" (click)="update.requestReload()">
          {{
            (update.confirmingReload()
              ? 'common.appUpdate.confirmRefresh'
              : 'common.appUpdate.refresh'
            ) | transloco
          }}
        </button>
        <button
          type="button"
          class="banner__dismiss"
          [attr.aria-label]="
            (update.confirmingReload() ? 'common.appUpdate.cancel' : 'common.appUpdate.dismiss')
              | transloco
          "
          (click)="update.confirmingReload() ? update.cancelReload() : update.dismiss()"
        >
          <span aria-hidden="true">&times;</span>
        </button>
      </div>
    }
  `,
  styles: [
    `
      /* Bottom-left, width capped so it never reaches the toast stack (bottom-right, 22rem wide,
         1.5rem inset). Below 48rem toasts span the full width, so the banner moves to the top. */
      :host {
        position: fixed;
        bottom: 1.5rem;
        left: 1.5rem;
        z-index: 9998;
        width: min(36rem, calc(100vw - 25.5rem));
        pointer-events: none;
      }

      @media (max-width: 48rem) {
        :host {
          top: 1rem;
          bottom: auto;
          left: 1rem;
          width: calc(100vw - 2rem);
        }
      }

      .banner {
        display: flex;
        align-items: center;
        gap: 0.75rem;
        padding: 0.625rem 0.75rem 0.625rem 1rem;
        border-radius: var(--radius-md);
        border: 1px solid color-mix(in oklch, var(--warning) 45%, transparent);
        background: var(--warning-soft);
        color: var(--warning-text);
        box-shadow: var(--shadow-lg);
        font-size: 0.875rem;
        line-height: 1.4;
        pointer-events: all;
      }

      .banner__text {
        flex: 1;
        margin: 0;
        overflow-wrap: anywhere;
      }

      .banner__action {
        flex-shrink: 0;
        padding: 0.375rem 0.875rem;
        border: none;
        border-radius: var(--radius-sm);
        background: var(--accent);
        color: var(--accent-fg);
        font: inherit;
        font-weight: 600;
        cursor: pointer;
      }

      .banner__dismiss {
        flex-shrink: 0;
        min-width: 2rem;
        min-height: 2rem;
        border: none;
        border-radius: var(--radius-sm);
        background: none;
        color: inherit;
        font-size: 1.25rem;
        line-height: 1;
        cursor: pointer;
      }

      .banner__action:focus-visible,
      .banner__dismiss:focus-visible {
        outline: 2px solid currentColor;
        outline-offset: 2px;
      }
    `,
  ],
})
export class AppUpdateBannerComponent {
  protected readonly update = inject(AppUpdateService);
}
