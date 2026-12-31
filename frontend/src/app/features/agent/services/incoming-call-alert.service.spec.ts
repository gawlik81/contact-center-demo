import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { HttpClient } from '@angular/common/http';
import { TranslocoService } from '@jsverse/transloco';
import { Subject, defer, of, throwError } from 'rxjs';
import {
  IncomingCallAlert,
  IncomingCallAlertService,
  PARK_TOAST_WINDOW_MS,
  STALE_CALL_INCOMING_WINDOW_MS,
} from './incoming-call-alert.service';
import { SoftphoneService } from './softphone.service';
import { ContactTabStore, MAX_TOTAL_TABS } from './contact-tab.store';
import { ACCEPT_RETRY_BASE_MS, ACCEPT_RETRY_COUNT } from './async-contact-accept.service';
import { ContactDraftStore } from './contact-draft.store';
import { ContactService } from './contact.service';
import { AgentRecoveryService } from './agent-recovery.service';
import { AgentStatusService } from './agent-status.service';
import { CustomerLookupService } from './customer-lookup.service';
import { WebSocketService } from '../../../core/services/websocket.service';
import { NotificationService } from '../../../core/services/notification.service';
import { CallSession } from '../models/call-session.model';
import { WsEvent } from '../models/ws-event.model';

beforeAll(() => {
  // jsdom does not implement media playback; the ringtone calls play()/pause().
  HTMLMediaElement.prototype.play = () => Promise.resolve();
  HTMLMediaElement.prototype.pause = () => undefined;
});

@Component({ template: '' })
class BlankComponent {}

/** Cold request: every (re)subscription is one HTTP attempt, answered from `answers` in order. */
function attempts(answers: ({ status: number } | null)[]) {
  const counter = { n: 0 };
  const request = defer(() => {
    const answer = answers[Math.min(counter.n, answers.length - 1)];
    counter.n++;
    return answer ? throwError(() => answer) : of(null);
  });
  return { counter, request };
}

