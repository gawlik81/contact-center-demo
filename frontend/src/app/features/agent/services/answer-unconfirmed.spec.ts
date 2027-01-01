import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Router, provideRouter } from '@angular/router';
import { TranslocoService } from '@jsverse/transloco';
import { Subject, of } from 'rxjs';
import { CallLifecycleService } from './call-lifecycle.service';
import {
  ANSWER_CHECK_TIMEOUT_MS,
  CALL_ACTION_TIMEOUT_MS,
  SoftphoneService,
} from './softphone.service';
import { IncomingCallAlertService } from './incoming-call-alert.service';
import { ContactTabStore } from './contact-tab.store';
import { AgentStatusService } from './agent-status.service';
import { AgentRecoveryService } from './agent-recovery.service';
import { CustomerLookupService } from './customer-lookup.service';
import { AsyncContactAcceptService } from './async-contact-accept.service';
import { WebSocketService } from '../../../core/services/websocket.service';
import { NotificationService } from '../../../core/services/notification.service';
import { errorHandlerInterceptor } from '../../../core/interceptors/error-handler.interceptor';
import { WsEvent } from '../models/ws-event.model';

/** FE-223: an answer the server did not confirm is not an answered call. */
describe('unconfirmed answer (FE-223)', () => {
  let softphone: SoftphoneService;
  let lifecycle: CallLifecycleService;
  let alerts: IncomingCallAlertService;
  let http: HttpTestingController;
  let events$: Subject<WsEvent>;
  let answered: string[];

  const currentStatus = signal('AVAILABLE');
  const status = {
    changeStatus: vi.fn((next: string, _o?: object) => {
      currentStatus.set(next);
      return of(null);
    }),
    currentStatus,
    isChanging: signal(false),
    resync: vi.fn(),
  };
  const notifications = { info: vi.fn(), warning: vi.fn(), error: vi.fn() };
  const toasts = () =>
    [notifications.info, notifications.warning, notifications.error].flatMap((f) =>
      f.mock.calls.map((c) => c[0]),
    );
  const leg = () => ({
    on: vi.fn(),
    accept: vi.fn(),
    ignore: vi.fn(),
    disconnect: vi.fn(),
    reject: vi.fn(),
    status: vi.fn(() => 'open'),
  });
  const sdkLeg = () => {
    const call = leg();
    // The SDK reports 'pending' until accept().
    call.status.mockImplementation(() => (call.accept.mock.calls.length ? 'open' : 'pending'));
    (softphone as unknown as { handleIncomingCall(c: unknown): void }).handleIncomingCall(call);
    return call;
  };

  const request = (action: string) => http.expectOne((r) => r.url.endsWith(`/c-1/${action}`));
  const answer = () => {
    lifecycle.answerRingingCall();
    TestBed.tick();
  };
  const fail = (failure: number | 'timeout') => {
    const req = request('answer');
    if (failure === 'timeout') vi.advanceTimersByTime(CALL_ACTION_TIMEOUT_MS);
    else if (failure === 0) req.error(new ProgressEvent('error'));
    else req.flush({ detail: 'Błąd' }, { status: failure, statusText: 'e' });
  };
  const check = (answeredByAgent: boolean) => {
    request('session').flush({ answeredByAgent });
    TestBed.tick();
  };
  const unconfirmed = (failure: number | 'timeout' = 0) => {
    answer();
    fail(failure);
    check(false);
  };
  const answeredByAgent = () => {
    events$.next({
      eventType: 'CALL_ANSWERED_BY_AGENT',
      payload: { callId: 'CA1', contactId: 'c-1' },
    });
    TestBed.tick();
  };
  const KEY = 'agent.softphone.errors.action.';

  beforeEach(() => {
    vi.useFakeTimers();
    vi.clearAllMocks();
    currentStatus.set('AVAILABLE');
    status.isChanging.set(false);
    events$ = new Subject<WsEvent>();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([errorHandlerInterceptor])),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: WebSocketService, useValue: { events$, onConnect: () => of() } },
        { provide: AgentStatusService, useValue: status },
        { provide: NotificationService, useValue: notifications },
        { provide: TranslocoService, useValue: { translate: (k: string) => k } },
        { provide: CustomerLookupService, useValue: { evict: vi.fn(), lookupByPhone: () => of() } },
        { provide: AsyncContactAcceptService, useValue: {} },
        { provide: AgentRecoveryService, useValue: {} },
      ],
    });
    vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    vi.spyOn(console, 'log').mockImplementation(() => undefined);
    softphone = TestBed.inject(SoftphoneService);
    alerts = TestBed.inject(IncomingCallAlertService);
    TestBed.inject(ContactTabStore).tabs.set([]);
    http = TestBed.inject(HttpTestingController);
    lifecycle = TestBed.inject(CallLifecycleService);
    answered = [];
    softphone.answered$.subscribe((id) => answered.push(id));
    events$.next({
      eventType: 'CALL_INCOMING',
      payload: {
        contactId: 'c-1',
        customerName: 'Jan',
        customerPhone: '+48000000000',
        queueName: '',
      },
    });
    TestBed.tick();
  });

  afterEach(() => {
    softphone.ngOnDestroy();
    http.verify();
    vi.useRealTimers();
  });

  it('a confirmed answer accepts the leg, without a check or a message', () => {
    const call = sdkLeg();
    answer();
    request('answer').flush({});
    TestBed.tick();

    expect(softphone.session()?.state).toBe('ACTIVE');
    expect(call.accept).toHaveBeenCalledTimes(1);
    expect(status.changeStatus).toHaveBeenCalledWith('BUSY', expect.anything());
    expect(toasts()).toEqual([]);
  });

  it.each([0, 500, 502, 503])(
    '%s: the call rings again with one message, and can be answered again',
    (failure) => {
      const call = sdkLeg();
      unconfirmed(failure);

      expect(softphone.session()?.state).toBe('RINGING');
      expect(call.accept).not.toHaveBeenCalled();
      expect(answered).toEqual([]);
      expect(alerts.pendingAlert()).toEqual(
        expect.objectContaining({ contactId: 'c-1', kind: 'PHONE' }),
      );
      expect(toasts()).toEqual([KEY + 'answer']);
      expect(currentStatus()).toBe('AVAILABLE');

      answer();
      request('answer').flush({});
      TestBed.tick();
      expect(softphone.session()?.state).toBe('ACTIVE');
      expect(call.accept).toHaveBeenCalledTimes(1);
    },
  );

  it('a timeout with no audio yet rings again, and the leg waits for the retry', () => {
    unconfirmed('timeout');
    const call = sdkLeg();

    expect(softphone.session()?.state).toBe('RINGING');
    expect(call.accept).not.toHaveBeenCalled();
    expect(toasts()).toEqual([KEY + 'answer']);
    answer();
    request('answer').flush({});
    expect(call.accept).toHaveBeenCalledTimes(1);
  });

  it('puts the status back when the fallback had already moved the agent to BUSY', () => {
    answer();
    fail('timeout');
    TestBed.tick();
    check(false);
    expect(currentStatus()).toBe('AVAILABLE');
    expect(softphone.session()?.state).toBe('RINGING');
  });

  const LOST = 'agent.incomingCall.answerNotVerified';
  const AGAIN = KEY + 'answerAgain';
  const cancel = (call: ReturnType<typeof sdkLeg>) => {
    (call.on.mock.calls.find(([event]) => event === 'cancel')![1] as () => void)();
    TestBed.tick();
  };
  /** Nothing can be hung up from a ringing card, and nothing was accepted. */
  const expectRingingAgain = () => {
    expect(softphone.session()?.state).toBe('RINGING');
    expect(alerts.pendingAlert()).toEqual(
      expect.objectContaining({ contactId: 'c-1', kind: 'PHONE' }),
    );
    expect(currentStatus()).toBe('AVAILABLE');
    expect(answered).toEqual([]);
    http.expectNone((r) => r.url.endsWith('/hangup'));
  };
  /** The card is gone, nothing was accepted and nothing was said about the call to the server. */
  const expectGivenUp = (call: ReturnType<typeof sdkLeg>) => {
    expect(softphone.session()).toBeNull();
    expect(TestBed.inject(ContactTabStore).tabs()).toEqual([]);
    expect(alerts.pendingAlert()).toBeNull();
    expect(call.accept).not.toHaveBeenCalled();
    expect(call.reject).not.toHaveBeenCalled();
    expect(answered).toEqual([]);
    softphone.hangupCall();
    http.expectNone((r) => r.url.endsWith('/hangup'));
  };
  const retry = () => {
    answer();
    request('answer').flush({});
    TestBed.tick();
  };

  it('answered on the server with the leg still pending: rings again, and Answer connects', () => {
    const call = sdkLeg();
    answer();
    fail(0);
    check(true);

    expectRingingAgain();
    expect(call.accept).not.toHaveBeenCalled();
    expect(call.ignore).not.toHaveBeenCalled();
    expect(toasts()).toEqual([AGAIN]);

    retry();
    expect(softphone.session()?.state).toBe('ACTIVE');
    expect(call.accept).toHaveBeenCalledTimes(1);
    expect(currentStatus()).toBe('BUSY');
  });

  it('answered on the server before any leg: rings again and takes the leg on the retry', () => {
    answer();
    fail(0);
    check(true);
    expectRingingAgain();

    const call = sdkLeg();
    expect(call.accept).not.toHaveBeenCalled();
    retry();
    expect(call.accept).toHaveBeenCalledTimes(1);
  });

  it('own event and a hanging response: no auto-accept, then a ringing card that answers', () => {
    const call = sdkLeg();
    answer();
    answeredByAgent();
    request('answer');
    vi.advanceTimersByTime(10_000);
    expect(call.accept).not.toHaveBeenCalled();
    vi.advanceTimersByTime(CALL_ACTION_TIMEOUT_MS - 10_000);
    TestBed.tick();

    expectRingingAgain();
    expect(toasts()).toEqual([AGAIN]);
    retry();
    expect(call.accept).toHaveBeenCalledTimes(1);
    expect(softphone.session()?.state).toBe('ACTIVE');
  });

  it('counts an event that arrives during the session check', () => {
    answer();
    fail(0);
    answeredByAgent();
    check(false);

    expectRingingAgain();
    expect(toasts()).toEqual([AGAIN]);
  });

  it('does not let the 10 s fallback take the leg once the request has failed', () => {
    const call = sdkLeg();
    answer();
    fail(0);
    vi.advanceTimersByTime(ANSWER_CHECK_TIMEOUT_MS);
    request('session');
    TestBed.tick();

    expect(call.accept).not.toHaveBeenCalled();
    expectRingingAgain();
  });

  it('gives up when the leg was cancelled because another tab took the call', () => {
    const call = sdkLeg();
    answer();
    cancel(call);
    answeredByAgent();
    fail(0);

    expectGivenUp(call);
    expect(toasts()).toEqual([LOST]);
    expect(status.resync).toHaveBeenCalled();
  });

  it('gives up when the leg of the ringing-again card is cancelled', () => {
    const call = sdkLeg();
    answer();
    fail(0);
    check(true);
    cancel(call);

    expectGivenUp(call);
    expect(toasts().sort()).toEqual([AGAIN, LOST].sort());
  });

  it('a retry whose leg is cancelled before the 200 drops the card instead of going ACTIVE', () => {
    const call = sdkLeg();
    unconfirmed();
    answer();
    cancel(call);
    request('answer').flush({});
    TestBed.tick();

    expectGivenUp(call);
    expect(toasts().sort()).toEqual([KEY + 'answer', LOST].sort());
  });

  it('a late CALL_ANSWERED_BY_AGENT keeps the ringing card and says once to press Answer', () => {
    const call = sdkLeg();
    unconfirmed();
    answeredByAgent();
    answeredByAgent();

    expectRingingAgain();
    expect(call.ignore).not.toHaveBeenCalled();
    expect(toasts().sort()).toEqual([AGAIN, KEY + 'answer'].sort());
  });

  it('Reject refused with ALREADY_ANSWERED keeps the card while the leg is pending', () => {
    sdkLeg();
    unconfirmed();
    lifecycle.rejectRingingCall();
    request('reject').flush({ error: 'ALREADY_ANSWERED' }, { status: 409, statusText: 'Conflict' });
    TestBed.tick();

    expect(softphone.session()?.state).toBe('RINGING');
    expect(toasts().sort()).toEqual([AGAIN, KEY + 'answer'].sort());
    http.expectNone((r) => r.url.endsWith('/hangup'));
  });

  it('a late 200 after hang-up keeps the card and its disposition, although the leg was cancelled', () => {
    const call = sdkLeg();
    answer();
    const req = request('answer');
    cancel(call);
    softphone.remoteHangup();
    TestBed.tick();
    const store = TestBed.inject(ContactTabStore);
    expect(store.tabs()[0].status).toBe('WRAPPING');

    req.flush({});
    TestBed.tick();

    expect(softphone.session()?.state).toBe('ENDED');
    expect(store.tabs()[0].status).toBe('WRAPPING');
    expect(toasts()).toEqual([]);
  });

  it('a late failure of an earlier answer leaves the hold of the newer call running', () => {
    answer();
    const first = request('answer');
    softphone.incomingCall({
      contactId: 'c-2',
      customerName: 'Ola',
      customerPhone: '+48000000001',
      queueName: '',
    });
    const call = sdkLeg();
    softphone.answerCall();
    const second = http.expectOne((r) => r.url.endsWith('/c-2/answer'));

    first.error(new ProgressEvent('error'));
    request('session').flush({ answeredByAgent: false });
    vi.advanceTimersByTime(10_000);

    expect(call.accept).toHaveBeenCalledTimes(1);
    second.flush({});
  });

  it('logout forgets the unsettled answer', () => {
    answer();
    const req = request('answer');
    softphone.resetForLogout();
    const fields = softphone as unknown as Record<string, unknown>;
    expect(fields['answerRequestOpen']).toBeNull();
    expect(fields['answerSeenByServer']).toBeNull();
    expect(fields['answerNotConfirmed']).toBeNull();
    req.flush({});
  });

  it('a 2xx after the event is this tab: the held leg is accepted', () => {
    const call = sdkLeg();
    answer();
    answeredByAgent();
    request('answer').flush({});
    TestBed.tick();

    expect(call.accept).toHaveBeenCalledTimes(1);
    expect(softphone.session()?.state).toBe('ACTIVE');
    expect(toasts()).toEqual([]);
  });

  it('connected audio is evidence: a registered answer is taken silently', () => {
    const call = sdkLeg();
    answer();
    const req = request('answer');
    vi.advanceTimersByTime(10_000);
    req.error(new ProgressEvent('error'));
    check(true);

    expect(softphone.session()?.state).toBe('ACTIVE');
    expect(call.disconnect).not.toHaveBeenCalled();
    expect(answered).toEqual(['c-1']);
    expect(toasts()).toEqual([]);
  });

  it('a leg still connecting is kept without claiming audio, and dropped if cancelled', () => {
    const call = sdkLeg();
    answer();
    const req = request('answer');
    vi.advanceTimersByTime(10_000);
    call.status.mockImplementation(() => 'connecting');
    req.error(new ProgressEvent('error'));
    check(false);

    expect(softphone.session()?.state).toBe('ACTIVE');
    expect(answered).toEqual([]);
    expect(toasts()).toEqual([KEY + 'answerNeutral']);

    cancel(call);
    expect(softphone.session()).toBeNull();
    http.expectNone((r) => r.url.endsWith('/hangup'));
  });

  it('says nothing about audio on a call put on hold without it', () => {
    answer();
    fail(0);
    softphone.session.set({ ...softphone.session()!, state: 'ON_HOLD' });
    check(false);

    expect(softphone.session()?.state).toBe('ON_HOLD');
    expect(answered).toEqual([]);
    expect(toasts()).toEqual([KEY + 'answerNeutral']);
  });

  it.each([
    [404, 'agent.incomingCall.endedBeforeAnswer'],
    [403, 'agent.incomingCall.offerGone'],
  ])('a %i from the session check drops the card instead of ringing', (code, message) => {
    const call = sdkLeg();
    answer();
    fail(0);
    request('session').flush({}, { status: code, statusText: 'e' });
    TestBed.tick();

    expectGivenUp(call);
    expect(toasts()).toEqual([message]);
  });

  it('answering again while the status restore is in flight still ends BUSY', () => {
    answer();
    fail('timeout');
    TestBed.tick();
    // The restore PATCH is in flight: a second change would be dropped by AgentStatusService.
    status.changeStatus.mockImplementationOnce((next: string) => {
      status.isChanging.set(true);
      setTimeout(() => {
        currentStatus.set(next);
        status.isChanging.set(false);
      }, 1000);
      return of(null);
    });
    check(false);
    answer();
    request('answer').flush({});
    TestBed.tick();
    vi.advanceTimersByTime(2000);

    expect(currentStatus()).toBe('BUSY');
  });

  it.each(['fails', 'hangs'])('stays unconfirmed when the check %s, with one message', (how) => {
    answer();
    fail(0);
    const req = request('session');
    if (how === 'fails') req.error(new ProgressEvent('error'));
    else vi.advanceTimersByTime(ANSWER_CHECK_TIMEOUT_MS);
    TestBed.tick();

    expect(softphone.session()?.state).toBe('RINGING');
    expect(toasts()).toEqual([KEY + 'answer']);
  });

  it('keeps a leg the agent is already connected on, with one message', () => {
    const call = sdkLeg();
    answer();
    const req = request('answer');
    vi.advanceTimersByTime(10_000);
    expect(call.accept).toHaveBeenCalledTimes(1);
    req.error(new ProgressEvent('error'));
    check(false);

    expect(softphone.session()?.state).toBe('ACTIVE');
    expect(call.disconnect).not.toHaveBeenCalled();
    expect(answered).toEqual([]);
    expect(toasts()).toEqual([KEY + 'answerUnchecked']);
  });

  it('says nothing when the customer hung up while the answer was being checked', () => {
    answer();
    fail(0);
    softphone.remoteHangup();
    check(false);
    expect(softphone.session()?.state).toBe('ENDED');
    expect(toasts()).toEqual([]);
  });

  it('401 drops the card as before, with no check and no message', () => {
    answer();
    fail(401);
    TestBed.tick();
    expect(softphone.session()).toBeNull();
    expect(toasts()).toEqual([]);
  });

  it('a refusal (409) still gives the one global toast and no check', () => {
    answer();
    request('answer').flush({ code: 'NO_DIAL_TARGET' }, { status: 409, statusText: 'Conflict' });
    TestBed.tick();
    expect(softphone.session()).toBeNull();
    expect(toasts()).toEqual(['agent.softphone.errors.answer.noDialTarget']);
  });
});
