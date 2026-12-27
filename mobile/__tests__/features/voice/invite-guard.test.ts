import { NoSessionInviteGuard } from '@/features/voice/invite-guard';
import type { SessionState } from '@/services/auth/session-manager';
import { MockVoiceClient, VoiceSession, type VoiceCallInvite } from '@/services/voice';

const invite = (callSid: string): VoiceCallInvite => ({
  callSid,
  from: 'client:backend',
  to: 'client:agent',
  customParameters: { contactId: 'c-1' },
});

const SIGNED_IN = {
  kind: 'signedIn',
  user: { userId: 'u-1' },
} as unknown as SessionState;

let state: SessionState;
const listeners = new Set<() => void>();
const session = {
  getState: () => state,
  subscribe: (listener: () => void) => {
    listeners.add(listener);
    return () => void listeners.delete(listener);
  },
};
const setState = (next: SessionState) => {
  state = next;
  for (const listener of [...listeners]) listener();
};
const flush = async () => {
  for (let i = 0; i < 5; i += 1) await Promise.resolve();
};

let voice: MockVoiceClient;
let guard: NoSessionInviteGuard;

beforeEach(() => {
  listeners.clear();
  voice = new MockVoiceClient();
  jest.spyOn(voice, 'rejectInvite');
  state = { kind: 'restoring' } as SessionState;
  guard = new NoSessionInviteGuard(voice, session);
});

afterEach(() => guard.stop());

describe('NoSessionInviteGuard (ADR-22)', () => {
  it('rejects an invite that arrives without a session (signed out, refresh refused)', async () => {
    state = { kind: 'signedOut', notice: 'sessionExpired' };
    guard.start();
    voice.simulateInvite(invite('CA1'));
    await flush();
    expect(voice.rejectInvite).toHaveBeenCalledWith('CA1');
  });

  it('rejects an invite during an unfinished login (MFA, password change)', async () => {
    state = { kind: 'pending' } as SessionState;
    guard.start();
    voice.simulateInvite(invite('CA2'));
    await flush();
    expect(voice.rejectInvite).toHaveBeenCalledWith('CA2');
  });

  it('leaves invites alone while signed in, restoring or unreachable', async () => {
    guard.start();
    voice.simulateInvite(invite('CA3'));
    setState({ kind: 'unreachable' } as SessionState);
    voice.simulateInvite(invite('CA4'));
    setState(SIGNED_IN);
    voice.simulateInvite(invite('CA5'));
    await flush();
    expect(voice.rejectInvite).not.toHaveBeenCalled();
  });

  it('at the end of a session rejects the invites already pending (cold start from a push)', async () => {
    guard.start();
    setState(SIGNED_IN);
    voice.simulateInvite(invite('CA6'));
    await flush();
    expect(voice.rejectInvite).not.toHaveBeenCalled();

    setState({ kind: 'signedOut', notice: 'sessionExpired' });
    await flush();

    expect(voice.rejectInvite).toHaveBeenCalledWith('CA6');
    await expect(voice.getPendingInvites()).resolves.toEqual([]);
  });

  it('a successful unregister is not taken as proof: a later invite is still rejected', async () => {
    const voiceSession = new VoiceSession(voice);
    guard.start();
    setState(SIGNED_IN);
    await voiceSession.register('voice-token', Date.now() + 60_000);
    const events: string[] = [];
    voice.subscribe((event) => events.push(event.type));

    setState({ kind: 'signedOut', notice: 'signedOut' });
    await expect(voiceSession.unregisterBestEffort()).resolves.toBe('unregistered');
    // The push binding may still be there (expired token, lost request): the invite comes anyway.
    voice.simulateInvite(invite('CA7'));
    await flush();

    expect(voice.rejectInvite).toHaveBeenCalledWith('CA7');
  });

  it('a reject that fails (invite already gone) is swallowed', async () => {
    state = { kind: 'signedOut', notice: null };
    guard.start();
    voice.failNext('rejectInvite');
    voice.simulateInvite(invite('CA8'));
    await flush();
    expect(voice.rejectInvite).toHaveBeenCalledWith('CA8');
  });

  it('stop() ends the guard', async () => {
    state = { kind: 'signedOut', notice: null };
    guard.start();
    guard.stop();
    voice.simulateInvite(invite('CA9'));
    await flush();
    expect(voice.rejectInvite).not.toHaveBeenCalled();
  });
});
