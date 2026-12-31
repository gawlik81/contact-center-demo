import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import pl from '../../../../../public/i18n/pl.json';
import { SoftphoneService, TransferFailure } from './softphone.service';
import { SKIP_ERROR_TOAST } from '../../../core/interceptors/error-handler.interceptor';

type Handlers = Record<string, (...args: unknown[]) => void>;

interface DeviceFactory {
  createTwilioDevice: (token: string) => unknown;
}

describe('SoftphoneService twilioDeviceError', () => {
  let service: SoftphoneService;
  let http: HttpTestingController;
  let handlers: Handlers;
  let destroySpy: ReturnType<typeof vi.fn>;
  let removeSpy: ReturnType<typeof vi.fn>;

  function fakeDevice(register: () => Promise<void>) {
    return {
      on: (event: string, cb: (...args: unknown[]) => void) => {
        handlers[event] = cb;
      },
      register,
      removeAllListeners: removeSpy,
      destroy: destroySpy,
    };
  }

  function stubDevice(factory: () => unknown) {
    vi.spyOn(service as unknown as DeviceFactory, 'createTwilioDevice').mockImplementation(factory);
  }

  beforeEach(() => {
    handlers = {};
    destroySpy = vi.fn();
    removeSpy = vi.fn();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(SoftphoneService);
    http = TestBed.inject(HttpTestingController);
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    vi.spyOn(console, 'error').mockImplementation(() => undefined);
  });

  afterEach(() => service.ngOnDestroy());

  async function init(): Promise<void> {
    const p = service.initializeTwilioDevice();
    http
      .expectOne((r) => r.url.endsWith('/telephony/voice-token'))
      .flush({ token: 't', identity: 'agent-1' });
    await p;
  }

  it('stores an i18n key (not a literal) when the voice token cannot be fetched', async () => {
    const p = service.initializeTwilioDevice();
    http
      .expectOne((r) => r.url.endsWith('/telephony/voice-token'))
      .flush('boom', { status: 500, statusText: 'Server Error' });
    await p;

    expect(service.twilioDeviceError()).toBe('agent.softphone.errors.tokenFetch');
    expect(pl.agent.softphone.errors.tokenFetch).toBeTruthy();
  });

  it('does not set an error when tenant has no Twilio config (404)', async () => {
    vi.spyOn(console, 'info').mockImplementation(() => undefined);
    const p = service.initializeTwilioDevice();
    http
      .expectOne((r) => r.url.endsWith('/telephony/voice-token'))
      .flush('', { status: 404, statusText: 'Not Found' });
    await p;
    expect(service.twilioDeviceError()).toBeNull();
  });

  it("stores the device key on Device 'error' without leaking the raw message", async () => {
    stubDevice(() => fakeDevice(() => Promise.resolve()));
    await init();
    expect(service.twilioDeviceError()).toBeNull();

    handlers['error'](new Error('31005 raw twilio detail'));

    expect(service.twilioDeviceError()).toBe('agent.softphone.errors.device');
    expect(service.twilioDeviceReady()).toBe(false);
    expect(pl.agent.softphone.errors.device).toBeTruthy();
  });

  it('stores the device key when Device construction throws', async () => {
    stubDevice(() => {
      throw new Error('boom: bad token');
    });
    await init();
    expect(service.twilioDeviceError()).toBe('agent.softphone.errors.device');
    expect(service.twilioDeviceReady()).toBe(false);
  });

  it('stores the device key when register() rejects', async () => {
    stubDevice(() => fakeDevice(() => Promise.reject(new Error('register failed'))));
    await init();
    expect(service.twilioDeviceError()).toBe('agent.softphone.errors.device');
  });

  it('ignores call-scoped Device errors (second argument is the call)', async () => {
    stubDevice(() => fakeDevice(() => Promise.resolve()));
    await init();
    handlers['error'](new Error('31003 call failed'), { sid: 'CA1' });
    expect(service.twilioDeviceError()).toBeNull();
  });

  it('reports an answered contact only once the answer request has settled', () => {
    const ids: string[] = [];
    service.answered$.subscribe((id) => ids.push(id));
    service.incomingCall({
      contactId: 'c-1',
      customerName: 'x',
      customerPhone: '+48000000000',
    } as Parameters<SoftphoneService['incomingCall']>[0]);

    service.answerCall();
    expect(ids).toEqual([]);
    http.expectOne((r) => r.url.endsWith('/telephony/calls/c-1/answer')).flush(null);

    expect(ids).toEqual(['c-1']);
  });

  describe('repeated incomingCall (FE-186)', () => {
    const offer = (contactId: string) =>
      service.incomingCall({
        contactId,
        customerName: 'x',
        customerPhone: '+48000000000',
      } as Parameters<SoftphoneService['incomingCall']>[0]);

    it('does not put an ACTIVE call of the same contact back to RINGING', () => {
      offer('c-1');
      service.answerCall();
      http.expectOne((r) => r.url.endsWith('/telephony/calls/c-1/answer')).flush(null);
      const active = service.session();

      offer('c-1');

      expect(service.session()).toBe(active);
      expect(service.session()?.state).toBe('ACTIVE');
      service.ngOnDestroy();
    });

    it('rings for another contact and again for the same one once its call is over', () => {
      offer('c-1');
      offer('c-2');
      expect(service.session()).toMatchObject({ contactId: 'c-2', state: 'RINGING' });

      service.session.update((s) => s && { ...s, state: 'ENDED' });
      offer('c-2');
      expect(service.session()?.state).toBe('RINGING');
    });
  });

  describe('answer refused by the backend', () => {
    const ring = () =>
      service.incomingCall({
        contactId: 'c-1',
        customerName: 'x',
        customerPhone: '+48000000000',
      } as Parameters<SoftphoneService['incomingCall']>[0]);

    it.each([403, 404, 409])('rolls the optimistic ACTIVE state back on %i', (status) => {
      const answered: string[] = [];
      const refused: { contactId: string; status: number; code: string | null }[] = [];
      service.answered$.subscribe((id) => answered.push(id));
      service.answerRefused$.subscribe((id) => refused.push(id));
      ring();
      service.answerCall();
      expect(service.session()?.state).toBe('ACTIVE');

      http
        .expectOne((r) => r.url.endsWith('/telephony/calls/c-1/answer'))
        .flush({ message: 'no' }, { status, statusText: 'err' });

      expect(service.session()).toBeNull();
      expect(refused).toEqual([{ contactId: 'c-1', status, code: null }]);
      expect(answered).toEqual([]);
    });

    it('keeps the call on a 5xx (not a refusal)', () => {
      ring();
      service.answerCall();
      http
        .expectOne((r) => r.url.endsWith('/telephony/calls/c-1/answer'))
        .flush(null, { status: 500, statusText: 'err' });
      expect(service.session()?.state).toBe('ACTIVE');
    });

    it('does not touch a newer session for another contact', () => {
      ring();
      service.answerCall();
      service.session.set({ ...service.session()!, contactId: 'c-2' });
      http
        .expectOne((r) => r.url.endsWith('/telephony/calls/c-1/answer'))
        .flush(null, { status: 409, statusText: 'err' });
      expect(service.session()?.contactId).toBe('c-2');
    });
  });

  describe('hold and mute errors', () => {
    const startActive = () => {
      service.incomingCall({
        contactId: 'c-1',
        customerName: 'x',
        customerPhone: '+48000000000',
      } as Parameters<SoftphoneService['incomingCall']>[0]);
      service.answerCall();
      http.expectOne((r) => r.url.endsWith('/answer')).flush(null);
    };

    it('shows the real mute state again when mute fails', () => {
      startActive();
      service.toggleMute();
      expect(service.session()?.isMuted).toBe(true);
      http.expectOne((r) => r.url.endsWith('/mute')).flush(null, { status: 500, statusText: 'e' });
      expect(service.session()?.isMuted).toBe(false);
    });

    it('returns to ACTIVE when putting on hold fails', () => {
      startActive();
      service.toggleHold();
      expect(service.session()?.state).toBe('ON_HOLD');
      http.expectOne((r) => r.url.endsWith('/hold')).flush(null, { status: 500, statusText: 'e' });
      expect(service.session()?.state).toBe('ACTIVE');
      expect(service.session()?.holdStartedAt).toBeNull();
    });

    it('stays on hold when taking off hold fails', () => {
      startActive();
      service.toggleHold();
      http.expectOne((r) => r.url.endsWith('/hold')).flush(null);
      service.toggleHold();
      expect(service.session()?.state).toBe('ACTIVE');
      http.expectOne((r) => r.url.endsWith('/hold')).flush(null, { status: 500, statusText: 'e' });
      expect(service.session()?.state).toBe('ON_HOLD');
    });
  });

  describe('quiet call-control requests', () => {
    const ring = () =>
      service.incomingCall({
        contactId: 'c-1',
        customerName: 'x',
        customerPhone: '+48000000000',
      } as Parameters<SoftphoneService['incomingCall']>[0]);

    it('sends SKIP_ERROR_TOAST with hangup, hold and mute but not with answer', () => {
      ring();
      service.answerCall();
      const answer = http.expectOne((r) => r.url.endsWith('/answer'));
      expect(answer.request.context.get(SKIP_ERROR_TOAST)).toBe(false);
      answer.flush(null);

      service.toggleMute();
      const mute = http.expectOne((r) => r.url.endsWith('/mute'));
      expect(mute.request.context.get(SKIP_ERROR_TOAST)).toBe(true);
      mute.flush(null);

      service.toggleHold();
      const hold = http.expectOne((r) => r.url.endsWith('/hold'));
      expect(hold.request.context.get(SKIP_ERROR_TOAST)).toBe(true);
      hold.flush(null);

      service.hangupCall();
      const hangup = http.expectOne((r) => r.url.endsWith('/hangup'));
      expect(hangup.request.context.get(SKIP_ERROR_TOAST)).toBe(true);
      hangup.flush(null);
    });

    it('rejectCall request is quiet and a 403 keeps the card for a retry', () => {
      ring();
      service.rejectCall();
      const req = http.expectOne((r) => r.url.endsWith('/reject'));
      expect(req.request.context.get(SKIP_ERROR_TOAST)).toBe(true);
      req.flush(null, { status: 403, statusText: 'err' });
      expect(service.session()?.state).toBe('RINGING');
    });
  });

  describe('retryTwilioDevice', () => {
    const tokenReq = () => http.expectOne((r) => r.url.endsWith('/telephony/voice-token'));

    async function failedDevice() {
      const factory = vi.fn(() => fakeDevice(() => Promise.resolve()));
      stubDevice(factory);
      await init();
      handlers['error'](new Error('x'));
      return factory;
    }

    it('keeps the error visible while retrying, then clears it on `registered`', async () => {
      const factory = await failedDevice();
      const errors: unknown[] = [];

      const p = service.retryTwilioDevice();
      errors.push(service.twilioDeviceError());
      expect(service.twilioDeviceInitializing()).toBe(true);
      tokenReq().flush({ token: 't2', identity: 'agent-1' });
      await p;
      errors.push(service.twilioDeviceError());
      handlers['registered']();

      expect(errors).toEqual(['agent.softphone.errors.device', 'agent.softphone.errors.device']);
      expect(service.twilioDeviceError()).toBeNull();
      expect(service.twilioDeviceInitializing()).toBe(false);
      expect(factory).toHaveBeenCalledTimes(2);
      // the old Device is torn down, not left registered next to the new one
      expect(removeSpy).toHaveBeenCalledTimes(1);
      expect(destroySpy).toHaveBeenCalledTimes(1);
    });

    it('keeps the same error (never null) when the retry fails again', async () => {
      await failedDevice();
      const seen: unknown[] = [];
      const p = service.retryTwilioDevice();
      seen.push(service.twilioDeviceError());
      tokenReq().flush('boom', { status: 500, statusText: 'Server Error' });
      await p;
      seen.push(service.twilioDeviceError());
      expect(seen).toEqual(['agent.softphone.errors.device', 'agent.softphone.errors.tokenFetch']);
    });

    it('is a no-op during a call (no token request)', async () => {
      await failedDevice();
      service.session.set({ state: 'ACTIVE' } as never);
      await service.retryTwilioDevice();
      http.expectNone((r) => r.url.endsWith('/telephony/voice-token'));
      expect(destroySpy).not.toHaveBeenCalled();
    });

    it('does not destroy the Device when a call starts while the token is in flight', async () => {
      await failedDevice();
      const p = service.retryTwilioDevice();
      service.session.set({ state: 'RINGING' } as never);
      tokenReq().flush({ token: 't2', identity: 'agent-1' });
      await p;
      expect(destroySpy).not.toHaveBeenCalled();
    });

    it('coalesces concurrent calls and allows a new GET after the flight ends', async () => {
      const factory = vi.fn(() => fakeDevice(() => Promise.resolve()));
      stubDevice(factory);
      const a = service.retryTwilioDevice();
      const b = service.retryTwilioDevice();
      tokenReq().flush({ token: 't', identity: 'agent-1' });
      await Promise.all([a, b]);
      expect(factory).toHaveBeenCalledTimes(1);

      const c = service.retryTwilioDevice();
      tokenReq().flush({ token: 't3', identity: 'agent-1' });
      await c;
      expect(factory).toHaveBeenCalledTimes(2);
    });

    it('destroys a Device whose register() failed so a retry cannot leak it', async () => {
      stubDevice(() => fakeDevice(() => Promise.reject(new Error('nope'))));
      await init();
      expect(destroySpy).toHaveBeenCalledTimes(1);
    });

    it('resetForLogout during register() destroys that Device and leaves state clean', async () => {
      let release!: () => void;
      stubDevice(() => fakeDevice(() => new Promise<void>((r) => (release = r))));
      const p = service.initializeTwilioDevice();
      tokenReq().flush({ token: 't', identity: 'agent-1' });
      await Promise.resolve();
      service.resetForLogout();
      release();
      await p;
      expect(destroySpy).toHaveBeenCalledTimes(1);
      expect(service.twilioDeviceInitializing()).toBe(false);
      expect(service.twilioDeviceError()).toBeNull();
    });

    it('stale Device events after resetForLogout do not touch the new session state', async () => {
      let release!: () => void;
      stubDevice(() => fakeDevice(() => new Promise<void>((r) => (release = r))));
      const p = service.initializeTwilioDevice();
      tokenReq().flush({ token: 't', identity: 'agent-1' });
      await Promise.resolve();
      const old = { ...handlers };
      service.resetForLogout();
      release();
      await p;

      old['registered']();
      old['error'](new Error('late'));
      old['unregistered']();

      expect(service.twilioDeviceReady()).toBe(false);
      expect(service.twilioDeviceError()).toBeNull();
    });

    it('resetForLogout during the token fetch drops the stale init', async () => {
      const factory = vi.fn(() => fakeDevice(() => Promise.resolve()));
      stubDevice(factory);
      const p = service.initializeTwilioDevice();
      service.resetForLogout();
      tokenReq().flush({ token: 't', identity: 'agent-1' });
      await p;
      expect(factory).not.toHaveBeenCalled();
      // a fresh init after logout is not coalesced into the stale one
      const q = service.initializeTwilioDevice();
      tokenReq().flush({ token: 't', identity: 'agent-1' });
      await q;
      expect(factory).toHaveBeenCalledTimes(1);
    });
  });
});

