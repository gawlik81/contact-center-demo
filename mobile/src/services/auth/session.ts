import { apiClient } from '@/services/api/client';
import { VoiceSession, createVoiceClient } from '@/services/voice';

import { SessionCleanup } from './session-cleanup';
import { voiceSessionLifecycle } from './session-lifecycle';
import { SessionManager } from './session-manager';
import { secureRefreshTokenStore } from './token-store';

/** The app's Voice client (mock until MOB-010) and its session side. */
export const voiceClient = createVoiceClient();
export const voiceSession = new VoiceSession(voiceClient);

/** Features register here what must be wiped when the session ends (MOB-008, MOB-016). */
export const sessionCleanup = new SessionCleanup();

/** The agent's session; `session.client` is the HTTP client of signed-in requests. */
export const session = new SessionManager({
  http: apiClient,
  store: secureRefreshTokenStore,
  lifecycle: voiceSessionLifecycle(voiceSession),
  cleanup: sessionCleanup,
});
