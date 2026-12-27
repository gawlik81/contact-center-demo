import type { SessionState } from '@/services/auth/session-manager';
import type { VoiceClient } from '@/services/voice';

/**
 * No session, no calls (MOB-010, ADR-22): an incoming Voice invite that reaches the app while
 * nobody is signed in (signed out, refresh refused, an unfinished login) is rejected at once, as
 * the web softphone does without a session. Invites that arrived before JS ran (cold start from a
 * push) are read when the session state is known, and again whenever a session ends.
 *
 * This is the app's half: the server calls only the active device of a live session (ADR-18), so
 * after a remote sign-out the phone is no longer a target even when the local unregister failed.
 * A cold start rings natively before JS runs; the guard ends that ring as soon as it can. While
 * the session is being restored or the server is unreachable, invites are left alone (the
 * session may still be valid). Nothing is logged.
 */
export class NoSessionInviteGuard {
  private unsubscribers: (() => void)[] = [];
  private lastKind: SessionState['kind'] | null = null;

  constructor(
    private readonly voice: VoiceClient,
    private readonly session: {
      getState(): SessionState;
      subscribe(listener: () => void): () => void;
    },
  ) {}

  start(): void {
    if (this.unsubscribers.length > 0) return;
    this.unsubscribers = [
      this.voice.subscribe((event) => {
        if (event.type === 'invite' && this.withoutSession()) {
          void this.reject(event.invite.callSid);
        }
      }),
      this.session.subscribe(() => this.evaluate()),
    ];
    this.evaluate();
  }

  stop(): void {
    for (const unsubscribe of this.unsubscribers) unsubscribe();
    this.unsubscribers = [];
    this.lastKind = null;
  }

  /** Rejects every pending invite when the session state turned into "no session". */
  private evaluate(): void {
    const kind = this.session.getState().kind;
    const before = this.lastKind;
    this.lastKind = kind;
    if (kind === before || !this.withoutSession()) return;
    void this.rejectPending();
  }

  private withoutSession(): boolean {
    const kind = this.session.getState().kind;
    return kind === 'signedOut' || kind === 'pending';
  }

  private async rejectPending(): Promise<void> {
    let invites: { callSid: string }[] = [];
    try {
      invites = await this.voice.getPendingInvites();
    } catch {
      return;
    }
    if (!this.withoutSession()) return;
    await Promise.all(invites.map((invite) => this.reject(invite.callSid)));
  }

  private async reject(callSid: string): Promise<void> {
    try {
      await this.voice.rejectInvite(callSid);
    } catch {
      // SDK 1.9: rejects when the native invite is already gone (cancelled, answered).
    }
  }
}