describe('SoftphoneService callOrLegActive', () => {
  let service: SoftphoneService;

  interface Internals {
    activeCall: unknown;
  }

  function session(state: string) {
    return { state } as unknown as ReturnType<SoftphoneService['session']>;
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(SoftphoneService);
  });

  afterEach(() => service.ngOnDestroy());

  it.each(['RINGING', 'ACTIVE', 'ON_HOLD', 'TRANSFERRING'])('is true for session %s', (state) => {
    service.session.set(session(state));
    expect(service.callOrLegActive()).toBe(true);
    expect(service.isCallInProgress()).toBe(true);
  });

  it('is false for ENDED and for no session', () => {
    expect(service.callOrLegActive()).toBe(false);
    service.session.set(session('ENDED'));
    expect(service.callOrLegActive()).toBe(false);
    service.session.set(null);
    expect(service.callOrLegActive()).toBe(false);
  });

  it('is true when only a Twilio leg exists (outbound dialling, session still null)', () => {
    expect(service.session()).toBeNull();
    (service as unknown as Internals).activeCall = {};
    expect(service.callOrLegActive()).toBe(true);
    (service as unknown as Internals).activeCall = null;
    expect(service.callOrLegActive()).toBe(false);
  });
});

describe('SoftphoneService stored Twilio leg', () => {
  let service: SoftphoneService;

  interface Internals {
    activeCall: unknown;
    handleIncomingCall(call: unknown): void;
  }
  const internals = () => service as unknown as Internals;

  function fakeCall() {
    const handlers: Record<string, () => void> = {};
    return {
      handlers,
      on: (event: string, cb: () => void) => {
        handlers[event] = cb;
      },
      accept: vi.fn(),
      reject: vi.fn(),
    };
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(SoftphoneService);
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });

  afterEach(() => {
    service.ngOnDestroy();
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  it.each(['cancel', 'disconnect', 'reject'])('clears the current leg on %s', (event) => {
    const call = fakeCall();
    internals().handleIncomingCall(call);
    expect(service.callOrLegActive()).toBe(true);

    call.handlers[event]();

    expect(service.callOrLegActive()).toBe(false);
  });

  it('ignores an event of an old leg once a newer one is stored', () => {
    const oldCall = fakeCall();
    const newCall = fakeCall();
    internals().handleIncomingCall(oldCall);
    internals().handleIncomingCall(newCall);

    oldCall.handlers['cancel']();

    expect(internals().activeCall).toBe(newCall);
    expect(service.callOrLegActive()).toBe(true);
  });

  it('only ignores a leg without a session, also when ignore() throws', () => {
    vi.useFakeTimers();
    const call = { ...fakeCall(), ignore: vi.fn() };
    call.ignore.mockImplementation(() => {
      throw new Error('already cancelled');
    });
    internals().handleIncomingCall(call);

    vi.advanceTimersByTime(1500);

    expect(call.ignore).toHaveBeenCalled();
    expect(call.reject).not.toHaveBeenCalled();
    expect(service.callOrLegActive()).toBe(false);
  });

  it('clears the leg when rejectIncomingCall() hits a throwing reject()', () => {
    const call = fakeCall();
    call.reject.mockImplementation(() => {
      throw new Error('already cancelled');
    });
    internals().handleIncomingCall(call);

    service.rejectIncomingCall();

    expect(service.callOrLegActive()).toBe(false);
  });
});

describe('SoftphoneService transfer errors', () => {
  let service: SoftphoneService;
  let http: HttpTestingController;
  let failures: TransferFailure[];

  const targets = [
    ['AGENT', () => service.initiateBlindTransferToAgent('c-1', 'a-1', 'Ann', settled)],
    ['QUEUE', () => service.initiateBlindTransferToQueue('c-1', 'q-1', 'Sales', settled)],
    ['PHONE', () => service.initiateBlindTransfer('+15550100', settled)],
  ] as const;
  let settled: ReturnType<typeof vi.fn<() => void>>;

  const request = () => http.expectOne((r) => r.url.endsWith('/telephony/calls/c-1/transfer'));

  beforeEach(() => {
    vi.useFakeTimers();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(SoftphoneService);
    http = TestBed.inject(HttpTestingController);
    failures = [];
    settled = vi.fn<() => void>();
    service.transferFailed$.subscribe((f) => failures.push(f));
    service.incomingCall({
      contactId: 'c-1',
      customerName: 'x',
      customerPhone: '+15550100',
    } as Parameters<SoftphoneService['incomingCall']>[0]);
    service.session.set({ ...service.session()!, state: 'ACTIVE' });
  });

  afterEach(() => {
    service.ngOnDestroy();
    vi.useRealTimers();
  });

  describe.each(targets)('blind transfer to %s', (targetType, start) => {
    it('ends the call on success', () => {
      start();
      const req = request();
      expect(req.request.body).toMatchObject({ transferType: 'BLIND', targetType });
      req.flush({});
      expect(settled).toHaveBeenCalledOnce();
      vi.advanceTimersByTime(1500);
      expect(service.session()?.state).toBe('ENDED');
      vi.advanceTimersByTime(2000);
      expect(service.session()).toBeNull();
      expect(failures).toEqual([]);
    });

    it.each([
      [
        'a 4xx refusal',
        (status = 409) => request().flush({ detail: 'no' }, { status, statusText: 'e' }),
      ],
      ['a network error', () => request().error(new ProgressEvent('error'))],
    ])('keeps the call active on %s', (_name, fail) => {
      start();
      expect(service.session()?.state).toBe('TRANSFERRING');
      fail();
      expect(settled).toHaveBeenCalledOnce();
      vi.advanceTimersByTime(5000);
      expect(service.session()).toMatchObject({ state: 'ACTIVE', transferTarget: null });
      expect(service.session()!.duration).toBe(5);
      expect(failures.map((f) => f.targetType)).toEqual([targetType]);
    });

    it('skips the global toast', () => {
      start();
      expect(request().request.context.get(SKIP_ERROR_TOAST)).toBe(true);
    });
  });

  describe.each([
    [
      'AGENT',
      () => service.initiateAttendedTransferToAgent('c-1', 'a-1', 'Ann', settled),
      { agentId: 'a-1' },
    ],
    [
      'PHONE',
      () => service.initiateAttendedTransfer('+15550100', settled),
      { phoneNumber: '+15550100' },
    ],
  ] as const)('attended transfer to %s', (targetType, start, target) => {
    it('keeps the second leg and stays TRANSFERRING on success', () => {
      start();
      const req = request();
      expect(req.request.body).toEqual({ transferType: 'ATTENDED', targetType, ...target });
      req.flush({ secondLegCallId: 'leg-2' });
      expect(service.getSecondLegCallId()).toBe('leg-2');
      expect(service.session()?.state).toBe('TRANSFERRING');
      expect(settled).toHaveBeenCalledOnce();
    });

    it('returns to ACTIVE on a refusal', () => {
      start();
      request().flush({}, { status: 409, statusText: 'e' });
      expect(service.session()).toMatchObject({ state: 'ACTIVE', transferTarget: null });
      expect(service.getSecondLegCallId()).toBeNull();
      expect(failures.map((f) => f.targetType)).toEqual([targetType]);
      expect(settled).toHaveBeenCalledOnce();
    });

    it('ignores an error that arrives after the contact changed', () => {
      start();
      const req = request();
      service.session.set({ ...service.session()!, contactId: 'c-2' });
      req.flush({}, { status: 409, statusText: 'e' });
      expect(service.session()).toMatchObject({ contactId: 'c-2', state: 'TRANSFERRING' });
      expect(failures).toEqual([]);
    });
  });

  it('ignores the error of a cancelled attempt while the next one is in flight', () => {
    const firstSettled = vi.fn<() => void>();
    service.initiateAttendedTransfer('+15550100', firstSettled);
    const first = request();
    service.cancelTransfer();
    service.initiateAttendedTransfer('+15550101', settled);
    const second = request();

    first.flush({}, { status: 409, statusText: 'e' });
    expect(service.session()?.state).toBe('TRANSFERRING');
    expect(failures).toEqual([]);
    expect(firstSettled).not.toHaveBeenCalled();

    second.flush({ secondLegCallId: 'leg-2' });
    expect(service.getSecondLegCallId()).toBe('leg-2');
  });

  it('does not end a newer call when a blind transfer succeeds late', () => {
    service.initiateBlindTransferToQueue('c-1', 'q-1', 'Sales', settled);
    const req = request();
    service.remoteHangup();
    service.incomingCall({
      contactId: 'c-2',
      customerName: 'y',
      customerPhone: '+15550100',
    } as Parameters<SoftphoneService['incomingCall']>[0]);
    req.flush({});
    vi.advanceTimersByTime(5000);
    expect(service.session()).toMatchObject({ contactId: 'c-2', state: 'RINGING' });
  });

  it('does not revive a call the customer ended while the transfer was in flight', () => {
    service.initiateBlindTransferToQueue('c-1', 'q-1', 'Sales');
    service.remoteHangup();
    request().flush({}, { status: 404, statusText: 'e' });
    expect(service.session()?.state).toBe('ENDED');
  });
});
