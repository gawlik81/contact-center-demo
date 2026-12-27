import type { VoiceClient } from './voice-client';

/** What a best-effort unregister did. Never proof that the push binding is gone (ADR-22). */
export type VoiceUnregisterResult = 'unregistered' | 'skipped' | 'failed';

/**
 * The Voice side of the session: the last Voice token the device was registered with and the
 * best-effort unregister when the session ends (MOB-006 steps 6 and 7). The registration store
 * (MOB-010) sets the token after `register()`.
 *
 * The token is a secret: memory only, never logged.
 */
export class VoiceSession {
  private token: { value: string; expiresAt: number } | null = null;
  /** A `register()` the SDK is still running: an unregister waits for it (see `register`). */
  private registering: Promise<void> | null = null;

  constructor(
    private readonly voice: VoiceClient,
    private readonly now: () => number = Date.now,
    private readonly timeoutMs = 5_000,
  ) {}

  /** Remember the token the device was registered with (`expiresAt`: epoch ms). */
  remember(voiceToken: string, expiresAt: number): void {
    this.token = { value: voiceToken, expiresAt };
  }

  /**
   * `voice.register(voiceToken)`, remembering the token on success. An SDK call cannot be
   * cancelled, so an unregister that starts meanwhile (the session ended) waits for it first and
   * then uses this token: otherwise the late register would re-create the push binding right
   * after it was removed.
   */
  async register(voiceToken: string, expiresAt: number): Promise<void> {
    const run = this.voice.register(voiceToken).then(() => this.remember(voiceToken, expiresAt));
    const tracked = run.then(
      () => undefined,
      () => undefined,
    );
    this.registering = tracked;
    void tracked.then(() => {
      if (this.registering === tracked) this.registering = null;
    });
    await run;
  }

  forget(): void {
    this.token = null;
  }

  /** The remembered token while it stays valid for at least `minValidityMs`, else null. */
  validToken(minValidityMs = 0): string | null {
    const token = this.token;
    return token && token.expiresAt - minValidityMs > this.now() ? token.value : null;
  }

  /** Epoch ms when the remembered token expires, or null. */
  expiresAt(): number | null {
    return this.token?.expiresAt ?? null;
  }

  /**
   * `voice.unregister` with `voiceToken` (a fresh one fetched right before, MOB-010 step 7);
   * forgets the remembered token either way. Never rejects; a hanging SDK times out. The result
   * is not proof that the push binding is gone (ADR-22).
   */
  async unregisterWith(voiceToken: string): Promise<VoiceUnregisterResult> {
    await this.registerSettled();
    this.token = null;
    try {
      await withTimeout(this.voice.unregister(voiceToken), this.timeoutMs);
      return 'unregistered';
    } catch {
      return 'failed';
    }
  }

  /**
   * `voice.unregister` with the last known token while it is still valid; otherwise only the local
   * state is dropped. Errors and a hanging SDK are swallowed: they must never block the end of a
   * session. The server stops calling the device once its refresh family is revoked or expired
   * (ADR-18), whatever this unregister did; the rotation grace window (BE-406) keeps a lost refresh
   * answer from ending a live family. With an EXPIRED token the SDK reports success and the binding
   * stays (spike W0), so an expired token is not even tried.
   */
  async unregisterBestEffort(): Promise<VoiceUnregisterResult> {
    await this.registerSettled();
    const token = this.token;
    this.token = null;
    if (!token || token.expiresAt <= this.now()) return 'skipped';
    try {
      await withTimeout(this.voice.unregister(token.value), this.timeoutMs);
      return 'unregistered';
    } catch {
      return 'failed';
    }
  }

  /** Waits (bounded) for a register in flight; never rejects. */
  private async registerSettled(): Promise<void> {
    const registering = this.registering;
    if (!registering) return;
    try {
      await withTimeout(registering, this.timeoutMs);
    } catch {
      // A hanging SDK call: go on, the end of the session must not wait for it.
    }
  }
}

/** Rejects when `promise` does not settle within `ms`; the timer never outlives it. */
export function withTimeout<T>(promise: Promise<T>, ms: number): Promise<T> {
  return new Promise<T>((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error(`Timed out after ${ms} ms`)), ms);
    promise.then(
      (value) => {
        clearTimeout(timer);
        resolve(value);
      },
      (error: unknown) => {
        clearTimeout(timer);
        reject(error instanceof Error ? error : new Error(String(error)));
      },
    );
  });
}
