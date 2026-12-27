import { apiClient } from '@/services/api/client';
import { installationId } from '@/services/mobile-device';
import { VoiceSession, createVoiceClient } from '@/services/voice';

import { RevocationQueue } from './revocation-queue';
import { SessionCleanup } from './session-cleanup';
import { deviceSessionLifecycle } from './session-lifecycle';
import { SessionManager } from './session-manager';
import { secureRefreshTokenStore } from './token-store';

/** The app's Voice client (Twilio Voice SDK on Android, MOB-010) and its session side. */
export const voiceClient = createVoiceClient();
export const voiceSession = new VoiceSession(voiceClient);

/** Features register here what must be wiped when the session ends (MOB-008, MOB-016). */
export const sessionCleanup = new SessionCleanup();

/** Offline sign-outs closed on the server later (MOB-010). */
export const revocations = new RevocationQueue(apiClient);

/** The agent's session; `session.client` is the HTTP client of signed-in requests. */
export const session = new SessionManager({
  http: apiClient,
  store: secureRefreshTokenStore,
  lifecycle: deviceSessionLifecycle({ http: apiClient, voice: voiceSession, installationId }),
  cleanup: sessionCleanup,
  revocations,
  // Above the device hook's worst case on a weak network (MOB-010): Voice token 3 s + a register
  // in flight 5 s + unregister 5 s + DELETE of the device 3 s. When it gives up anyway, the hook's
  // gate closes and nothing more of it reaches the device.
  hookTimeoutMs: 17_000,
});
