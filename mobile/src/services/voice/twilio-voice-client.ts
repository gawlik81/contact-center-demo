import { Call, CallInvite, Voice } from '@twilio/voice-react-native-sdk';

import {
  VoiceClientError,
  type VoiceCall,
  type VoiceCallInvite,
  type VoiceCallState,
  type VoiceClient,
  type VoiceClientEvent,
  type VoiceClientListener,
} from './voice-client';

/** What the client needs of the SDK's `Voice` (a test double replaces it). */
export type VoiceSdk = Pick<
  Voice,
  'register' | 'unregister' | 'getCallInvites' | 'getCalls' | 'on' | 'off'
>;

/**
 * {@link VoiceClient} on `@twilio/voice-react-native-sdk` 1.9.0 (exact version, ADR-16). One
 * instance per app. It keeps the SDK's invite and call objects by call SID, turns their events
 * into {@link VoiceClientEvent}s and never logs anything: tokens, numbers and custom parameters
 * stay out of logcat. Errors become {@link VoiceClientError} with the Twilio code only (the SDK's
 * message may carry details of the call).
 *
 * The SDK itself shows the incoming call notification and rings natively before JS runs (MOB-011,
 * MOB-021); this class is only how the app sees and settles invites and calls.
 */
export class TwilioVoiceClient implements VoiceClient {
  private readonly listeners = new Set<VoiceClientListener>();
  // TODO(MOB-011): clear these maps (customParameters, from / to) at the end of a session
  // (sessionCleanup, R36-05) once the call screen owns invites; today they empty on settle.
  private readonly invites = new Map<string, CallInvite>();
  private readonly calls = new Map<string, Call>();

  constructor(private readonly sdk: VoiceSdk = new Voice()) {
    sdk.on(Voice.Event.CallInvite, (invite: CallInvite) => this.trackInvite(invite, true));
    sdk.on(Voice.Event.Registered, () => this.emit({ type: 'registered' }));
    sdk.on(Voice.Event.Unregistered, () => this.emit({ type: 'unregistered' }));
    sdk.on(Voice.Event.Error, (error: unknown) =>
      this.emit({ type: 'error', error: toVoiceError(error) }),
    );
  }

  async register(voiceToken: string): Promise<void> {
    if (voiceToken.trim() === '') throw new VoiceClientError('Empty Voice token');
    await this.call(() => this.sdk.register(voiceToken));
  }

  async unregister(voiceToken: string): Promise<void> {
    if (voiceToken.trim() === '') throw new VoiceClientError('Empty Voice token');
    await this.call(() => this.sdk.unregister(voiceToken));
  }

  async getPendingInvites(): Promise<VoiceCallInvite[]> {
    const invites = await this.call(() => this.sdk.getCallInvites());
    for (const invite of invites.values()) this.trackInvite(invite, false);
    return [...this.invites.values()].map(inviteOf);
  }

  async getActiveCalls(): Promise<VoiceCall[]> {
    const calls = await this.call(() => this.sdk.getCalls());
    for (const call of calls.values()) this.trackCall(call);
    return [...this.calls.values()].map((call) => callOf(call));
  }

  async acceptInvite(callSid: string): Promise<VoiceCall> {
    const invite = this.invites.get(callSid);
    // SDK 1.9 rejects with InvalidStateError when no native invite exists (ADR-16).
    if (!invite) throw new VoiceClientError('No pending invite');
    const call = await this.call(() => invite.accept());
    this.invites.delete(callSid);
    this.trackCall(call);
    return callOf(call);
  }

  async rejectInvite(callSid: string): Promise<void> {
    const invite = this.invites.get(callSid);
    if (!invite) throw new VoiceClientError('No pending invite');
    this.invites.delete(callSid);
    await this.call(() => invite.reject());
  }

  async disconnect(callSid: string): Promise<void> {
    const call = this.calls.get(callSid);
    if (!call) throw new VoiceClientError('No active call');
    await this.call(() => call.disconnect());
  }

