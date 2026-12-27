import type { HttpClient } from '@/services/api';
import {
  bearer,
  issueMobileVoiceToken,
  unregisterDevice,
  type InstallationIdSource,
} from '@/services/mobile-device';
import type { VoiceSession } from '@/services/voice';

/**
 * True while the hook may still act on the device: no new session started on this phone and the
 * session manager has not given up on the hook (its timeout). Checked right before every call that
 * would hit a new session's binding (`voice.unregister`, `DELETE` of the device), MOB-010 S1.
 */
export type HookGate = () => boolean;

const always: HookGate = () => true;

/**
 * Device and Voice work at the end of a session (MOB-006 steps 6 and 7, MOB-010).
 */
export interface SessionLifecycle {
  /**
   * Conscious sign-out, before `POST /api/auth/logout`, in the background after the state changed.
   * `accessToken` is valid, or null when none could be obtained (server unreachable or refresh
   * refused: then only local state can be dropped).
   */
  onSigningOut(accessToken: string | null, isCurrent?: HookGate): Promise<void>;
  /**
   * The server refused the refresh (step 6): there is no valid access token, so no `/logout` and
   * no `DELETE` of the device. A revoked or expired family already made the device invalid on
   * the server (ADR-18): it no longer calls the phone. Runs in the background after the state
   * changed.
   */
  onSessionRejected(isCurrent?: HookGate): Promise<void>;
}

/** MOB-006 default: best-effort `voice.unregister` with the last known Voice token, if any. */
export function voiceSessionLifecycle(voice: VoiceSession): SessionLifecycle {
  return {
    onSigningOut: async (_accessToken, isCurrent = always) => {
      if (isCurrent()) await voice.unregisterBestEffort();
    },
    onSessionRejected: async (isCurrent = always) => {
      if (isCurrent()) await voice.unregisterBestEffort();
    },
  };
}

export interface DeviceSessionLifecycleOptions {
  /** The anonymous API client: the session is already over locally, the token is passed in. */
  http: HttpClient;
  voice: VoiceSession;
  installationId: InstallationIdSource;
  /**
   * Per request. The hook's worst case is 2 requests + the Voice unregister (its own 5 s + 5 s
   * waiting for a register in flight): keep the session manager's hook timeout above it.
   */
  requestTimeoutMs?: number;
}

/**
 * MOB-010. Conscious sign-out with a valid access token: a FRESH Voice token right before
 * `voice.unregister` (with an expired one the SDK reports success and the push binding stays,
 * spike W0), then `DELETE` of the device (also when the unregister failed: the server stops
 * calling the phone either way, ADR-18). Without an access token, or when no fresh token comes,
 * the last known token is used while it is valid. The unregister result is never taken as proof.
 * A rejected refresh (step 6) can only do the latter.
 */
export function deviceSessionLifecycle(options: DeviceSessionLifecycleOptions): SessionLifecycle {
  const { http, voice, installationId, requestTimeoutMs = 3_000 } = options;
  return {
    onSigningOut: async (accessToken, isCurrent = always) => {
      if (accessToken === null) {
        if (isCurrent()) await voice.unregisterBestEffort();
        return;
      }
      const id = await installationId.get();
      const auth = bearer(accessToken, requestTimeoutMs);
      let fresh: string | null = null;
      try {
        const issued = await issueMobileVoiceToken(http, id, auth);
        fresh = typeof issued?.token === 'string' && issued.token !== '' ? issued.token : null;
      } catch {
        // No device on the server (never registered, revoked) or no answer: the last token below.
      }
      // A new session on this phone (same installation, same FCM binding) may have registered
      // meanwhile: unregistering or deleting now would silence it (S1).
      if (!isCurrent()) return;
      if (fresh) await voice.unregisterWith(fresh);
      else await voice.unregisterBestEffort();
      if (!isCurrent()) return;
      try {
        await unregisterDevice(http, id, auth);
      } catch {
        // Best effort: `/logout` follows and the dead family invalidates the device (ADR-18).
      }
    },
    onSessionRejected: async (isCurrent = always) => {
      if (isCurrent()) await voice.unregisterBestEffort();
    },
  };
}
