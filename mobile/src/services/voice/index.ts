import { Platform } from 'react-native';

import { MockVoiceClient } from './mock-voice-client';
import { TwilioVoiceClient } from './twilio-voice-client';
import type { VoiceClient } from './voice-client';

export * from './mock-voice-client';
export * from './twilio-voice-client';
export * from './voice-client';
export * from './voice-session';

/**
 * The VoiceClient of this build: the Twilio Voice SDK on Android (MOB-010; the APK carries the
 * SDK and google-services.json), the mock elsewhere (Jest runs as iOS, which v1 does not ship).
 */
export function createVoiceClient(): VoiceClient {
  return Platform.OS === 'android' ? new TwilioVoiceClient() : new MockVoiceClient();
}
