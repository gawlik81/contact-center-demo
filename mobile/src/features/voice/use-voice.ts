import { useSyncExternalStore } from 'react';

import { voiceRegistration } from './voice';
import type { VoiceSnapshot } from './voice-registration-store';

export { voiceRegistration };

/** The phone's voice channel; re-renders on every change. */
export function useVoice(): VoiceSnapshot {
  return useSyncExternalStore(voiceRegistration.subscribe, voiceRegistration.getSnapshot);
}