describe('IncomingCallAlertService', () => {
  let service: IncomingCallAlertService;
  let store: ContactTabStore;
  let router: Router;
  let events$: Subject<WsEvent>;
  const session = signal<CallSession | null>(null);
  const rejectPending = signal(false);
  const softphone = {
    session,
    incomingCall: vi.fn(),
    updateCustomerName: vi.fn(),
    isPending: () => rejectPending(),
  };
  const notifications = { warning: vi.fn(), info: vi.fn() };
  const contactApi = { acceptContact: vi.fn() };
  const lookupByPhone = vi.fn();

  const ringing = (contactId: string): CallSession => ({
    contactId,
    customerName: 'Jan',
    customerPhone: '+48123456789',
    queueName: 'Sprzedaz',
    state: 'RINGING',
    startedAt: null,
    duration: 0,
    isMuted: false,
    holdStartedAt: null,
    holdDuration: 0,
    transferTarget: null,
  });

  const phoneAlert = (): IncomingCallAlert => ({
    kind: 'PHONE',
    contactId: 'c-phone',
    customerName: 'Jan',
    customerPhone: '+48123456789',
    queueName: '',
    receivedAt: new Date(),
  });

  const setup = async (url: string) => {
    vi.clearAllMocks();
    session.set(null);
    contactApi.acceptContact.mockReturnValue(of(null));
    lookupByPhone.mockReturnValue(of(null));
    events$ = new Subject<WsEvent>();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([
          { path: 'agent/desktop', component: BlankComponent },
          { path: 'agent/customers', component: BlankComponent },
        ]),
        { provide: WebSocketService, useValue: { events$ } },
        { provide: NotificationService, useValue: notifications },
        { provide: TranslocoService, useValue: { translate: (k: string) => k } },
        { provide: SoftphoneService, useValue: softphone },
        { provide: ContactService, useValue: contactApi },
        { provide: HttpClient, useValue: { get: vi.fn(), post: vi.fn() } },
        {
          provide: AgentStatusService,
          useValue: { currentStatus: signal('AVAILABLE'), statusEpisode: signal(0) },
        },
        { provide: CustomerLookupService, useValue: { evict: vi.fn(), lookupByPhone } },
      ],
    });
    router = TestBed.inject(Router);
    await router.navigateByUrl(url);
    store = TestBed.inject(ContactTabStore);
    store.tabs.set([]);
    service = TestBed.inject(IncomingCallAlertService);
    TestBed.tick();
  };

  const emitAssigned = (type: 'PHONE' | 'EMAIL' | 'SOCIAL', contactId: string) =>
    events$.next({
      eventType: 'CONTACT_ASSIGNED',
      payload: { contactId, type, customerName: 'Anna', customerIdentifier: 'anna@example.com' },
    } as WsEvent);

  describe('ringtone while a reject is in flight (FE-226)', () => {
    it('stops on the click, and returns only if the reject fails', async () => {
      await setup('/agent/customers');
      const audio = service as unknown as { playAudio(): void; stopAudio(): void };
      const play = vi.spyOn(audio, 'playAudio');
      const stop = vi.spyOn(audio, 'stopAudio');
      session.set(ringing('c-phone'));
      service.pendingAlert.set(phoneAlert());
      TestBed.tick();

      rejectPending.set(true);
      TestBed.tick();
      expect(stop).toHaveBeenCalled();
      expect(play).not.toHaveBeenCalled();
      expect(service.pendingAlert()).not.toBeNull();

      rejectPending.set(false);
      TestBed.tick();
      expect(play).toHaveBeenCalledTimes(1);

      rejectPending.set(true);
      TestBed.tick();
      session.set(null);
      rejectPending.set(false);
      TestBed.tick();
      expect(play).toHaveBeenCalledTimes(1);
    });
  });

  describe('CALL_CONSULT_CANCELLED', () => {
    const cancelled = (callId: string) =>
      events$.next({
        eventType: 'CALL_CONSULT_CANCELLED',
        payload: { contactId: 'c-original', callId },
      } as WsEvent);

    beforeEach(() => setup('/agent/customers'));

    it.each(['ASYNC', 'IN_CALL'] as const)('keeps an unrelated %s alert', (kind) => {
      service.pendingAlert.set({ ...phoneAlert(), kind });
      cancelled('CA-leg');

      expect(service.pendingAlert()).toMatchObject({ kind, contactId: 'c-phone' });
    });

    it("dismisses the consultation's own alert", () => {
      service.pendingAlert.set({ ...phoneAlert(), contactId: 'CA-leg' });
      cancelled('CA-leg');

      expect(service.pendingAlert()).toBeNull();
    });
  });

  describe('routed inbound call (CONTACT_ASSIGNED is the only ring source)', () => {
    beforeEach(() => setup('/agent/desktop'));

    const assignPhone = (extra: object = {}) =>
      events$.next({
        eventType: 'CONTACT_ASSIGNED',
        payload: {
          contactId: 'c-call',
          type: 'PHONE',
          customerName: '',
          customerIdentifier: '+48123456789',
          queueName: 'Sprzedaz',
          ...extra,
        },
      } as WsEvent);

    it('does not ring an agent the call was not routed to', () => {
      events$.next({
        eventType: 'AGENT_STATUS_CHANGED',
        payload: { agentId: 'someone-else', status: 'BUSY' },
      } as WsEvent);
      expect(softphone.incomingCall).not.toHaveBeenCalled();
      expect(store.tabs()).toEqual([]);
      expect(service.pendingAlert()).toBeNull();
      expect(notifications.warning).not.toHaveBeenCalled();
    });

    it('rings with the number, then the looked-up name, and shows no limit toast', () => {
      const lookup$ = new Subject<{ firstName: string; lastName: string }>();
      lookupByPhone.mockReturnValue(lookup$);
      assignPhone();
      expect(service.pendingAlert()).toMatchObject({ customerPhone: '+48123456789' });
      lookup$.next({ firstName: 'Jan', lastName: 'Nowak' });

      expect(softphone.incomingCall).toHaveBeenCalledTimes(1);
      expect(lookupByPhone).toHaveBeenCalledWith('+48123456789');
      expect(service.pendingAlert()).toMatchObject({
        kind: 'PHONE',
        customerPhone: '+48123456789',
        customerName: 'Jan Nowak',
      });
      expect(softphone.updateCustomerName).toHaveBeenCalledWith('Jan Nowak');
      expect(notifications.warning).not.toHaveBeenCalled();
    });

    it('keeps the number when the lookup finds nobody', () => {
      assignPhone();
      expect(service.pendingAlert()).toMatchObject({ customerPhone: '+48123456789' });
      expect(store.tabs().filter((t) => t.type === 'PHONE')).toHaveLength(1);
    });

    it('a repeated CONTACT_ASSIGNED for the open call raises no phone-limit toast', () => {
      assignPhone();
      assignPhone({ customerName: 'Jan Nowak' });
      expect(store.tabs().filter((t) => t.type === 'PHONE')).toHaveLength(1);
      expect(softphone.incomingCall).toHaveBeenCalledTimes(1);
      expect(notifications.warning).not.toHaveBeenCalled();
    });
  });

  describe('duplicated CALL_INCOMING / CONTACT_ASSIGNED (FE-186)', () => {
    let play: ReturnType<typeof vi.spyOn>;

    beforeEach(async () => {
      await setup('/agent/desktop');
      // The softphone mock follows the real one: incomingCall starts a session.
      softphone.incomingCall.mockImplementation((p: { contactId: string }) =>
        session.set(ringing(p.contactId)),
      );
      play = vi.spyOn(HTMLMediaElement.prototype, 'play');
      play.mockClear();
    });

    afterEach(() => {
      softphone.incomingCall.mockReset();
      play.mockRestore();
      vi.useRealTimers();
    });

    const emitCall = (eventType: 'CALL_INCOMING' | 'CONTACT_ASSIGNED', contactId = 'c-call') =>
      events$.next({
        eventType,
        payload:
          eventType === 'CALL_INCOMING'
            ? { contactId, customerName: 'Jan', customerPhone: '+48123456789', queueName: '' }
            : {
                contactId,
                type: 'PHONE',
                customerName: 'Jan',
                customerIdentifier: '+48123456789',
              },
      } as WsEvent);

    const expectOneRing = () => {
      expect(store.tabs()).toHaveLength(1);
      expect(softphone.incomingCall).toHaveBeenCalledTimes(1);
      expect(play).toHaveBeenCalledTimes(1);
      expect(notifications.warning).not.toHaveBeenCalled();
    };

    it.each([
      ['CALL_INCOMING', 'CALL_INCOMING'],
      ['CONTACT_ASSIGNED', 'CONTACT_ASSIGNED'],
      ['CALL_INCOMING', 'CONTACT_ASSIGNED'],
      ['CONTACT_ASSIGNED', 'CALL_INCOMING'],
    ] as const)('%s then %s opens one tab and rings once', (first, second) => {
      emitCall(first);
      emitCall(second);
      expectOneRing();
    });

    it.each(['CALL_INCOMING', 'CONTACT_ASSIGNED'] as const)(
      '%s during the ACTIVE call neither rings nor restarts the session',
      (eventType) => {
        emitCall('CONTACT_ASSIGNED');
        session.set({ ...ringing('c-call'), state: 'ACTIVE' });
        TestBed.tick();

        emitCall(eventType);

        expectOneRing();
        expect(session()?.state).toBe('ACTIVE');
        expect(service.pendingAlert()).toBeNull();
      },
    );

    it('ignores a late CALL_INCOMING of a call that was just closed', () => {
      emitCall('CALL_INCOMING');
      session.set(null);
      store.closeByContactId('c-call');

      emitCall('CALL_INCOMING');

      expect(store.tabs()).toEqual([]);
      expect(softphone.incomingCall).toHaveBeenCalledTimes(1);
      expect(play).toHaveBeenCalledTimes(1);
    });

    it('rings for CALL_INCOMING again once the stale window has passed', () => {
      vi.useFakeTimers();
      emitCall('CALL_INCOMING');
      session.set(null);
      store.closeByContactId('c-call');
      vi.advanceTimersByTime(STALE_CALL_INCOMING_WINDOW_MS);

      emitCall('CALL_INCOMING');

      expect(softphone.incomingCall).toHaveBeenCalledTimes(2);
    });

    it('rings and reopens when the closed contact is assigned again', () => {
      emitCall('CONTACT_ASSIGNED');
      session.set(null);
      store.closeByContactId('c-call');

      emitCall('CONTACT_ASSIGNED');

      expect(store.tabs()).toHaveLength(1);
      expect(softphone.incomingCall).toHaveBeenCalledTimes(2);
      expect(play).toHaveBeenCalledTimes(2);
    });

    it('rings for a new call of the same customer', () => {
      emitCall('CALL_INCOMING', 'c-first');
      session.set(null);
      store.closeByContactId('c-first');

      emitCall('CALL_INCOMING', 'c-second');

      expect(store.tabs()[0].contactId).toBe('c-second');
      expect(softphone.incomingCall).toHaveBeenCalledTimes(2);
    });

    it('keeps the ACW card, disposition draft and note on a resent CONTACT_ASSIGNED', () => {
      const drafts = TestBed.inject(ContactDraftStore);
      emitCall('CONTACT_ASSIGNED');
      session.set(null);
      store.markAsWrapping(store.tabs()[0].id);
      const tab = store.tabs()[0];
      const disposition = { notes: 'call back on Friday' } as Parameters<
        ContactDraftStore['setDispositionDraft']
      >[1];
      drafts.setDispositionDraft('c-call', disposition);
      drafts.setPhoneNote('c-call', 'asked about the invoice');

      emitCall('CONTACT_ASSIGNED');

      expect(store.tabs()).toHaveLength(1);
      expect(store.tabs()[0]).toMatchObject({
        id: tab.id,
        status: 'WRAPPING',
        wrappingSince: tab.wrappingSince,
      });
      expect(drafts.dispositionDraft('c-call')).toEqual(disposition);
      expect(drafts.phoneNote('c-call')).toBe('asked about the invoice');
      expect(softphone.incomingCall).toHaveBeenCalledTimes(1);
      expect(play).toHaveBeenCalledTimes(1);
    });

    it('keeps the ACW card when a late CALL_INCOMING arrives', () => {
      emitCall('CALL_INCOMING');
      session.set(null);
      store.markAsWrapping(store.tabs()[0].id);

      emitCall('CALL_INCOMING');

      expect(store.tabs()[0].status).toBe('WRAPPING');
      expect(softphone.incomingCall).toHaveBeenCalledTimes(1);
    });
  });

  describe('non-phone CONTACT_ASSIGNED off the desktop', () => {
    beforeEach(() => setup('/agent/customers'));

    it('raises a silent ASYNC alert and opens the tab', () => {
      emitAssigned('EMAIL', 'c-mail');
      expect(service.pendingAlert()).toMatchObject({
        kind: 'ASYNC',
        channel: 'EMAIL',
        contactId: 'c-mail',
      });
      expect(store.tabs().some((t) => t.contactId === 'c-mail')).toBe(true);
      expect(softphone.incomingCall).not.toHaveBeenCalled();
    });

    it('ignores a re-delivery of an already open contact (no duplicate tab, alert or toast)', () => {
      emitAssigned('EMAIL', 'c-mail');
      service.dismissAlert();
      emitAssigned('EMAIL', 'c-mail');
      expect(store.tabs().filter((t) => t.contactId === 'c-mail')).toHaveLength(1);
      expect(service.pendingAlert()).toBeNull();
      expect(notifications.info).not.toHaveBeenCalled();
    });

    it('never replaces a ringing phone alert', () => {
      service.pendingAlert.set(phoneAlert());
      emitAssigned('EMAIL', 'c-mail');
      expect(service.pendingAlert()?.kind).toBe('PHONE');
    });

    it('is dropped once the agent reaches the desktop with that tab active', async () => {
      emitAssigned('EMAIL', 'c-mail');
      TestBed.tick();
      expect(service.pendingAlert()).not.toBeNull();

      await router.navigateByUrl('/agent/desktop');
      TestBed.tick();
      expect(service.pendingAlert()).toBeNull();
    });

    it('is dropped when its tab is closed', () => {
      emitAssigned('EMAIL', 'c-mail');
      store.closeTab(store.tabs()[0].id);
      TestBed.tick();
      expect(service.pendingAlert()).toBeNull();
    });
  });

  describe('CONTACT_ASSIGNED for a contact whose release is in flight', () => {
    beforeEach(() => setup('/agent/desktop'));

    it('does not dedupe against the closing tab but defers the assignment to the release', () => {
      emitAssigned('EMAIL', 'c-mail');
      store.beginRelease('c-mail');
      emitAssigned('EMAIL', 'c-mail');
      expect(store.tabs().filter((t) => t.contactId === 'c-mail')).toHaveLength(1);
      expect(notifications.info).not.toHaveBeenCalledTimes(2);
      expect(store.endRelease('c-mail')).toMatchObject({ contactId: 'c-mail', type: 'EMAIL' });
    });
  });

  describe('non-phone CONTACT_ASSIGNED on the desktop', () => {
    beforeEach(() => setup('/agent/desktop'));

    it('opens the tab and toasts, but creates no alert', () => {
      emitAssigned('EMAIL', 'c-mail');
      expect(store.tabs().some((t) => t.contactId === 'c-mail')).toBe(true);
      expect(service.pendingAlert()).toBeNull();
      expect(notifications.info).toHaveBeenCalledWith('Anna');
    });

    it('does not toast again for a re-delivered event', () => {
      emitAssigned('EMAIL', 'c-mail');
      emitAssigned('EMAIL', 'c-mail');
      expect(notifications.info).toHaveBeenCalledTimes(1);
    });
  });

  describe('accept of async contacts on the live path (FE-148)', () => {
    beforeEach(() => setup('/agent/customers'));

    it('accepts a new SOCIAL contact exactly once, also when the event is re-delivered', () => {
      emitAssigned('SOCIAL', 'c-soc');
      emitAssigned('SOCIAL', 'c-soc');
      expect(contactApi.acceptContact).toHaveBeenCalledTimes(1);
      expect(contactApi.acceptContact).toHaveBeenCalledWith('c-soc', { silent: true });
    });

    it('accepts a new EMAIL contact exactly once and the card mount does not repeat it', () => {
      emitAssigned('EMAIL', 'c-mail');
      expect(contactApi.acceptContact).toHaveBeenCalledTimes(1);
      expect(TestBed.inject(ContactDraftStore).markAccepted('c-mail')).toBe(false);
    });

    it('never rejects a contact for the card layout: the surplus is parked and accepted', () => {
      const total = MAX_TOTAL_TABS + 3;
      for (let i = 0; i < total; i++) emitAssigned('SOCIAL', 'c-' + i);
      const opened = store.tabs().map((t) => t.contactId);
      const parked = TestBed.inject(AgentRecoveryService)
        .overflow()
        .map((o) => o.contactId);
      // 3 async cards (one slot is kept for a call), the rest waits in the overflow list
      expect(opened).toHaveLength(MAX_TOTAL_TABS - 1);
      expect(parked).toHaveLength(total - opened.length);
      expect([...opened, ...parked].sort()).toEqual(
        Array.from({ length: total }, (_, i) => 'c-' + i).sort(),
      );
      // every assigned contact is confirmed to the backend exactly once, none is left for the
      // ContactAssignmentMonitor to re-send and finally re-queue
      const accepted = contactApi.acceptContact.mock.calls.map((c) => c[0]).sort();
      expect(accepted).toEqual(Array.from({ length: total }, (_, i) => 'c-' + i).sort());
      expect(notifications.warning).toHaveBeenCalledWith('agent.incomingCall.parkedOverflow');
    });

    it('a series of parked contacts gives one named toast and one summary, not one each', () => {
      vi.useFakeTimers();
      try {
        for (let i = 0; i < MAX_TOTAL_TABS - 1 + 4; i++) emitAssigned('SOCIAL', 'c-' + i);
        // 4 contacts are parked: only the first one is announced right away
        expect(notifications.warning).toHaveBeenCalledTimes(1);
        expect(notifications.warning).toHaveBeenCalledWith('agent.incomingCall.parkedOverflow');

        vi.advanceTimersByTime(PARK_TOAST_WINDOW_MS);
        expect(notifications.warning).toHaveBeenCalledTimes(2);
        expect(notifications.warning).toHaveBeenLastCalledWith(
          'agent.incomingCall.parkedOverflowMore',
        );
      } finally {
        vi.useRealTimers();
      }
    });

    it('a re-delivery of a parked contact opens no card and sends no second accept', () => {
      for (let i = 0; i < MAX_TOTAL_TABS; i++) emitAssigned('EMAIL', 'c-' + i);
      const parkedId = 'c-' + (MAX_TOTAL_TABS - 1);
      expect(store.tabs().some((t) => t.contactId === parkedId)).toBe(false);
      const calls = contactApi.acceptContact.mock.calls.length;
      emitAssigned('EMAIL', parkedId);
      expect(store.tabs().some((t) => t.contactId === parkedId)).toBe(false);
      expect(contactApi.acceptContact.mock.calls.length).toBe(calls);
    });

    it('never accepts a PHONE contact here', () => {
      vi.mocked(TestBed.inject(CustomerLookupService).lookupByPhone).mockReturnValue(of(null));
      emitAssigned('PHONE', 'c-phone');
      expect(contactApi.acceptContact).not.toHaveBeenCalled();
    });

    it('retries a transient failure inside the service and keeps one mark', async () => {
      vi.useFakeTimers();
      try {
        const { counter, request } = attempts([{ status: 503 }, null]);
        contactApi.acceptContact.mockReturnValue(request);
        emitAssigned('SOCIAL', 'c-soc');
        await vi.advanceTimersByTimeAsync(ACCEPT_RETRY_BASE_MS);
        expect(counter.n).toBe(2);
        expect(TestBed.inject(ContactDraftStore).markAccepted('c-soc')).toBe(false);
      } finally {
        vi.useRealTimers();
      }
    });

    it('a re-delivery with the card not mounted retries an accept that failed for good', async () => {
      vi.useFakeTimers();
      try {
        const failing = attempts([{ status: 0 }]);
        contactApi.acceptContact.mockReturnValue(failing.request);
        emitAssigned('SOCIAL', 'c-soc');
        await vi.advanceTimersByTimeAsync(ACCEPT_RETRY_BASE_MS * 3);
        expect(failing.counter.n).toBe(1 + ACCEPT_RETRY_COUNT);

        const ok = attempts([null]);
        contactApi.acceptContact.mockReturnValue(ok.request);
        emitAssigned('SOCIAL', 'c-soc'); // ContactAssignmentMonitor re-sends CONTACT_ASSIGNED
        expect(store.tabs().filter((t) => t.contactId === 'c-soc')).toHaveLength(1);
        expect(ok.counter.n).toBe(1);
        emitAssigned('SOCIAL', 'c-soc');
        expect(ok.counter.n).toBe(1);
      } finally {
        vi.useRealTimers();
      }
    });

    it('a 4xx answer keeps the mark: the re-delivery does not loop', () => {
      const warn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);
      contactApi.acceptContact.mockReturnValue(throwError(() => ({ status: 409 })));
      emitAssigned('SOCIAL', 'c-soc');
      emitAssigned('SOCIAL', 'c-soc');
      expect(contactApi.acceptContact).toHaveBeenCalledTimes(1);
      expect(warn).toHaveBeenCalledTimes(1);
      warn.mockRestore();
    });
  });

  describe('markCallInProgress', () => {
    beforeEach(() => setup('/agent/customers'));

    it('turns a PHONE alert into a persistent IN_CALL alert', () => {
      service.pendingAlert.set(phoneAlert());
      session.set({ ...ringing('c-phone'), state: 'ACTIVE' });
      service.markCallInProgress();
      TestBed.tick();
      expect(service.pendingAlert()?.kind).toBe('IN_CALL');
    });

    it('is dropped when the call ends', () => {
      service.pendingAlert.set({ ...phoneAlert(), kind: 'IN_CALL' });
      session.set({ ...ringing('c-phone'), state: 'ACTIVE' });
      TestBed.tick();
      expect(service.pendingAlert()).not.toBeNull();

      session.set({ ...ringing('c-phone'), state: 'ENDED' });
      TestBed.tick();
      expect(service.pendingAlert()).toBeNull();
    });

    it('is dropped when the agent reaches the desktop', async () => {
      service.pendingAlert.set({ ...phoneAlert(), kind: 'IN_CALL' });
      session.set({ ...ringing('c-phone'), state: 'ACTIVE' });
      TestBed.tick();

      await router.navigateByUrl('/agent/desktop');
      TestBed.tick();
      expect(service.pendingAlert()).toBeNull();
    });

    it('does nothing for a non-phone alert', () => {
      service.pendingAlert.set({ ...phoneAlert(), kind: 'ASYNC' });
      service.markCallInProgress();
      expect(service.pendingAlert()?.kind).toBe('ASYNC');
    });
  });

  it('PHONE alert is dropped once the call becomes ACTIVE', async () => {
    await setup('/agent/customers');
    service.pendingAlert.set(phoneAlert());
    session.set(ringing('c-phone'));
    TestBed.tick();
    expect(service.pendingAlert()).not.toBeNull();

    session.set({ ...ringing('c-phone'), state: 'ACTIVE' });
    TestBed.tick();
    expect(service.pendingAlert()).toBeNull();
  });
});
