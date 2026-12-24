import type { VoiceSession } from '@/services/voice';

/**
 * Device and Voice work at the end of a session (MOB-006 steps 6 and 7). MOB-010 replaces the
 * default with: a fresh Voice token + `voice.unregister` + `DELETE` of the device on sign-out.
 */
export interface SessionLifecycle {
  /**
   * Conscious sign-out, before `POST /api/auth/logout`, in the background after the state changed.
   * `accessToken` is valid, or null when none could be obtained (server unreachable or refresh
   * refused: then only local state can be dropped).
   */
  onSigningOut(accessToken: string | null): Promise<void>;
  /**
   * The server refused the refresh (step 6): there is no valid access token, so no `/logout` and
   * no `DELETE` of the device. When the family was revoked or expired the server already dropped
   * the device (ADR-18); when the app only lost a rotated token (answer lost, retry refused: CR
   * MOB-006 M1) the family and the device binding stay alive on the server until they expire.
   * BE-406 (rotation grace window, before MOB-010) closes that gap. Runs in the background after
   * the state changed.
   */
  onSessionRejected(): Promise<void>;
}

/** MOB-006 default: best-effort `voice.unregister` with the last known Voice token, if any. */
export function voiceSessionLifecycle(voice: VoiceSession): SessionLifecycle {
  return {
    onSigningOut: async () => {
      await voice.unregisterBestEffort();
    },
    onSessionRejected: async () => {
      await voice.unregisterBestEffort();
    },
  };
}
