import { DestroyRef, signal } from '@angular/core';

/**
 * Dialing pause after a 503 AGENT_LOCK_TIMEOUT (Retry-After). Shared by the agent panel and the
 * campaign contacts screen. Deadline-based (background tabs throttle timers); the timer is cleared
 * on destroy and `start()` is a no-op afterwards. Only pauses the UI: it never triggers a call.
 */
export class DialCooldown {
  private readonly _seconds = signal(0);
  readonly seconds = this._seconds.asReadonly();
  private timer: ReturnType<typeof setInterval> | null = null;
  private destroyed = false;

  constructor(destroyRef: DestroyRef) {
    destroyRef.onDestroy(() => {
      this.destroyed = true;
      this.clear();
    });
  }

  start(seconds: number): void {
    if (this.destroyed) return;
    this.clear();
    const deadline = Date.now() + seconds * 1000;
    const update = (): void => {
      const left = Math.max(Math.ceil((deadline - Date.now()) / 1000), 0);
      this._seconds.set(left);
      if (left === 0) this.clear();
    };
    this._seconds.set(seconds);
    this.timer = setInterval(update, 500);
  }

  private clear(): void {
    if (this.timer !== null) {
      clearInterval(this.timer);
      this.timer = null;
    }
  }
}
