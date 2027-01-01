import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import type { Call as TwilioCall } from '@twilio/voice-sdk';
import { ANSWER_LEG_HOLD_MS, CALL_ACTION_TIMEOUT_MS, SoftphoneService } from './softphone.service';

/** FE-226: a ringing copy of a call that may have been answered in another tab or device. */
describe('SoftphoneService ringing copy (FE-226)', () => {
  let service: SoftphoneService;
  let http: HttpTestingController;
  let elsewhere: string[];
  let rejected: string[];
  let failures: string[];

  const reject = (callId = 'c-1') =>
    http.expectOne((q) => q.url.endsWith(`/calls/${callId}/reject`));
  const alreadyAnswered = () =>
    reject().flush({ error: 'ALREADY_ANSWERED' }, { status: 409, statusText: 'Conflict' });
  const ring = (contactId = 'c-1') =>
    service.incomingCall({
      contactId,
      customerName: 'x',
      customerPhone: '+48XXXXXXXXX',
    } as Parameters<SoftphoneService['incomingCall']>[0]);
  const answeredByAgent = (callId: string, contactId: string | null) =>
    service.answeredByAgent({ callId, contactId });
  /** A Twilio leg ringing in this tab, with its SDK listeners. */
  const leg = () => {
    const handlers: Record<string, () => void> = {};
    const call = {
      on: (event: string, handler: () => void) => (handlers[event] = handler),
      accept: vi.fn(),
      reject: vi.fn(),
      ignore: vi.fn(),
      disconnect: vi.fn(),
    };
    (service as unknown as { handleIncomingCall(c: TwilioCall): void }).handleIncomingCall(
      call as unknown as TwilioCall,
    );
    return { ...call, emit: (event: string) => handlers[event]?.() };
  };

  beforeEach(() => {
    vi.useFakeTimers();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(SoftphoneService);
    http = TestBed.inject(HttpTestingController);
    elsewhere = [];
    rejected = [];
    failures = [];
    service.answeredElsewhere$.subscribe((id) => elsewhere.push(id));
    service.callRejected$.subscribe((id) => rejected.push(id));
    service.actionFailed$.subscribe((f) => failures.push(f.action));
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });

  afterEach(() => {
    service.ngOnDestroy();
    http.verify();
    vi.useRealTimers();
  });

  it('keeps ringing in a single tab however long it takes, and Reject rejects', () => {
    // Outbound: the server has the contact ACTIVE as soon as the customer picks up.
    ring();
    vi.advanceTimersByTime(60_000);
    expect(service.session()?.state).toBe('RINGING');

    service.rejectCall();
    reject().flush(null);
    expect(service.session()).toBeNull();
    expect(rejected).toEqual(['c-1']);
    expect(elsewhere).toEqual([]);
  });

  describe('reject', () => {
    it('drops a stale copy on 409 ALREADY_ANSWERED, sending no /hangup', () => {
      ring();
      const stale = leg();
      service.rejectCall();
      alreadyAnswered();

      expect(service.session()).toBeNull();
      expect(elsewhere).toEqual(['c-1']);
      expect(rejected).toEqual([]);
      expect(failures).toEqual([]);
      expect(stale.ignore).toHaveBeenCalledTimes(1);
      expect(stale.reject).not.toHaveBeenCalled();
      http.expectNone((q) => q.url.endsWith('/hangup'));
    });

    it('treats another 409 as a failure that can be retried', () => {
      ring();
      service.rejectCall();
      reject().flush({ error: 'OTHER' }, { status: 409, statusText: 'Conflict' });
      expect(service.session()?.state).toBe('RINGING');
      expect(failures).toEqual(['reject']);
    });

    it('keeps the card for a retry when the request never answers', () => {
      ring();
      service.rejectCall();
      const request = reject();
      vi.advanceTimersByTime(CALL_ACTION_TIMEOUT_MS);
      expect(request.cancelled).toBe(true);
      expect(service.session()?.state).toBe('RINGING');
      expect(service.isPending('reject')).toBe(false);
    });

    it('rejects the Twilio leg only once the server has confirmed', () => {
      ring();
      service.rejectCall();
      const arriving = leg();
      vi.advanceTimersByTime(1500);
      expect(arriving.reject).not.toHaveBeenCalled();

      reject().flush(null);
      expect(arriving.reject).toHaveBeenCalledTimes(1);
    });

    it('cannot be answered while the reject is in flight', () => {
      ring();
      service.rejectCall();
      service.answerCall();
      expect(service.session()?.state).toBe('RINGING');
      reject().flush(null);
    });

    it('leaves a newer ringing call alone when its response comes late', () => {
      ring();
      service.rejectCall();
      const late = reject();
      ring('c-2');
      late.flush(null);
      expect(service.session()?.contactId).toBe('c-2');
      expect(rejected).toEqual([]);
    });
  });

  it('keeps the card and says why when another tab is still answering', () => {
    ring();
    service.rejectCall();
    reject().flush({ error: 'ANSWER_IN_PROGRESS' }, { status: 409, statusText: 'Conflict' });
    expect(service.session()?.state).toBe('RINGING');
    expect(elsewhere).toEqual([]);
    expect(failures).toEqual(['rejectWhileAnswering']);

    service.rejectCall();
    reject().flush(null);
    expect(service.session()).toBeNull();
  });

  describe('CALL_ANSWERED_BY_AGENT', () => {
    it.each([
      ['contactId', 'CA-1', 'c-1'],
      ['callId (consultation leg)', 'c-1', 'original'],
    ])('drops the ringing copy matched by %s', (_by, callId, contactId) => {
      ring();
      const stale = leg();
      answeredByAgent(callId, contactId);
      expect(service.session()).toBeNull();
      expect(elsewhere).toEqual(['c-1']);
      expect(stale.ignore).toHaveBeenCalled();
      expect(stale.reject).not.toHaveBeenCalled();
    });

    it('keeps an unrelated or newer ringing call, also of the same customer call', () => {
      // Transferred back: same Twilio call, new contact.
      ring('c-2');
      answeredByAgent('CA-1', 'c-1');
      answeredByAgent('CA-1', null);
      expect(service.session()?.contactId).toBe('c-2');
      expect(elsewhere).toEqual([]);
    });

    it('is ignored by the tab that answered', () => {
      ring();
      service.answerCall();
      answeredByAgent('CA-1', 'c-1');
      expect(service.session()?.state).toBe('ACTIVE');
      expect(elsewhere).toEqual([]);
      http.expectOne((q) => q.url.endsWith('/answer')).flush(null);
    });

    it('beating the 409 gives one notice', () => {
      ring();
      service.rejectCall();
      const late = reject();
      answeredByAgent('CA-1', 'c-1');
      late.flush({ error: 'ALREADY_ANSWERED' }, { status: 409, statusText: 'Conflict' });
      expect(elsewhere).toEqual(['c-1']);
    });

    it('never reject()s a leg this tab has no call for', () => {
      ring();
      answeredByAgent('CA-1', 'c-1');
      const late = leg();
      vi.advanceTimersByTime(1500);
      expect(late.ignore).toHaveBeenCalled();
      expect(late.reject).not.toHaveBeenCalled();
    });
  });

  describe('answer', () => {
    const answer = () => http.expectOne((q) => q.url.endsWith('/calls/c-1/answer'));

    it('accepts a ringing leg only after the server has taken the answer', () => {
      ring();
      const ringing = leg();
      service.answerCall();
      expect(ringing.accept).not.toHaveBeenCalled();
      answer().flush(null);
      expect(ringing.accept).toHaveBeenCalledTimes(1);
      vi.advanceTimersByTime(ANSWER_LEG_HOLD_MS);
      expect(ringing.accept).toHaveBeenCalledTimes(1);
    });

    it('holds a leg arriving during the request, then accepts it', () => {
      ring();
      service.answerCall();
      const arriving = leg();
      expect(arriving.accept).not.toHaveBeenCalled();
      answer().flush(null);
      expect(arriving.accept).toHaveBeenCalledTimes(1);
    });

    it('accepts a leg that arrives after the answer at once', () => {
      ring();
      service.answerCall();
      answer().flush(null);
      expect(leg().accept).toHaveBeenCalledTimes(1);
    });

    it.each([0, 502])('does not accept on an unknown outcome (status %i)', (status) => {
      ring();
      const ringing = leg();
      service.answerCall();
      if (status === 0) answer().error(new ProgressEvent('error'));
      else answer().flush({}, { status, statusText: 'e' });
      http.expectOne((q) => q.url.endsWith('/session')).flush({ answeredByAgent: false });
      vi.advanceTimersByTime(ANSWER_LEG_HOLD_MS);

      expect(ringing.accept).not.toHaveBeenCalled();
      expect(ringing.ignore).not.toHaveBeenCalled();
      expect(service.session()?.state).toBe('RINGING');
      expect(failures).toEqual(['answer']);
    });

    it('does not keep the agent without audio when the request hangs', () => {
      ring();
      const ringing = leg();
      service.answerCall();
      const request = answer();
      vi.advanceTimersByTime(ANSWER_LEG_HOLD_MS);
      expect(ringing.accept).toHaveBeenCalledTimes(1);
      request.flush(null);
      expect(ringing.accept).toHaveBeenCalledTimes(1);
    });

    it('disconnects the leg when the refusal comes after the fallback accept', () => {
      ring();
      const ringing = leg();
      service.answerCall();
      vi.advanceTimersByTime(ANSWER_LEG_HOLD_MS);
      answer().flush({}, { status: 409, statusText: 'Conflict' });
      expect(ringing.disconnect).toHaveBeenCalledTimes(1);
      expect(service.callOrLegActive()).toBe(false);
    });

    it('drops the fallback accept when the call ends first', () => {
      ring();
      const ringing = leg();
      service.answerCall();
      service.remoteHangup();
      vi.advanceTimersByTime(ANSWER_LEG_HOLD_MS);
      expect(ringing.accept).not.toHaveBeenCalled();
      answer().flush(null);
      expect(ringing.accept).not.toHaveBeenCalled();
    });

    it('rolls back on CALL_BEING_REJECTED without accepting or rejecting the leg', () => {
      const refused: number[] = [];
      service.answerRefused$.subscribe((r) => refused.push(r.status));
      ring();
      const ringing = leg();
      service.answerCall();
      answer().flush({ error: 'CALL_BEING_REJECTED' }, { status: 409, statusText: 'Conflict' });
      vi.advanceTimersByTime(ANSWER_LEG_HOLD_MS);

      expect(service.session()).toBeNull();
      expect(refused).toEqual([409]);
      expect(ringing.accept).not.toHaveBeenCalled();
      expect(ringing.reject).not.toHaveBeenCalled();
      expect(ringing.ignore).toHaveBeenCalled();
    });
  });

  it('a Twilio cancel alone does not drop the ringing card', () => {
    ring();
    leg().emit('cancel');
    expect(service.session()?.state).toBe('RINGING');
  });
});
