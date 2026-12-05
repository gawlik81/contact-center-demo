import { DOCUMENT, Location } from '@angular/common';
import { DestroyRef, inject, Injectable, InjectionToken, Injector, signal } from '@angular/core';
import { isChunkLoadError } from '../chunk-load-error';
import { LoggingService } from './logging.service';

/** Reloads the page; `url` (app-relative path) is the navigation target to land on. Test seam. */
export type PageReloader = (url?: string) => void;

export const PAGE_RELOADER = new InjectionToken<PageReloader>('PAGE_RELOADER', {
  providedIn: 'root',
  factory: () => (url?: string) => {
    // Only same-origin app paths are assigned; anything else (absolute or protocol-relative
    // URLs) degrades to a plain reload so a crafted URL can never navigate away.
    if (url && url.startsWith('/') && !url.startsWith('//')) {
      window.location.assign(url);
    } else {
      window.location.reload();
    }
  },
});

export type ReloadGuardStorage = Pick<Storage, 'getItem' | 'setItem'>;

/** `sessionStorage`, or null when the browser denies access (privacy mode, sandboxed iframe). */
export const RELOAD_GUARD_STORAGE = new InjectionToken<ReloadGuardStorage | null>(
  'RELOAD_GUARD_STORAGE',
  {
    providedIn: 'root',
    factory: () => {
      try {
        return window.sessionStorage;
      } catch {
        return null;
      }
    },
  },
);

/** Predicate returning true while an automatic reload would be harmful (e.g. a live voice call). */
export type ReloadBlocker = () => boolean;

/** Provided by the app (features stay out of core). Defaults to "nothing blocks a reload". */
export const RELOAD_BLOCKERS = new InjectionToken<readonly ReloadBlocker[]>('RELOAD_BLOCKERS', {
  providedIn: 'root',
  factory: () => [],
});

export const RELOAD_GUARD_KEY = 'cc.chunkReload.attemptedAt';
/** A second chunk failure within this window after an automatic reload shows the banner instead. */
export const RELOAD_GUARD_WINDOW_MS = 2 * 60 * 1000;

/** The confirmation prompt expires, so a stale warning never outlives the situation. */
export const CONFIRM_TTL_MS = 10_000;
/** Clicks within this time after the prompt appeared are ignored (double-click guard). */
export const CONFIRM_ARM_DELAY_MS = 500;

const LOGGER = 'AppUpdateService';

/**
 * Recovers from a stale build (lazy chunk removed by a redeploy). One automatic reload per guard
 * window; any further failure surfaces a non-blocking "new version available" banner.
 *
 * Single entry point for both the router (knows the target URL) and the global ErrorHandler
 * (catches `import()` outside the router). The same error object reaches both, so it is handled
 * once and logged once.
 */
@Injectable({ providedIn: 'root' })
export class AppUpdateService {
  private readonly injector = inject(Injector);
  private readonly doc = inject(DOCUMENT);
  private readonly location = inject(Location);
  private readonly reloader = inject(PAGE_RELOADER);
  private readonly storage = inject(RELOAD_GUARD_STORAGE);
  private readonly blockers = inject(RELOAD_BLOCKERS);

  private readonly _updateAvailable = signal(false);
  /** True when the user must refresh manually (guard tripped, dirty form or no storage). */
  readonly updateAvailable = this._updateAvailable.asReadonly();

  private readonly _confirmingReload = signal(false);
  /** True after "Refresh" was clicked while a reload would lose a call or unsaved input. */
  readonly confirmingReload = this._confirmingReload.asReadonly();

  private confirmTimer: ReturnType<typeof setTimeout> | null = null;
  private confirmEnteredAt = 0;
  /** Contenteditable hosts the user actually typed in (prefilled quotes alone do not count). */
  private readonly editedEditors = new WeakSet<Element>();

  private lastHandled: unknown;
  /** Set once a reload was triggered: parallel chunk failures of the dying page stay silent. */
  private reloading = false;
  private targetUrl: string | undefined;

  /** Returns true when `error` is a chunk-load failure (handled here, caller must not log it). */
  handleChunkLoadError(error: unknown, targetUrl?: string): boolean {
    if (!isChunkLoadError(error)) return false;
    if (this.reloading) return true;
    if (Object.is(this.lastHandled, error)) return true;
    this.lastHandled = error;
    this.targetUrl = targetUrl ? this.location.prepareExternalUrl(targetUrl) : undefined;

    // R2: an automatic reload would discard unsaved input, so ask the user instead.
    if (this.isReloadBlocked()) {
      this.showBanner('live call in progress', error);
    } else if (this.hasUnsavedInput()) {
      this.showBanner('dirty form on page', error);
    } else if (!this.tryAcquireReloadSlot()) {
      this.showBanner('automatic reload already attempted or unavailable', error);
    } else {
      this.logger.warn('Chunk load failed - reloading once to pick up the new build', LOGGER);
      this.reloading = true;
      this.reloader(this.targetUrl);
    }
    return true;
  }