  async setMuted(callSid: string, muted: boolean): Promise<void> {
    const call = this.calls.get(callSid);
    if (!call) throw new VoiceClientError('No active call');
    await this.call(() => call.mute(muted));
    this.emit({ type: 'callChanged', call: callOf(call, { muted }) });
  }

  subscribe(listener: VoiceClientListener): () => void {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  }

  private trackInvite(invite: CallInvite, announce: boolean): void {
    const callSid = invite.getCallSid();
    if (this.invites.has(callSid)) return;
    this.invites.set(callSid, invite);
    const settled = () => {
      if (this.invites.get(callSid) === invite) this.invites.delete(callSid);
    };
    // Also raised when the agent answers or declines from the system notification.
    invite.on(CallInvite.Event.Accepted, (call: Call) => {
      settled();
      this.trackCall(call);
      this.emit({ type: 'callChanged', call: callOf(call) });
    });
    invite.on(CallInvite.Event.Rejected, settled);
    invite.on(CallInvite.Event.Cancelled, () => {
      const known = this.invites.get(callSid) === invite;
      settled();
      if (known) this.emit({ type: 'inviteCancelled', callSid });
    });
    // `NotificationTapped` is not used: it is raised without a tap on a locked screen (ADR-24).
    if (announce) this.emit({ type: 'invite', invite: inviteOf(invite) });
  }

  private trackCall(call: Call): void {
    const callSid = call.getSid();
    if (!callSid || this.calls.get(callSid) === call) return;
    this.calls.set(callSid, call);
    const changed = (error?: unknown) => {
      const state = stateOf(call);
      if (state === 'disconnected' && this.calls.get(callSid) === call) this.calls.delete(callSid);
      this.emit({
        type: 'callChanged',
        call: callOf(call, error === undefined ? {} : { error: toVoiceError(error) }),
      });
    };
    call.on(Call.Event.Ringing, () => changed());
    call.on(Call.Event.Connected, () => changed());
    call.on(Call.Event.Reconnecting, (error: unknown) => changed(error));
    call.on(Call.Event.Reconnected, () => changed());
    call.on(Call.Event.Disconnected, (error?: unknown) => changed(error));
    call.on(Call.Event.ConnectFailure, (error: unknown) => changed(error));
  }

  /** Runs an SDK call; its errors become VoiceClientError without the SDK's message. */
  private async call<T>(action: () => Promise<T>): Promise<T> {
    try {
      return await action();
    } catch (error) {
      throw toVoiceError(error);
    }
  }

  private emit(event: VoiceClientEvent): void {
    for (const listener of [...this.listeners]) {
      try {
        listener(event);
      } catch {
        // One listener's failure must not hide the event from the others.
      }
    }
  }
}

/** A Twilio error as a VoiceClientError: the code only (messages may name the call). */
export function toVoiceError(error: unknown): VoiceClientError {
  if (error instanceof VoiceClientError) return error;
  const code = (error as { code?: unknown } | null)?.code;
  const name = error instanceof Error ? error.name : 'Error';
  return new VoiceClientError(`Voice SDK error (${name})`, typeof code === 'number' ? code : null);
}

function inviteOf(invite: CallInvite): VoiceCallInvite {
  return {
    callSid: invite.getCallSid(),
    from: invite.getFrom(),
    to: invite.getTo(),
    customParameters: { ...invite.getCustomParameters() },
  };
}

function callOf(call: Call, change: Partial<VoiceCall> = {}): VoiceCall {
  return {
    callSid: call.getSid() ?? '',
    state: stateOf(call),
    muted: call.isMuted() ?? false,
    customParameters: { ...call.getCustomParameters() },
    ...change,
  };
}

const STATES: readonly VoiceCallState[] = [
  'connecting',
  'ringing',
  'connected',
  'reconnecting',
  'disconnected',
];

function stateOf(call: Call): VoiceCallState {
  const state = String(call.getState()).toLowerCase();
  return (STATES as readonly string[]).includes(state) ? (state as VoiceCallState) : 'connecting';
}
