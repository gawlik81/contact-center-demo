import { Platform } from 'react-native';

import { agentStatus } from '@/features/status/agent-status';
import { session, sessionCleanup, voiceClient, voiceSession } from '@/services/auth/session';
import { deviceRegistration, installationId } from '@/services/mobile-device';
import { reactNativeAppState, reactNativeNetwork, realtime } from '@/services/realtime/realtime';

import { androidCallPermissions, grantedCallPermissions } from './call-permissions';
import { NoSessionInviteGuard } from './invite-guard';
import { PresenceHeartbeat } from './presence-heartbeat';
import { VoiceRegistrationStore } from './voice-registration-store';

/** The phone's voice channel (MOB-010); started and stopped by the root layout. */
export const voiceRegistration = new VoiceRegistrationStore({
  http: () => session.client,
  session,
  voiceSession,
  installationId,
  device: deviceRegistration,
  permissions: Platform.OS === 'android' ? androidCallPermissions() : grantedCallPermissions,
  realtime,
  appState: reactNativeAppState,
  network: reactNativeNetwork,
  agentStatus,
});

/** The presence signal on every return to the foreground and while the app is open (MOB-029). */
export const presenceHeartbeat = new PresenceHeartbeat({
  http: () => session.client,
  session,
  installationId,
  device: voiceRegistration,
  appState: reactNativeAppState,
});

/** Rejects incoming invites while nobody is signed in (ADR-22). */
export const inviteGuard = new NoSessionInviteGuard(voiceClient, session);

// Nothing of the last agent outlives the session, also if the store missed the state change.
sessionCleanup.register(() => voiceRegistration.reset());

/** Starts the invite guard, registration and heartbeat; returns their stop (root layout). */
export function startVoice(): () => void {
  inviteGuard.start();
  voiceRegistration.start();
  presenceHeartbeat.start();
  return () => {
    presenceHeartbeat.stop();
    voiceRegistration.stop();
    inviteGuard.stop();
  };
}
