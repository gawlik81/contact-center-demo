import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  OnChanges,
  inject,
  input,
  signal,
} from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { TranslocoModule, TranslocoService } from '@jsverse/transloco';
import { Subscription, timeout } from 'rxjs';
import { VoicebotConfigService, VoicebotUsage } from '../../../services/voicebot-config.service';

export const USAGE_POLL_MS = 15_000;
export const USAGE_MAX_BACKOFF_MS = 5 * 60_000;
const USAGE_TIMEOUT_MS = 10_000;

/**
 * Usage of the concurrent-call limit (FE-194, BE-329). Polls only while the document is visible and
 * the card exists, never overlaps requests, and slows down on failures.
 *
 * A 401 jumps straight to the longest interval: with Redis fully down the backend answers 401 even
 * for a valid session, and every attempt then costs a token refresh in the auth interceptor (which
 * succeeds, so nobody is logged out).
 */
@Component({
  selector: 'app-voicebot-usage-card',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [TranslocoModule],
  templateUrl: './voicebot-usage-card.component.html',
  styleUrl: './voicebot-usage-card.component.scss',
})
export class VoicebotUsageCardComponent implements OnChanges {
  private readonly service = inject(VoicebotConfigService);
  private readonly transloco = inject(TranslocoService);

  /** The tenant may use AI agents; without it the card never calls the API. */
  readonly allowed = input.required<boolean>();
  /** Any change means the stored configuration changed: read again at once. */
  readonly refreshKey = input('');

  readonly usage = signal<VoicebotUsage | null>(null);
  readonly updatedAt = signal<Date | null>(null);
  readonly failed = signal(false);
  /** Spinner for a manual refresh only; background polls are silent. */
  readonly loading = signal(false);
  /** Spoken only after a manual refresh; announcing every poll would be noise. */
  readonly announcement = signal('');

  private timer: ReturnType<typeof setTimeout> | null = null;
  private request: Subscription | null = null;
  /** Not `request`: a synchronous answer settles before subscribe() returns the Subscription. */
  private inFlight = false;
  /** The running request answers a click: spinner and announcement. */
  private manual = false;
  private delay = USAGE_POLL_MS;
  private lastAttempt = 0;

  private readonly onVisibility = (): void => {
    if (document.visibilityState === 'hidden') {
      this.clearTimer();
    } else if (this.allowed() && !this.inFlight) {
      this.schedule(Math.max(0, this.lastAttempt + this.delay - Date.now()));
    }
  };

  constructor() {
    document.addEventListener('visibilitychange', this.onVisibility);
    inject(DestroyRef).onDestroy(() => {
      document.removeEventListener('visibilitychange', this.onVisibility);
      this.stop();
    });
  }

  ngOnChanges(): void {
    this.stop();
    this.delay = USAGE_POLL_MS;
    if (!this.allowed()) {
      this.usage.set(null);
      this.failed.set(false);
    } else {
      this.load(false);
    }
  }

  refresh(): void {
    if (!this.allowed()) return;
    this.announcement.set('');
    if (this.inFlight) {
      // A poll is already running: it becomes the answer to this click.
      this.manual = true;
      this.loading.set(true);
      return;
    }
    this.delay = USAGE_POLL_MS;
    this.load(true);
  }

  formatTime(date: Date): string {
    return date.toLocaleTimeString(this.transloco.getActiveLang());
  }

  formatNumber(value: number): string {
    return value.toLocaleString(this.transloco.getActiveLang());
  }

  private load(manual: boolean): void {
    this.clearTimer();
    // A hidden tab waits for the visibility handler (lastAttempt = 0 makes it load at once).
    if (!manual && document.visibilityState === 'hidden') {
      this.lastAttempt = 0;
      return;
    }
    this.lastAttempt = Date.now();
    this.inFlight = true;
    this.manual = manual;
    this.loading.set(manual);
    this.request = this.service
      .getUsage()
      .pipe(timeout(USAGE_TIMEOUT_MS))
      .subscribe({
        next: (usage) => {
          this.delay = USAGE_POLL_MS;
          this.usage.set(usage);
          this.updatedAt.set(new Date());
          this.failed.set(false);
          this.finish('voicebotConfig.usage.refreshed');
        },
        error: (err: unknown) => {
          const unauthorized = err instanceof HttpErrorResponse && err.status === 401;
          this.delay = unauthorized
            ? USAGE_MAX_BACKOFF_MS
            : Math.min(this.delay * 2, USAGE_MAX_BACKOFF_MS);
          this.failed.set(true);
          this.finish('voicebotConfig.usage.loadError');
        },
        // Completes without a value when the session ends (the interceptor returns EMPTY).
        complete: () => {
          if (!this.inFlight) return;
          this.inFlight = false;
          this.loading.set(false);
        },
      });
  }

  private finish(messageKey: string): void {
    this.inFlight = false;
    this.loading.set(false);
    if (this.manual) this.announcement.set(this.transloco.translate(messageKey));
    if (document.visibilityState !== 'hidden') this.schedule(this.delay);
  }

  private schedule(delay: number): void {
    this.clearTimer();
    this.timer = setTimeout(() => this.load(false), delay);
  }

  private clearTimer(): void {
    if (this.timer) clearTimeout(this.timer);
    this.timer = null;
  }

  private stop(): void {
    this.clearTimer();
    this.request?.unsubscribe();
    this.request = null;
    this.inFlight = false;
    this.loading.set(false);
  }
}
