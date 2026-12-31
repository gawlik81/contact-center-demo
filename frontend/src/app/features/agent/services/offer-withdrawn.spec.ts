import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Router, provideRouter } from '@angular/router';
import { TranslocoService } from '@jsverse/transloco';
import { Subject, of } from 'rxjs';
import { CallLifecycleService } from './call-lifecycle.service';
import { SoftphoneService } from './softphone.service';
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

/** BE-433: a dialer / callback call offered to this browser, and taken back by the server. */
describe('dialer / callback offer (BE-433)', () => {
  let softphone: SoftphoneService;
  let lifecycle: CallLifecycleService;
  let alerts: IncomingCallAlertService;
  let store: ContactTabStore;
  let events$: Subject<WsEvent>;

  const status = {
    changeStatus: vi.fn((_s: string, _o?: object) => of(null)),
    currentStatus: signal('AVAILABLE'),
    isChanging: signal(false),
    resync: vi.fn(),
  };
  const notifications = { info: vi.fn(), warning: vi.fn(), error: vi.fn() };
  const leg = () => ({
    on: vi.fn(),
    accept: vi.fn(),
    ignore: vi.fn(),
    disconnect: vi.fn(),
    reject: vi.fn(),
  });
  type Leg = ReturnType<typeof leg>;

  const offer = () =>
    events$.next({
      eventType: 'CALL_OUTBOUND',
      payload: {
        contactId: 'c-1',
        customerName: 'Jan',
        customerPhone: '+48000000000',
        queueName: '',
      },
    });
  const sdkLeg = (call: Leg) =>
    (softphone as unknown as { handleIncomingCall(c: unknown): void }).handleIncomingCall(call);
  const withdraw = (reason: string) => {
    events$.next({
      eventType: 'CALL_OFFER_WITHDRAWN',
      payload: { callId: 'CA1', contactId: 'c-1', reason },
    });
    TestBed.tick();
  };
  const request = (action: string) =>
    TestBed.inject(HttpTestingController).expectOne((r) => r.url.endsWith(`/c-1/${action}`));
  const conflict = (action: string, error: string) => {
    request(action).flush({ error, detail: 'x' }, { status: 409, statusText: 'Conflict' });
    TestBed.tick();
  };
  const answer = () => {
    lifecycle.answerRingingCall();
    TestBed.tick();
  };
  const expectGone = () => {
    expect(softphone.session()).toBeNull();
    expect(store.tabs()).toEqual([]);
    expect(alerts.pendingAlert()).toBeNull();
    TestBed.inject(HttpTestingController).expectNone((r) => r.url.endsWith('/hangup'));
  };

  beforeEach(() => {
    vi.clearAllMocks();
    events$ = new Subject<WsEvent>();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([errorHandlerInterceptor])),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: WebSocketService, useValue: { events$ } },
        { provide: AgentStatusService, useValue: status },
        { provide: NotificationService, useValue: notifications },
        { provide: TranslocoService, useValue: { translate: (k: string) => k } },
        { provide: AgentRecoveryService, useValue: {} },
        {
          provide: CustomerLookupService,
          useValue: { evict: vi.fn(), lookupByPhone: () => of(null) },
        },
        { provide: AsyncContactAcceptService, useValue: {} },
      ],
    });
    softphone = TestBed.inject(SoftphoneService);
    store = TestBed.inject(ContactTabStore);
    alerts = TestBed.inject(IncomingCallAlertService);
    lifecycle = TestBed.inject(CallLifecycleService);
    vi.spyOn(document, 'querySelector').mockReturnValue(null);
    vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
  });

  afterEach(() => {
    vi.restoreAllMocks();
    softphone.ngOnDestroy();
  });

  it('a web takeover rings, holds the leg until Answer and accepts it after the 200', () => {
    const call = leg();
    offer();
    sdkLeg(call);
    expect(softphone.session()?.state).toBe('RINGING');
    expect(store.tabs()).toHaveLength(1);

    answer();
    expect(call.accept).not.toHaveBeenCalled();
    expect(status.changeStatus).not.toHaveBeenCalled();

    request('answer').flush({});
    TestBed.tick();
    expect(call.accept).toHaveBeenCalledOnce();
    expect(status.changeStatus).toHaveBeenCalledExactlyOnceWith('BUSY', {
      yieldToMissedOffer: true,
    });
  });

  it.each([
    ['NO_ANSWER', 'info'],
    ['REJECTED', 'info'],
    ['UNREACHABLE', 'warning'],
    ['CANCELED', 'info'],
  ] as const)('%s removes the ringing card once, with one notice', (reason, severity) => {
    const call = leg();
    offer();
    sdkLeg(call);
    withdraw(reason);
    withdraw(reason);

    expectGone();
    expect(call.ignore).toHaveBeenCalledOnce();
    expect(call.reject).not.toHaveBeenCalled();
    expect(notifications[severity]).toHaveBeenCalledExactlyOnceWith(
      `agent.incomingCall.withdrawn.${reason}`,
    );
    expect(status.changeStatus).not.toHaveBeenCalled();
    expect(status.resync).toHaveBeenCalledOnce();
  });

  it('after Answer: drops the call without ACW, BUSY or a status restore', () => {
    const call = leg();
    offer();
    sdkLeg(call);
    answer();
    withdraw('NO_ANSWER');
    request('answer').flush({});
    TestBed.tick();

    expectGone();
    expect(call.accept).not.toHaveBeenCalled();
    expect(status.changeStatus).not.toHaveBeenCalled();
  });

  it('disconnects a leg that was already accepted', () => {
    const call = leg();
    offer();
    sdkLeg(call);
    answer();
    request('answer').flush({});
    TestBed.tick();
    withdraw('NO_ANSWER');

    expectGone();
    expect(call.disconnect).toHaveBeenCalledOnce();
    expect(status.changeStatus).not.toHaveBeenCalledWith('AFTER_CONTACT');
  });

  it('says nothing about the REJECTED of the reject pressed here', () => {
    offer();
    lifecycle.rejectRingingCall();
    TestBed.tick();
    withdraw('REJECTED');
    request('reject').flush(null);

    expectGone();
    expect(notifications.info).not.toHaveBeenCalled();
  });

  it('a withdrawal that overtakes CALL_OUTBOUND leaves no ghost card', () => {
    withdraw('UNREACHABLE');
    offer();

    expectGone();
    expect(notifications.warning).not.toHaveBeenCalled();
  });

  it('leaves another call alone', () => {
    offer();
    events$.next({
      eventType: 'CALL_OFFER_WITHDRAWN',
      payload: { callId: 'CA2', contactId: 'c-2', reason: 'CANCELED' },
    });

    expect(softphone.session()?.state).toBe('RINGING');
    expect(store.tabs()).toHaveLength(1);
  });

  it.each([
    ['OFFERED_ON_PHONE', 'agent.incomingCall.offeredOnPhone'],
    ['OFFER_GONE', 'agent.incomingCall.offerGone'],
  ])('/answer 409 %s removes the card without an error toast or restore', (code, key) => {
    status.currentStatus.set('AVAILABLE');
    offer();
    answer();
    conflict('answer', code);

    expectGone();
    expect(notifications.warning).not.toHaveBeenCalled();
    expect(notifications.error).not.toHaveBeenCalled();
    expect(notifications.info).toHaveBeenCalledExactlyOnceWith(key);
    expect(status.changeStatus).not.toHaveBeenCalled();
    expect(status.resync).toHaveBeenCalledOnce();
  });

  it('/answer keeps the global toast for other 409s', () => {
    offer();
    answer();
    conflict('answer', 'CALL_BEING_REJECTED');

    expect(notifications.warning).toHaveBeenCalledOnce();
  });

  it.each(['reject', 'hangup'] as const)(
    '/%s 409 OFFER_GONE removes the card silently',
    (action) => {
      offer();
      if (action === 'reject') lifecycle.rejectRingingCall();
      else {
        answer();
        request('answer').flush({});
        TestBed.tick();
        softphone.hangupCall();
      }
      conflict(action, 'OFFER_GONE');

      expect(softphone.session()).toBeNull();
      expect(store.tabs()).toEqual([]);
      expect(notifications.warning).not.toHaveBeenCalled();
      expect(notifications.error).not.toHaveBeenCalled();
      expect(status.changeStatus).not.toHaveBeenCalledWith('AFTER_CONTACT');
    },
  );

  it('hang-up 409 CALL_NOT_CONNECTED keeps the call and allows a retry', () => {
    offer();
    answer();
    request('answer').flush({});
    TestBed.tick();
    softphone.hangupCall();
    conflict('hangup', 'CALL_NOT_CONNECTED');

    expect(softphone.session()?.state).toBe('ACTIVE');
    expect(store.tabs()).toHaveLength(1);
    expect(notifications.warning).toHaveBeenCalledExactlyOnceWith(
      'agent.softphone.errors.action.hangupNotConnected',
    );

    softphone.hangupCall();
    request('hangup').flush(null);
    expect(softphone.session()?.state).toBe('ENDED');
  });

  describe('customer hangs up after Answer, before the leg connected', () => {
    const hangup = () => {
      events$.next({ eventType: 'CALL_HANGUP', payload: { contactId: 'c-1', callId: 'CA1' } });
      TestBed.tick();
    };
    const answered = () => {
      offer();
      sdkLeg(leg());
      answer();
      request('answer').flush({});
      TestBed.tick();
      status.changeStatus.mockClear();
    };

    afterEach(() => status.currentStatus.set('AVAILABLE'));

    it('CANCELED then CALL_HANGUP: no disposition card, no status change', () => {
      answered();
      withdraw('CANCELED');
      hangup();

      expectGone();
      expect(store.wrappingTab()).toBeFalsy();
      expect(status.changeStatus).not.toHaveBeenCalled();
    });

    it('CALL_HANGUP first: the disposition card is taken back and ACW undone', () => {
      answered();
      hangup();
      status.currentStatus.set('AFTER_CONTACT');
      withdraw('CANCELED');

      expectGone();
      expect(store.wrappingTab()).toBeFalsy();
      expect(status.changeStatus).toHaveBeenLastCalledWith('AVAILABLE', { silent: true });
    });
  });
});
