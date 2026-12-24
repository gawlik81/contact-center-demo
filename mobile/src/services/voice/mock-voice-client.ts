import {
  VoiceClientError,
  type VoiceCall,
  type VoiceCallInvite,
  type VoiceCallState,
  type VoiceClient,
  type VoiceClientEvent,
  type VoiceClientListener,
} from './voice-client';

type MockMethod = 'register' | 'unregister' | 'acceptInvite' | 'rejectInvite' | 'disconnect';

/**
 * In-memory {@link VoiceClient} for tests and for builds without the Twilio SDK (until MOB-010).
 * Calls are driven by the `simulate*` helpers; failures are queued with {@link failNext}.
 * It keeps no token: only whether one was registered.
 */
export class MockVoiceClient implements VoiceClient {
  private readonly listeners = new Set<VoiceClientListener>();
  private readonly invites = new Map<string, VoiceCallInvite>();
  private readonly calls = new Map<string, VoiceCall>();
  private readonly failures = new Map<MockMethod, VoiceClientError[]>();
  private registeredState = false;

  get registered(): boolean {
    return this.registeredState;
  }

  async register(voiceToken: string): Promise<void> {
    this.consumeFailure('register');
    if (voiceToken.trim() === '') throw new VoiceClientError('Empty Voice token');
    this.registeredState = true;
    this.emit({ type: 'registered' });
  }

  async unregister(voiceToken: string): Promise<void> {
    this.consumeFailure('unregister');
    if (voiceToken.trim() === '') throw new VoiceClientError('Empty Voice token');
    this.registeredState = false;
    this.emit({ type: 'unregistered' });
  }

  async getPendingInvites(): Promise<VoiceCallInvite[]> {
    return [...this.invites.values()];
  }

  async getActiveCalls(): Promise<VoiceCall[]> {
    return [...this.calls.values()];
  }

  async acceptInvite(callSid: string): Promise<VoiceCall> {
    this.consumeFailure('acceptInvite');
    const invite = this.takeInvite(callSid);
    const call: VoiceCall = {
      callSid,
      state: 'connecting',
      muted: false,
      customParameters: invite.customParameters,
    };
    this.calls.set(callSid, call);
    this.emit({ type: 'callChanged', call });
    return call;
  }

  async rejectInvite(callSid: string): Promise<void> {
    this.consumeFailure('rejectInvite');
    this.takeInvite(callSid);
  }

  async disconnect(callSid: string): Promise<void> {
    this.consumeFailure('disconnect');
    this.simulateCallState(callSid, 'disconnected');
  }

  async setMuted(callSid: string, muted: boolean): Promise<void> {
    this.updateCall(callSid, { muted });
  }

  subscribe(listener: VoiceClientListener): () => void {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  }

  /** Test/dev helper: an incoming invite, as the SDK would deliver it from a push. */
  simulateInvite(invite: VoiceCallInvite): void {
    this.invites.set(invite.callSid, invite);
    this.emit({ type: 'invite', invite });
  }

  /** Test/dev helper: the caller hung up before the agent answered. */
  simulateInviteCancelled(callSid: string): void {
    if (this.invites.delete(callSid)) this.emit({ type: 'inviteCancelled', callSid });
  }

  /** Test/dev helper: a state change of an accepted call; `disconnected` removes it. */
  simulateCallState(callSid: string, state: VoiceCallState, error?: VoiceClientError): void {
    this.updateCall(callSid, error ? { state, error } : { state });
  }

  /** Test helper: the next call of `method` rejects with `error`. */
  failNext(
    method: MockMethod,
    error: VoiceClientError = new VoiceClientError('Mock failure'),
  ): void {
    const queue = this.failures.get(method) ?? [];
    queue.push(error);
    this.failures.set(method, queue);
  }

  private takeInvite(callSid: string): VoiceCallInvite {
    const invite = this.invites.get(callSid);
    // SDK 1.9 rejects with InvalidStateError when no native invite exists (ADR-16).
    if (!invite) throw new VoiceClientError(`No pending invite ${callSid}`);
    this.invites.delete(callSid);
    return invite;
  }

  private updateCall(callSid: string, change: Partial<VoiceCall>): void {
    const current = this.calls.get(callSid);
    if (!current) throw new VoiceClientError(`No active call ${callSid}`);
    const call = { ...current, ...change };
    if (call.state === 'disconnected') this.calls.delete(callSid);
    else this.calls.set(callSid, call);
    this.emit({ type: 'callChanged', call });
  }

  private consumeFailure(method: MockMethod): void {
    const error = this.failures.get(method)?.shift();
    if (error) throw error;
  }

  private emit(event: VoiceClientEvent): void {
    for (const listener of [...this.listeners]) listener(event);
  }
}
