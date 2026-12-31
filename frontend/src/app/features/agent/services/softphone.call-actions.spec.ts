import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import {
  CALL_ACTION_TIMEOUT_MS,
  CallActionFailure,
  SoftphoneService,
  TOKEN_REFRESH_RETRIES,
  TOKEN_REFRESH_RETRY_MS,
} from './softphone.service';
import { SKIP_ERROR_TOAST } from '../../../core/interceptors/error-handler.interceptor';

/** How a request can fail; `status` is what the failure event must carry. */
const FAILURES = [
  { name: 'a refusal', status: 409 },
  { name: 'a server error', status: 502 },
  { name: 'a network error', status: 0 },
];

describe('SoftphoneService call action failures (FE-221)', () => {
  let service: SoftphoneService;
  let http: HttpTestingController;
  let failures: CallActionFailure[];
  let confirmed: ReturnType<typeof vi.fn<() => void>>;

  const req = (suffix: string) => http.expectOne((r) => r.url.endsWith(suffix));
  const fail = (suffix: string, status: number) => {
    const request = req(suffix);
    if (status === 0) request.error(new ProgressEvent('error'));
    else request.flush({}, { status, statusText: 'e' });
  };
  const actions = () => failures.map((f) => f.action);

  const ring = (contactId = 'c-1') =>
    service.incomingCall({
      contactId,
      customerName: 'x',
      customerPhone: '+48XXXXXXXXX',
    } as Parameters<SoftphoneService['incomingCall']>[0]);
  const activate = () => service.session.set({ ...service.session()!, state: 'ACTIVE' });
  const consult = () => {
    service.initiateAttendedTransfer('+48XXXXXXXXX');
    req('/calls/c-1/transfer').flush({ secondLegCallId: 'leg-2' });
  };

  beforeEach(() => {
    vi.useFakeTimers();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(SoftphoneService);
    http = TestBed.inject(HttpTestingController);
    failures = [];
    service.actionFailed$?.subscribe((f) => failures.push(f));
    confirmed = vi.fn<() => void>();
    service.handoverConfirmed$.subscribe(confirmed);
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    vi.spyOn(console, 'log').mockImplementation(() => undefined);
    ring();
    activate();
  });

  afterEach(() => {
    service.ngOnDestroy();
    vi.useRealTimers();
  });

  describe('hang up', () => {
    it('ends the call once the server confirms, ignoring a second click meanwhile', () => {
      service.hangupCall();
      service.hangupCall();
      expect(service.session()?.state).toBe('ACTIVE');
      expect(service.isPending('hangup')).toBe(true);

      req('/calls/c-1/hangup').flush(null);

      expect(service.session()?.state).toBe('ENDED');
      vi.advanceTimersByTime(2000);
      expect(service.session()).toBeNull();
      expect(actions()).toEqual([]);
    });

    it.each(FAILURES)('keeps the call on $name and allows a retry', ({ status }) => {
      service.hangupCall();
      fail('/calls/c-1/hangup', status);
      vi.advanceTimersByTime(3000);

      expect(service.session()?.state).toBe('ACTIVE');
      expect(service.session()?.duration).toBe(0);
      expect(failures.map((f) => [f.action, f.error.status])).toEqual([['hangup', status]]);

      service.hangupCall();
      req('/calls/c-1/hangup').flush(null);
      expect(service.session()?.state).toBe('ENDED');
    });

    it('treats 404 as an already ended call', () => {
      service.hangupCall();
      fail('/calls/c-1/hangup', 404);
      expect(service.session()?.state).toBe('ENDED');
      expect(actions()).toEqual([]);
    });

    it('gives up on a request that never answers', () => {
      service.hangupCall();
      const request = req('/calls/c-1/hangup');
      vi.advanceTimersByTime(CALL_ACTION_TIMEOUT_MS);

      expect(request.cancelled).toBe(true);
      expect(service.session()?.state).toBe('ACTIVE');
      expect(service.isPending('hangup')).toBe(false);
      expect(actions()).toEqual(['hangup']);
    });

    it('ignores a late failure once the customer has hung up', () => {
      service.hangupCall();
      service.remoteHangup();
      fail('/calls/c-1/hangup', 502);
      expect(service.session()?.state).toBe('ENDED');
      expect(actions()).toEqual([]);
    });

    it('ignores a late success for a previous contact', () => {
      service.hangupCall();
      service.remoteHangup();
      ring('c-2');
      req('/calls/c-1/hangup').flush(null);
      expect(service.session()).toMatchObject({ contactId: 'c-2', state: 'RINGING' });
    });
  });

  describe('reject', () => {
    beforeEach(() => service.session.set({ ...service.session()!, state: 'RINGING' }));

    it('ends the ringing call once the server confirms, without a second request', () => {
      service.rejectCall();
      service.rejectCall();
      expect(service.session()?.state).toBe('RINGING');
      expect(service.isPending('reject')).toBe(true);
      req('/calls/c-1/reject').flush(null);
      expect(service.session()).toBeNull();
      expect(actions()).toEqual([]);
    });

    it.each(FAILURES)('keeps the call on $name and allows a retry', ({ status }) => {
      service.rejectCall();
      fail('/calls/c-1/reject', status);
      expect(service.session()?.state).toBe('RINGING');
      expect(failures.map((f) => [f.action, f.error.status])).toEqual([['reject', status]]);

      service.rejectCall();
      req('/calls/c-1/reject').flush(null);
      expect(service.session()).toBeNull();
    });

    it('stays silent on 404 and after logout', () => {
      service.rejectCall();
      fail('/calls/c-1/reject', 404);
      expect(service.session()).toBeNull();

      ring();
      service.rejectCall();
      service.resetForLogout();
      fail('/calls/c-1/reject', 502);

      expect(actions()).toEqual([]);
    });
  });

  const toggles = [
    {
      action: 'hold',
      path: '/hold',
      prepare: () => undefined,
      run: () => service.toggleHold(),
      before: { state: 'ACTIVE' },
      after: { state: 'ON_HOLD' },
    },
    {
      action: 'resume',
      path: '/hold',
      prepare: () => {
        service.toggleHold();
        req('/hold').flush(null);
      },
      run: () => service.toggleHold(),
      before: { state: 'ON_HOLD' },
      after: { state: 'ACTIVE' },
    },
    {
      action: 'mute',
      path: '/mute',
      prepare: () => undefined,
      run: () => service.toggleMute(),
      before: { isMuted: false },
      after: { isMuted: true },
    },
    {
      action: 'unmute',
      path: '/mute',
      prepare: () => {
        service.toggleMute();
        req('/mute').flush(null);
      },
      run: () => service.toggleMute(),
      before: { isMuted: true },
      after: { isMuted: false },
    },
  ];

  describe.each(toggles)('$action', ({ action, path, prepare, run, before, after }) => {
    beforeEach(() => prepare());

    it('keeps the new state on success and sends one request per settled click', () => {
      run();
      run();
      req(path).flush(null);
      expect(service.session()).toMatchObject(after);
      expect(actions()).toEqual([]);
    });

    it.each(FAILURES)('rolls back on $name and reports it once', ({ status }) => {
      run();
      fail(path, status);
      expect(service.session()).toMatchObject(before);
      expect(failures.map((f) => [f.action, f.error.status])).toEqual([[action, status]]);
    });

    it('ignores a failure that arrives after the contact changed', () => {
      run();
      service.remoteHangup();
      ring('c-2');
      fail(path, 500);
      expect(service.session()).toMatchObject({
        contactId: 'c-2',
        state: 'RINGING',
        isMuted: false,
      });
      expect(actions()).toEqual([]);
    });
  });

  describe('complete attended transfer', () => {
    const bridge = '/calls/c-1/bridge/leg-2';
    let settled: ReturnType<typeof vi.fn<() => void>>;

    beforeEach(() => {
      settled = vi.fn<() => void>();
      consult();
    });

    it('ends the call on success, with the global toast off', () => {
      service.completeAttendedTransfer(settled);
      const request = req(bridge);
      expect(request.request.context.get(SKIP_ERROR_TOAST)).toBe(true);
      request.flush(null);

      expect(service.session()?.state).toBe('ENDED');
      expect(settled).toHaveBeenCalledOnce();
      expect(actions()).toEqual([]);
    });

    it.each(FAILURES)('stays TRANSFERRING on $name, ready for a retry', ({ status }) => {
      service.completeAttendedTransfer(settled);
      fail(bridge, status);
      vi.advanceTimersByTime(5000);

      expect(service.session()?.state).toBe('TRANSFERRING');
      expect(service.getSecondLegCallId()).toBe('leg-2');
      expect(settled).toHaveBeenCalledOnce();
      expect(failures.map((f) => [f.action, f.error.status])).toEqual([['bridge', status]]);

      service.completeAttendedTransfer();
      req(bridge).flush(null);
      expect(service.session()?.state).toBe('ENDED');
    });

    it('does not cancel while the bridge is in flight', () => {
      service.completeAttendedTransfer();
      service.cancelTransfer();
      http.expectNone((r) => r.url.endsWith('/hangup'));
      expect(service.session()?.state).toBe('TRANSFERRING');
      req(bridge).flush(null);
    });

    it('does not revive a session that ended while the bridge was in flight', () => {
      service.completeAttendedTransfer(settled);
      const request = req(bridge);
      service.remoteHangup();
      vi.advanceTimersByTime(2000);
      request.flush(null);

      expect(service.session()).toBeNull();
      expect(settled).toHaveBeenCalledOnce();
    });
  });

  describe('bridge done on the server, response lost', () => {
    const bridge = '/calls/c-1/bridge/leg-2';
    const loseBridge = (status = 0) => {
      service.completeAttendedTransfer();
      fail(bridge, status);
    };
    const expectHandedOver = () => {
      expect(service.session()?.state).toBe('ENDED');
      expect(actions()).toEqual(['bridge', 'bridgeHandedOver']);
      service.hangupCall();
      http.expectNone((r) => r.url.endsWith('/calls/c-1/hangup'));
    };

    beforeEach(() => consult());

    it('completes on the idempotent 204 of the retry', () => {
      loseBridge();
      service.completeAttendedTransfer();
      req(bridge).flush(null, { status: 204, statusText: 'No Content' });

      expect(service.session()?.state).toBe('ENDED');
      expect(actions()).toEqual(['bridge']);
    });

    it('no longer reads 409 on the retry as handed over', () => {
      loseBridge();
      service.completeAttendedTransfer();
      fail(bridge, 409);

      expect(service.session()?.state).toBe('TRANSFERRING');
      expect(service.isBridgeUnconfirmed()).toBe(true);
      expect(actions()).toEqual(['bridge', 'bridgeUnconfirmed']);
    });

    it('asks the bridge again when the cancel answers 403, and completes on 204', () => {
      loseBridge(502);
      service.cancelTransfer();
      fail('/calls/leg-2/hangup', 403);
      expect(service.session()?.state).toBe('TRANSFERRING');
      req(bridge).flush(null);

      expect(service.session()?.state).toBe('ENDED');
      expect(confirmed).toHaveBeenCalledOnce();
      expect(actions()).toEqual(['bridge']);
      service.hangupCall();
      http.expectNone((r) => r.url.endsWith('/calls/c-1/hangup'));
    });

    it('closes locally when that bridge answers 403 too', () => {
      loseBridge(502);
      service.cancelTransfer();
      fail('/calls/leg-2/hangup', 403);
      fail(bridge, 403);
      expectHandedOver();
    });

    it.each([0, 404, 409, 502])('stays unconfirmed when that bridge fails with %i', (status) => {
      loseBridge(502);
      service.cancelTransfer();
      fail('/calls/leg-2/hangup', 403);
      fail(bridge, status);

      expect(service.session()?.state).toBe('TRANSFERRING');
      expect(service.isHangupBlocked()).toBe(true);
      expect(actions()).toEqual(['bridge', status === 409 ? 'bridgeUnconfirmed' : 'bridge']);
    });

    it('does not end the call on 0 then 404: retry and cancel stay available', () => {
      loseBridge();
      service.completeAttendedTransfer();
      fail(bridge, 404);
      vi.advanceTimersByTime(5000);

      expect(service.session()?.state).toBe('TRANSFERRING');
      expect(service.getSecondLegCallId()).toBe('leg-2');
      expect(service.isPending('bridge')).toBe(false);
      expect(service.isPending('cancel')).toBe(false);
      expect(actions()).toEqual(['bridge', 'bridge']);
    });

    it('treats 404 on cancel as an ended leg, not as a handover', () => {
      loseBridge();
      service.cancelTransfer();
      fail('/calls/leg-2/hangup', 404);

      expect(service.session()?.state).toBe('ACTIVE');
      expect(service.isHangupBlocked()).toBe(false);
      expect(actions()).toEqual(['bridge']);
    });

    it('treats a timed-out bridge the same way', () => {
      service.completeAttendedTransfer();
      req(bridge);
      vi.advanceTimersByTime(CALL_ACTION_TIMEOUT_MS);
      expect(service.isBridgeUnconfirmed()).toBe(true);
    });

    it('never hangs up the original contact while the bridge is in flight or unconfirmed', () => {
      service.completeAttendedTransfer();
      service.hangupCall();
      fail(bridge, 0);
      service.hangupCall();

      http.expectNone((r) => r.url.endsWith('/hangup'));
      expect(service.session()?.state).toBe('TRANSFERRING');
    });

    it('allows a hang-up again once the consultation is cancelled', () => {
      loseBridge();
      service.cancelTransfer();
      req('/calls/leg-2/hangup').flush(null);
      expect(service.isHangupBlocked()).toBe(false);

      service.hangupCall();
      req('/calls/c-1/hangup').flush(null);
    });

    it('keeps reading 409 as a refusal when nothing was lost before', () => {
      loseBridge(409);
      expect(service.isBridgeUnconfirmed()).toBe(false);
      expect(service.session()?.state).toBe('TRANSFERRING');
      expect(actions()).toEqual(['bridge']);
    });
  });

  describe('CALL_CONSULT_TRANSFERRED (BE-466)', () => {
    const bridge = '/calls/c-1/bridge/leg-2';
    const event = { contactId: 'c-1', callId: 'CA-1', secondLegCallId: 'leg-2' };
    /** Ended once, nothing hung up, and no failure shown. */
    const expectCompleted = () => {
      expect(service.session()?.state).toBe('ENDED');
      service.hangupCall();
      http.expectNone((r) => r.url.endsWith('/hangup'));
    };

    beforeEach(() => consult());

    it('completes before the response; the response then changes nothing', () => {
      const settled = vi.fn<() => void>();
      service.completeAttendedTransfer(settled);
      const request = req(bridge);
      service.confirmHandover(event);
      expect(service.session()?.state).toBe('ENDED');
      vi.advanceTimersByTime(1500);
      request.flush(null);
      vi.advanceTimersByTime(500);

      expect(service.session()).toBeNull();
      expect(settled).toHaveBeenCalledOnce();
      expect(confirmed).not.toHaveBeenCalled();
      expect(actions()).toEqual([]);
    });

    it('is ignored after a successful response, and when it is sent again', () => {
      service.completeAttendedTransfer();
      req(bridge).flush(null);
      vi.advanceTimersByTime(1500);
      service.confirmHandover(event);
      service.confirmHandover(event);
      vi.advanceTimersByTime(500);

      expect(service.session()).toBeNull();
      expect(confirmed).not.toHaveBeenCalled();
    });

    it('completes instead of a lost response and says so', () => {
      service.completeAttendedTransfer();
      fail(bridge, 0);
      service.confirmHandover(event);
      service.confirmHandover(event);

      expectCompleted();
      expect(confirmed).toHaveBeenCalledOnce();
    });

    it('completes while a cancel is in flight, whatever the cancel then answers', () => {
      service.cancelTransfer();
      const cancel = req('/calls/leg-2/hangup');
      service.confirmHandover(event);
      cancel.flush({}, { status: 403, statusText: 'e' });

      expectCompleted();
      expect(confirmed).toHaveBeenCalledOnce();
      expect(actions()).toEqual([]);
    });

    it('completes when the panel is already back to ACTIVE', () => {
      service.restoreToActiveAfterConsultCancel();
      service.confirmHandover(event);
      expectCompleted();
    });

    it('matches the original leg id when the session still carries it', () => {
      service.confirmHandover({ ...event, contactId: 'other', callId: 'c-1' });
      expectCompleted();
    });

    it.each([
      { name: 'another contact', patch: { contactId: 'c-9', callId: 'CA-9' } },
      { name: 'another consultation leg', patch: { secondLegCallId: 'leg-9' } },
    ])('ignores an event for $name', ({ patch }) => {
      service.confirmHandover({ ...event, ...patch });
      expect(service.session()?.state).toBe('TRANSFERRING');
    });

    it('ignores the event in a tab that did not run the consultation', () => {
      ring('c-2');
      service.confirmHandover({ ...event, contactId: 'c-2' });
      expect(service.session()?.state).toBe('RINGING');

      activate();
      service.confirmHandover({ ...event, contactId: 'c-2', secondLegCallId: 'leg-9' });
      expect(service.session()?.state).toBe('ACTIVE');
    });
  });

  describe('hang up refused while the bridge outcome is unknown (BE-466)', () => {
    const bridge = '/calls/c-1/bridge/leg-2';
    const loseThenRestore = () => {
      consult();
      service.completeAttendedTransfer();
      fail(bridge, 502);
      // The consultation is ended server-side: the panel forgets the unconfirmed bridge.
      service.restoreToActiveAfterConsultCancel();
    };

    it('502 on hang-up brings the bridge retry back, keeping the session', () => {
      loseThenRestore();
      service.hangupCall();
      fail('/calls/c-1/hangup', 502);

      expect(service.session()?.state).toBe('TRANSFERRING');
      expect(service.isBridgeUnconfirmed()).toBe(true);
      expect(service.getSecondLegCallId()).toBe('leg-2');
      expect(actions()).toEqual(['bridge', 'bridgeRetryNeeded']);

      service.completeAttendedTransfer();
      req(bridge).flush(null);
      expect(service.session()?.state).toBe('ENDED');
    });

    it('a plain 502 without a lost bridge stays an ordinary failed hang-up', () => {
      service.hangupCall();
      fail('/calls/c-1/hangup', 502);

      expect(service.session()?.state).toBe('ACTIVE');
      expect(actions()).toEqual(['hangup']);
    });

    it('a cancelled consultation is forgotten', () => {
      consult();
      service.completeAttendedTransfer();
      fail(bridge, 502);
      service.cancelTransfer();
      req('/calls/leg-2/hangup').flush(null);
      service.hangupCall();
      fail('/calls/c-1/hangup', 502);

      expect(service.session()?.state).toBe('ACTIVE');
      expect(actions()).toEqual(['bridge', 'hangup']);
    });

    it.each([
      { status: 502, action: 'bridgeRetryNeeded' },
      { status: 409, action: 'bridgeUnconfirmed' },
    ])('explains a cancel answered with $status', ({ status, action }) => {
      consult();
      service.completeAttendedTransfer();
      fail(bridge, 502);
      service.cancelTransfer();
      fail('/calls/leg-2/hangup', status);

      expect(service.session()?.state).toBe('TRANSFERRING');
      expect(actions()).toEqual(['bridge', action]);
    });

    it('a failed reject of a new ringing call gives one message and no live call', () => {
      ring('c-7');
      service.rejectCall();
      fail('/calls/c-7/reject', 502);

      expect(service.session()?.state).toBe('RINGING');
      expect(actions()).toEqual(['reject']);
    });
  });

  describe('consultation leg bookkeeping', () => {
    it('ignores the leg hang-up when CALL_CONSULT_CANCELLED overtakes the cancel response', () => {
      consult();
      service.cancelTransfer();
      service.restoreToActiveAfterConsultCancel();

      expect(service.isDroppedConsultLeg('leg-2')).toBe(true);
      req('/calls/leg-2/hangup').flush(null);
      expect(service.session()?.state).toBe('ACTIVE');
    });

    it('does not carry the leg into the next call after the customer hangs up', () => {
      consult();
      service.remoteHangup();
      expect(service.getSecondLegCallId()).toBeNull();
      expect(service.isDroppedConsultLeg('leg-2')).toBe(true);

      ring('c-9');
      expect(service.getSecondLegCallId()).toBeNull();
    });

    it('forgets the leg when a new call replaces the consultation', () => {
      consult();
      ring('c-9');
      expect(service.getSecondLegCallId()).toBeNull();
    });

    it('keeps the current call locked when an answer for an earlier one arrives late', () => {
      service.hangupCall();
      const first = req('/calls/c-1/hangup');
      service.remoteHangup();
      ring('c-2');
      activate();
      service.hangupCall();
      first.flush(null);

      expect(service.isPending('hangup')).toBe(true);
      req('/calls/c-2/hangup').flush(null);
    });
  });

  describe('cancel transfer', () => {
    let cancelled: ReturnType<typeof vi.fn<() => void>>;
    beforeEach(() => (cancelled = vi.fn<() => void>()));

    it('returns to ACTIVE once the consultation leg is down', () => {
      consult();
      service.cancelTransfer(cancelled);
      service.cancelTransfer(cancelled);
      expect(service.session()?.state).toBe('TRANSFERRING');

      req('/calls/leg-2/hangup').flush(null);

      expect(service.session()).toMatchObject({ state: 'ACTIVE', transferTarget: null });
      expect(service.isDroppedConsultLeg('leg-2')).toBe(true);
      expect(cancelled).toHaveBeenCalledOnce();
      expect(actions()).toEqual([]);
    });

    it.each(FAILURES)('stays TRANSFERRING on $name, ready for a retry', ({ status }) => {
      consult();
      service.cancelTransfer(cancelled);
      fail('/calls/leg-2/hangup', status);

      expect(service.session()?.state).toBe('TRANSFERRING');
      expect(service.getSecondLegCallId()).toBe('leg-2');
      expect(cancelled).not.toHaveBeenCalled();
      expect(failures.map((f) => [f.action, f.error.status])).toEqual([['consultCancel', status]]);

      service.cancelTransfer(cancelled);
      req('/calls/leg-2/hangup').flush(null);
      expect(service.session()?.state).toBe('ACTIVE');
    });

    it('treats 404 as a leg that is already down', () => {
      consult();
      service.cancelTransfer(cancelled);
      fail('/calls/leg-2/hangup', 404);
      expect(service.session()?.state).toBe('ACTIVE');
      expect(actions()).toEqual([]);
    });

    it('drops the leg that arrives after a cancel, leaving the ACTIVE session alone', () => {
      service.initiateAttendedTransfer('+48XXXXXXXXX');
      const transfer = req('/calls/c-1/transfer');
      service.cancelTransfer(cancelled);
      expect(cancelled).toHaveBeenCalledOnce();

      transfer.flush({ secondLegCallId: 'leg-2' });

      expect(service.session()?.state).toBe('ACTIVE');
      expect(service.getSecondLegCallId()).toBeNull();
      req('/calls/leg-2/hangup').flush(null);
      expect(actions()).toEqual([]);
    });

    it('goes back to the consultation when the late leg cannot be dropped', () => {
      service.initiateAttendedTransfer('+48XXXXXXXXX');
      const transfer = req('/calls/c-1/transfer');
      service.cancelTransfer();
      transfer.flush({ secondLegCallId: 'leg-2' });
      fail('/calls/leg-2/hangup', 502);

      expect(service.session()?.state).toBe('TRANSFERRING');
      expect(service.getSecondLegCallId()).toBe('leg-2');
      expect(actions()).toEqual(['consultCancel']);
    });

    it('drops the leg of a call the customer ended while it was being dialled', () => {
      service.initiateAttendedTransfer('+48XXXXXXXXX');
      const transfer = req('/calls/c-1/transfer');
      service.remoteHangup();
      transfer.flush({ secondLegCallId: 'leg-2' });
      fail('/calls/leg-2/hangup', 0);

      expect(service.session()?.state).toBe('ENDED');
      expect(actions()).toEqual(['consultLeft']);
    });

    it('ends the call when a cancelled blind transfer succeeds anyway', () => {
      service.initiateBlindTransfer('+48XXXXXXXXX');
      const transfer = req('/calls/c-1/transfer');
      service.cancelTransfer();
      expect(service.session()?.state).toBe('ACTIVE');

      transfer.flush({});
      vi.advanceTimersByTime(1500);

      expect(service.session()?.state).toBe('ENDED');
    });

    it('a late blind success wins over a second transfer, whose failure is then ignored', () => {
      const transferFailures: unknown[] = [];
      service.transferFailed$.subscribe((f) => transferFailures.push(f));
      service.initiateBlindTransfer('+48XXXXXXXXX');
      const first = req('/calls/c-1/transfer');
      service.cancelTransfer();
      service.initiateBlindTransfer('+48YYYYYYYYY');
      const second = req('/calls/c-1/transfer');

      first.flush({});
      second.flush({}, { status: 409, statusText: 'e' });
      service.cancelTransfer();
      vi.advanceTimersByTime(1500);

      expect(service.session()?.state).toBe('ENDED');
      expect(transferFailures).toEqual([]);
    });
  });

  describe('token refresh', () => {
    const REFRESH_MS = 3_300_000;
    const tokenReq = () => req('/telephony/voice-token');
    let updateToken: ReturnType<typeof vi.fn>;

    beforeEach(async () => {
      updateToken = vi.fn();
      service.session.set(null);
      vi.spyOn(
        service as unknown as { createTwilioDevice: () => unknown },
        'createTwilioDevice',
      ).mockReturnValue({
        on: () => undefined,
        register: () => Promise.resolve(),
        removeAllListeners: () => undefined,
        destroy: () => undefined,
        updateToken,
      });
      const init = service.initializeTwilioDevice();
      tokenReq().flush({ token: 't1', identity: 'agent-1' });
      await init;
    });

    const failAllAttempts = () => {
      for (let attempt = 0; attempt <= TOKEN_REFRESH_RETRIES; attempt++) {
        if (attempt > 0) vi.advanceTimersByTime(TOKEN_REFRESH_RETRY_MS);
        const request = tokenReq();
        expect(request.request.context.get(SKIP_ERROR_TOAST)).toBe(true);
        request.flush({}, { status: 503, statusText: 'e' });
      }
    };

    it('recovers within the retries without telling the agent', () => {
      vi.advanceTimersByTime(REFRESH_MS);
      tokenReq().flush({}, { status: 503, statusText: 'e' });
      vi.advanceTimersByTime(TOKEN_REFRESH_RETRY_MS);
      tokenReq().flush({ token: 't2', identity: 'agent-1' });

      expect(updateToken).toHaveBeenCalledWith('t2');
      expect(service.twilioDeviceError()).toBeNull();
      expect(actions()).toEqual([]);
    });

    it.each([401, 403, 404])('does not retry on %i', (status) => {
      vi.advanceTimersByTime(REFRESH_MS);
      tokenReq().flush({}, { status, statusText: 'e' });
      vi.advanceTimersByTime(TOKEN_REFRESH_RETRY_MS);

      http.expectNone((r) => r.url.endsWith('/telephony/voice-token'));
      expect(actions()).toEqual(status === 401 ? [] : ['tokenRefresh']);
    });

    it('gives up on a token request that never answers and retries', () => {
      vi.advanceTimersByTime(REFRESH_MS);
      const hanging = tokenReq();
      vi.advanceTimersByTime(CALL_ACTION_TIMEOUT_MS);
      expect(hanging.cancelled).toBe(true);

      vi.advanceTimersByTime(TOKEN_REFRESH_RETRY_MS);
      tokenReq().flush({ token: 't2', identity: 'agent-1' });
      expect(updateToken).toHaveBeenCalledWith('t2');
    });

    it('stops retrying on logout', () => {
      vi.advanceTimersByTime(REFRESH_MS);
      tokenReq().flush({}, { status: 503, statusText: 'e' });
      service.resetForLogout();
      vi.advanceTimersByTime(TOKEN_REFRESH_RETRY_MS * TOKEN_REFRESH_RETRIES);

      http.expectNone((r) => r.url.endsWith('/telephony/voice-token'));
      expect(actions()).toEqual([]);
    });

    it('reports once after the last retry, then clears when a later refresh works', () => {
      vi.advanceTimersByTime(REFRESH_MS);
      failAllAttempts();

      expect(service.twilioDeviceError()).toBe('agent.softphone.errors.tokenRefresh');
      expect(actions()).toEqual(['tokenRefresh']);

      // Up to the next tick of the schedule, which the retries have already eaten into.
      vi.advanceTimersByTime(REFRESH_MS - TOKEN_REFRESH_RETRIES * TOKEN_REFRESH_RETRY_MS);
      tokenReq().flush({ token: 't3', identity: 'agent-1' });
      expect(service.twilioDeviceError()).toBeNull();
      expect(updateToken).toHaveBeenCalledWith('t3');
    });
  });
});
