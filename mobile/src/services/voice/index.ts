import { MockVoiceClient } from './mock-voice-client';
import type { VoiceClient } from './voice-client';

export * from './mock-voice-client';
export * from './voice-client';
export * from './voice-session';

/**
 * The VoiceClient of this build. Mock until MOB-010 adds the Twilio Voice SDK (it needs the
 * config plugin and google-services.json at build time).
 */
export function createVoiceClient(): VoiceClient {
  return new MockVoiceClient();
}
