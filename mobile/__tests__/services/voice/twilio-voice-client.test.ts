import { Call, CallInvite, Voice } from '@twilio/voice-react-native-sdk';

import { TwilioVoiceClient, VoiceClientError, type VoiceClientEvent } from '@/services/voice';

/** The SDK module is the Jest mock of jest.setup.ts: no native code, no Twilio call. */
type Handler = (...args: unknown[]) => void;

class FakeEmitter {
  private readonly handlers = new Map<string, Handler[]>();
  on(event: string, handler: Handler) {
    this.handlers.set(event, [...(this.handlers.get(event) ?? []), handler]);
    return this;
  }
  emit(event: string, ...args: unknown[]) {
    for (const handler of this.handlers.get(event) ?? []) handler(...args);
  }
}

class FakeCall extends FakeEmitter {
  state = 'connecting';
  muted = false;
  constructor(private readonly sid: string) {
    super();
  }
  getSid = () => this.sid;
  getState = () => this.state;
  isMuted = () => this.muted;
  getCustomParameters = () => ({ contactId: 'c-1' });
  disconnect = jest.fn(async () => undefined);
  mute = jest.fn(async (muted: boolean) => {
    this.muted = muted;
    return muted;
  });
}

class FakeInvite extends FakeEmitter {
  constructor(private readonly sid: string) {
    super();
  }
  getCallSid = () => this.sid;
  getFrom = () => 'client:backend';
  getTo = () => 'client:agent';
  getCustomParameters = () => ({ contactId: 'c-1', intent: 'INBOUND' });
  accept = jest.fn(async () => new FakeCall(this.sid));
  reject = jest.fn(async () => undefined);
}

type SdkDouble = Voice & { emit(event: string, ...args: unknown[]): boolean };

let sdk: SdkDouble;
let client: TwilioVoiceClient;
let events: VoiceClientEvent[];
let consoleSpies: jest.SpyInstance[] = [];

beforeEach(() => {
  sdk = new Voice() as SdkDouble;
  client = new TwilioVoiceClient(sdk);
  events = [];
  client.subscribe((event) => events.push(event));
  consoleSpies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((method) =>
    jest.spyOn(console, method).mockImplementation(() => undefined),
  );
});

afterEach(() => {
  // Tokens, numbers and custom parameters never reach logcat.
  for (const spy of consoleSpies) {
    expect(spy).not.toHaveBeenCalled();
    spy.mockRestore();
  }
});

describe('TwilioVoiceClient', () => {
  it('registers and unregisters with the given token; an empty token never reaches the SDK', async () => {
    await client.register('voice-token');
    await client.unregister('voice-token');
    expect(sdk.register).toHaveBeenCalledWith('voice-token');
    expect(sdk.unregister).toHaveBeenCalledWith('voice-token');

    await expect(client.register(' ')).rejects.toBeInstanceOf(VoiceClientError);
    expect(sdk.register).toHaveBeenCalledTimes(1);
  });

  it('SDK errors keep only the Twilio code, never the SDK message', async () => {
    const sdkError = Object.assign(new Error('Token voice-token rejected for +15550100'), {
      code: 20101,
    });
    (sdk.register as jest.Mock).mockRejectedValueOnce(sdkError);

    const error = await client.register('voice-token').catch((e: unknown) => e);

    expect(error).toBeInstanceOf(VoiceClientError);
    expect((error as VoiceClientError).code).toBe(20101);
    expect((error as VoiceClientError).message).not.toMatch(/voice-token|\+1555/);
  });

  it('maps registered / unregistered / error events', () => {
    sdk.emit(Voice.Event.Registered);
    sdk.emit(Voice.Event.Unregistered);
    sdk.emit(Voice.Event.Error, Object.assign(new Error('secret detail'), { code: 31401 }));
    expect(events.map((e) => e.type)).toEqual(['registered', 'unregistered', 'error']);
    const error = (events[2] as { error: VoiceClientError }).error;
    expect(error.code).toBe(31401);
    expect(error.message).not.toContain('secret detail');
  });

  it('announces an incoming invite and settles it by reject', async () => {
    const invite = new FakeInvite('CA1');
    sdk.emit(Voice.Event.CallInvite, invite);

    expect(events).toEqual([
      {
        type: 'invite',
        invite: {
          callSid: 'CA1',
          from: 'client:backend',
          to: 'client:agent',
          customParameters: { contactId: 'c-1', intent: 'INBOUND' },
        },
      },
    ]);
    await client.rejectInvite('CA1');
    expect(invite.reject).toHaveBeenCalledTimes(1);
    await expect(client.rejectInvite('CA1')).rejects.toBeInstanceOf(VoiceClientError);
  });

  it('accepts an invite and follows the call to its end', async () => {
    sdk.emit(Voice.Event.CallInvite, new FakeInvite('CA2'));
    const call = await client.acceptInvite('CA2');
    expect(call).toMatchObject({ callSid: 'CA2', state: 'connecting', muted: false });

    const [native] = [...(await client.getActiveCalls())];
    expect(native?.callSid).toBe('CA2');
    await client.setMuted('CA2', true);
    expect(events.at(-1)).toMatchObject({ type: 'callChanged', call: { muted: true } });
    await client.disconnect('CA2');
  });

  it('a cancelled invite is reported once and forgotten', () => {
    const invite = new FakeInvite('CA3');
    sdk.emit(Voice.Event.CallInvite, invite);
    invite.emit(CallInvite.Event.Cancelled);
    invite.emit(CallInvite.Event.Cancelled);
    expect(events.filter((e) => e.type === 'inviteCancelled')).toEqual([
      { type: 'inviteCancelled', callSid: 'CA3' },
    ]);
  });

  it('an invite accepted from the notification becomes a tracked call', async () => {
    const invite = new FakeInvite('CA4');
    sdk.emit(Voice.Event.CallInvite, invite);
    const call = new FakeCall('CA4');
    invite.emit(CallInvite.Event.Accepted, call);
    call.state = 'connected';
    call.emit(Call.Event.Connected);
    call.state = 'disconnected';
    call.emit(Call.Event.Disconnected, Object.assign(new Error('lost'), { code: 31530 }));

    const changes = events.filter((e) => e.type === 'callChanged');
    expect(changes.map((e) => (e as { call: { state: string } }).call.state)).toEqual([
      'connecting',
      'connected',
      'disconnected',
    ]);
    expect((changes.at(-1) as { call: { error?: VoiceClientError } }).call.error?.code).toBe(31530);
    await expect(client.getActiveCalls()).resolves.toEqual([]);
  });

  it('pending invites of the SDK (cold start) are listed without being announced again', async () => {
    (sdk.getCallInvites as jest.Mock).mockResolvedValueOnce(
      new Map([['uuid-1', new FakeInvite('CA5')]]),
    );
    const pending = await client.getPendingInvites();
    expect(pending.map((i) => i.callSid)).toEqual(['CA5']);
    expect(events).toEqual([]);
  });

  it('a listener that throws does not hide the event from the others', () => {
    const seen: string[] = [];
    client.subscribe(() => {
      throw new Error('boom');
    });
    client.subscribe((event) => seen.push(event.type));
    sdk.emit(Voice.Event.Registered);
    expect(seen).toEqual(['registered']);
  });
});