  /** Banner action: reload to the failed navigation target when known (no confirmation). */
  reload(): void {
    this.reloader(this.targetUrl);
  }

  /**
   * Banner "Refresh" click. A reload would drop a live call or unsaved input, so a click while that
   * holds only asks for confirmation (`confirmingReload`, expires after CONFIRM_TTL_MS); the next
   * deliberate click reloads. The blockers are re-evaluated on every click: if nothing would be
   * lost any more (call ended, form saved) it reloads at once without the warning. Clicks right
   * after the prompt appeared are ignored so a double click cannot confirm by reflex.
   */
  requestReload(): void {
    if (!this.isReloadBlocked() && !this.hasUnsavedInput()) {
      this.reload();
      return;
    }
    if (!this._confirmingReload()) {
      this._confirmingReload.set(true);
      this.confirmEnteredAt = Date.now();
      this.confirmTimer = setTimeout(() => this.cancelReload(), CONFIRM_TTL_MS);
      return;
    }
    if (Date.now() - this.confirmEnteredAt < CONFIRM_ARM_DELAY_MS) return;
    this.reload();
  }

  /** Leaves the confirmation state; the banner stays and offers "Refresh" again. */
  cancelReload(): void {
    if (this.confirmTimer !== null) {
      clearTimeout(this.confirmTimer);
      this.confirmTimer = null;
    }
    this._confirmingReload.set(false);
  }

  dismiss(): void {
    this._updateAvailable.set(false);
    this.cancelReload();
  }

  constructor() {
    // Remember editors the user typed in (the service is created at bootstrap by the ErrorHandler).
    const onInput = (event: Event): void => {
      const host = (event.target as Element | null)?.closest?.('[contenteditable]');
      if (host) this.editedEditors.add(host);
    };
    this.doc.addEventListener('input', onInput, true);
    inject(DestroyRef).onDestroy(() => {
      this.doc.removeEventListener('input', onInput, true);
      this.cancelReload();
    });
  }

  private get logger(): LoggingService {
    return this.injector.get(LoggingService);
  }

  private showBanner(reason: string, error: unknown): void {
    this._updateAvailable.set(true);
    const err = error instanceof Error ? error : new Error(String(error));
    this.logger.error(`Chunk load failed, manual refresh required (${reason})`, LOGGER, err);
  }

  /** A reload would drop a live call; a throwing blocker is treated as blocking (fail safe). */
  private isReloadBlocked(): boolean {
    return this.blockers.some((blocker) => {
      try {
        return blocker();
      } catch {
        return true;
      }
    });
  }

  /**
   * R2 heuristic, intentionally narrow (DOM only): a `<form>` or standalone control marked
   * `ng-dirty` (search boxes, `type=search`, are ignored), or a non-empty contenteditable editor
   * the user has typed in. A prefilled quote does not block, and neither does a draft restored
   * programmatically without an `input` event (deliberate trade-off). There is no per-element
   * opt-out: list filters bound to Forms controls can still count as dirty, which only downgrades
   * the automatic reload to the banner. Signal/store-held state and closed-but-rendered dialogs
   * are NOT covered; code that owns such state should register a predicate via RELOAD_BLOCKERS
   * (the extension point). The heuristic errs on the safe side.
   */
  private hasUnsavedInput(): boolean {
    const dirty = this.doc.querySelector(
      'form.ng-dirty, input.ng-dirty:not([type="search"]), textarea.ng-dirty, select.ng-dirty',
    );
    if (dirty) return true;
    const editors = this.doc.querySelectorAll('[contenteditable]:not([contenteditable="false"])');
    return Array.from(editors).some(
      (el) => this.editedEditors.has(el) && (el.textContent ?? '').trim().length > 0,
    );
  }

  /** Records the attempt; false when a reload happened recently or storage is unusable. */
  private tryAcquireReloadSlot(): boolean {
    if (!this.storage) return false;
    try {
      const now = Date.now();
      const previous = Number(this.storage.getItem(RELOAD_GUARD_KEY));
      if (Number.isFinite(previous) && previous > 0 && now - previous < RELOAD_GUARD_WINDOW_MS) {
        return false;
      }
      this.storage.setItem(RELOAD_GUARD_KEY, String(now));
      return true;
    } catch {
      return false;
    }
  }
}
