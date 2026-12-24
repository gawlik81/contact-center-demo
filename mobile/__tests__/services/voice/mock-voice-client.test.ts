import { MockVoiceClient, VoiceClientError, type VoiceClientEvent } from '@/services/voice';

const invite = {
  callSid: 'CA1',
  from: 'client:queue',
  to: 'client:agent_1_abcd1234',
  customParameters: { contactId: 'c-1' },
};

function recorder(client: MockVoiceClient) {
  const events: VoiceClientEvent[] = [];
  const unsubscribe = client.subscribe((event) => events.push(event));
  return { events, unsubscribe };
}

describe('MockVoiceClient', () => {
  it('registers and unregisters with a token, emitting events', async () => {
    const client = new MockVoiceClient();
    const { events } = recorder(client);

    await client.register('voice-token');
    expect(client.registered).toBe(true);
    await client.unregister('voice-token');

    expect(client.registered).toBe(false);
    expect(events.map((e) => e.type)).toEqual(['registered', 'unregistered']);
  });

  it('can fail the next call once (e.g. unregister after a rejected refresh, MOB-006)', async () => {
    const client = new MockVoiceClient();
    await client.register('t');
    client.failNext('unregister', new VoiceClientError('expired', 20104));

    await expect(client.unregister('t')).rejects.toMatchObject({ code: 20104 });
    await expect(client.unregister('t')).resolves.toBeUndefined();
  });

  it('keeps invites for a cold start and turns an accepted one into a call', async () => {
    const client = new MockVoiceClient();
    client.simulateInvite(invite);
    expect(await client.getPendingInvites()).toEqual([invite]);
    const { events } = recorder(client);

    const call = await client.acceptInvite('CA1');
    client.simulateCallState('CA1', 'connected');
    await client.setMuted('CA1', true);

    expect(call).toMatchObject({ callSid: 'CA1', state: 'connecting' });
    expect(await client.getPendingInvites()).toEqual([]);
    expect(await client.getActiveCalls()).toEqual([
      { callSid: 'CA1', state: 'connected', muted: true, customParameters: { contactId: 'c-1' } },
    ]);
    expect(events).toHaveLength(3);
  });

  it('removes a disconnected call and a cancelled invite', async () => {
    const client = new MockVoiceClient();
    client.simulateInvite(invite);
    client.simulateInvite({ ...invite, callSid: 'CA2' });
    await client.acceptInvite('CA1');
    const { events } = recorder(client);

    await client.disconnect('CA1');
    client.simulateInviteCancelled('CA2');

    expect(await client.getActiveCalls()).toEqual([]);
    expect(await client.getPendingInvites()).toEqual([]);
    expect(events.map((e) => e.type)).toEqual(['callChanged', 'inviteCancelled']);
  });

  it('rejects accept/reject of an unknown invite, like SDK 1.9', async () => {
    const client = new MockVoiceClient();

    await expect(client.acceptInvite('nope')).rejects.toBeInstanceOf(VoiceClientError);
    await expect(client.rejectInvite('nope')).rejects.toBeInstanceOf(VoiceClientError);
  });

  it('stops delivering events after unsubscribe', async () => {
    const client = new MockVoiceClient();
    const { events, unsubscribe } = recorder(client);

    unsubscribe();
    await client.register('t');

    expect(events).toEqual([]);
  });
});
