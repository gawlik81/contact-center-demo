/**
 * Everything the app needs from Twilio Voice, behind one mockable interface (EPIC-36-PLAN §6.1).
 * MOB-010 implements it on `@twilio/voice-react-native-sdk` (1.9.x, exact version, ADR-16);
 * MOB-011/012 extend it (audio routes, hold). Until then the app runs on {@link MockVoiceClient}.
 *
 * Rules the implementations keep (ADR-20, ADR-22, ADR-24):
 * - No outbound `connect()`: on the MOBILE channel the backend calls the phone, and invites with
 *   `customParameters.intent === 'outbound'` are accepted natively by the patched SDK (MOB-022).
 * - A successful `unregister()` is not proof: with an expired Voice token the SDK reports success
 *   and the push binding stays. Callers fetch a fresh Voice token right before calling it.
 * - Events emitted before JS started are lost; after start read {@link VoiceClient.getPendingInvites}
 *   and {@link VoiceClient.getActiveCalls}.
 * - Voice tokens are secrets: implementations never log or persist them.
 */
export interface VoiceClient {
  /** Registers this device for incoming calls with a Twilio Voice access token (TTL 3600 s). */
  register(voiceToken: string): Promise<void>;
  /** Removes the push binding; works only with a fresh Voice token (see above). */
  unregister(voiceToken: string): Promise<void>;
  /** Invites that arrived before the app subscribed (cold start from a push). */
  getPendingInvites(): Promise<VoiceCallInvite[]>;
  /** Calls already in progress (app restarted during a call). */
  getActiveCalls(): Promise<VoiceCall[]>;
  acceptInvite(callSid: string): Promise<VoiceCall>;
  rejectInvite(callSid: string): Promise<void>;
  disconnect(callSid: string): Promise<void>;
  setMuted(callSid: string, muted: boolean): Promise<void>;
  /** Returns the unsubscribe function; call it on unmount. */
  subscribe(listener: VoiceClientListener): () => void;
}

export type VoiceClientListener = (event: VoiceClientEvent) => void;

export type VoiceClientEvent =
  | { type: 'registered' }
  | { type: 'unregistered' }
  | { type: 'invite'; invite: VoiceCallInvite }
  /** The caller hung up or the leg timed out before the agent answered. */
  | { type: 'inviteCancelled'; callSid: string }
  | { type: 'callChanged'; call: VoiceCall }
  | { type: 'error'; error: VoiceClientError };

export interface VoiceCallInvite {
  callSid: string;
  from: string;
  to: string;
  /** Parameters of the backend leg, e.g. `contactId`, `intent` (ADR-17, ADR-20). */
  customParameters: Readonly<Record<string, string>>;
}

export type VoiceCallState =
  'connecting' | 'ringing' | 'connected' | 'reconnecting' | 'disconnected';

export interface VoiceCall {
  callSid: string;
  state: VoiceCallState;
  muted: boolean;
  customParameters: Readonly<Record<string, string>>;
  /** Set when the call ended with an error (e.g. 31530 after a network loss, ADR-23). */
  error?: VoiceClientError;
}

export class VoiceClientError extends Error {
  constructor(
    message: string,
    /** Twilio error code when the SDK gave one (e.g. 31401 microphone permission, 31530). */
    readonly code: number | null = null,
  ) {
    super(message);
    this.name = 'VoiceClientError';
  }
}
