import type { VoiceClient } from './voice-client';

/** What a best-effort unregister did. Never proof that the push binding is gone (ADR-22). */
export type VoiceUnregisterResult = 'unregistered' | 'skipped' | 'failed';

/**
 * The Voice side of the session: the last Voice token the app got and the best-effort unregister
 * when the session ends (MOB-006 steps 6 and 7). MOB-010 sets the token after `register()`; until
 * then nothing is registered and the unregister is skipped.
 *
 * The token is a secret: memory only, never logged.
 */
export class VoiceSession {
  private token: { value: string; expiresAt: number } | null = null;

  constructor(
    private readonly voice: VoiceClient,
    private readonly now: () => number = Date.now,
    private readonly timeoutMs = 5_000,
  ) {}

  /** Remember the token the device was registered with (`expiresAt`: epoch ms). */
  remember(voiceToken: string, expiresAt: number): void {
    this.token = { value: voiceToken, expiresAt };
  }

  forget(): void {
    this.token = null;
  }

  /**
   * `voice.unregister` with the last known token while it is still valid; otherwise only the local
   * state is dropped. Errors and a hanging SDK are swallowed: they must never block the end of a
   * session. The server stops calling the device once its refresh family is revoked or expired
   * (ADR-18). It is NOT revoked when the app only lost its token (a refresh answer lost after the
   * server rotated, then 401 on the retry: CR MOB-006 M1, until BE-406 adds a rotation grace window): the
   * binding then lives until the family expires, so this unregister is the only cleanup.
   */
  async unregisterBestEffort(): Promise<VoiceUnregisterResult> {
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
