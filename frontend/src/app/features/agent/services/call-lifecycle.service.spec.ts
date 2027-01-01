import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Router, provideRouter } from '@angular/router';
import { TranslocoService } from '@jsverse/transloco';
import { Subject, of } from 'rxjs';
import { CallLifecycleService } from './call-lifecycle.service';
import { ANSWER_LEG_HOLD_MS, SoftphoneService } from './softphone.service';
import { ContactTabStore } from './contact-tab.store';
import { ContactDraftStore } from './contact-draft.store';
import { AgentStatusService } from './agent-status.service';
import { IncomingCallAlertService } from './incoming-call-alert.service';
import { WebSocketService } from '../../../core/services/websocket.service';
import { NotificationService } from '../../../core/services/notification.service';
import { WsEvent } from '../models/ws-event.model';

@Component({ template: '' })
class BlankComponent {}

describe('CallLifecycleService', () => {
  let service: CallLifecycleService;
  let softphone: SoftphoneService;
  let store: ContactTabStore;
  let router: Router;
  let events$: Subject<WsEvent>;
  const alerts = {
    ringAgain: vi.fn(),
    dismissAlert: vi.fn(),
    markCallInProgress: vi.fn(),
    pendingAlert: signal<{ contactId: string } | null>(null),
  };
  const statusService = {
    changeStatus: vi.fn((_s: string, _o?: object) => of(null)),
    currentStatus: signal('AVAILABLE'),
    isChanging: signal(false),
  };
  const notifications = { info: vi.fn(), warning: vi.fn(), error: vi.fn() };

  const ring = (contactId = 'c-1') => {
    store.openTab({
      id: 'tab-' + contactId,
      type: 'PHONE',
      contactId,
      customerName: 'Jan',
      customerIdentifier: '+48123456789',
      status: 'ACTIVE',
      startedAt: new Date(),
    });
    softphone.incomingCall({
      contactId,
      customerName: 'Jan',
      customerPhone: '+48123456789',
      queueName: 'Sprzedaz',
    } as never);
  };

  const hangupRequest = () =>
    TestBed.inject(HttpTestingController).expectOne((r) => r.url.endsWith('/hangup'));
  const rejectRequest = () =>
    TestBed.inject(HttpTestingController).expectOne((r) => r.url.endsWith('/reject'));
  const answerRequest = () =>
    TestBed.inject(HttpTestingController).expectOne((r) => r.url.endsWith('/answer'));
  /** The call turns ENDED only once the server has confirmed the hang-up. */
  const hangUpConfirmed = () => {
    service.hangupOrReject();
    hangupRequest().flush(null);
    TestBed.tick();
  };

  const setup = async (url: string) => {
    vi.clearAllMocks();
    events$ = new Subject<WsEvent>();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([
          { path: 'agent/desktop', component: BlankComponent },
          { path: 'agent/customers', component: BlankComponent },
        ]),
        { provide: WebSocketService, useValue: { events$ } },
        { provide: AgentStatusService, useValue: statusService },
        { provide: IncomingCallAlertService, useValue: alerts },
        { provide: NotificationService, useValue: notifications },
        { provide: TranslocoService, useValue: { translate: (k: string) => k } },
      ],
    });
    router = TestBed.inject(Router);
    await router.navigateByUrl(url);
    vi.spyOn(router, 'navigate').mockResolvedValue(true);
    softphone = TestBed.inject(SoftphoneService);
    store = TestBed.inject(ContactTabStore);
    store.tabs.set([]);
    softphone.session.set(null);
    service = TestBed.inject(CallLifecycleService);
    TestBed.tick();
  };

  afterEach(() => {
    document.body.innerHTML = '';
    vi.useRealTimers();
  });

  it('tells the agent why a transfer failed', async () => {
    await setup('/agent/desktop');
    ring();
    softphone.session.set({ ...softphone.session()!, state: 'ACTIVE' });

    softphone.initiateBlindTransferToQueue('c-1', 'q-1', 'Sales');
    TestBed.inject(HttpTestingController)
      .expectOne((r) => r.url.endsWith('/telephony/calls/c-1/transfer'))
      .flush({}, { status: 404, statusText: 'err' });

    expect(notifications.warning).toHaveBeenCalledWith(
      'agent.softphone.errors.transfer.queueUnavailable',
    );
    softphone.ngOnDestroy();
  });

  describe('failed call actions', () => {
    const active = async (url = '/agent/desktop') => {
      await setup(url);
      ring();
      softphone.session.set({ ...softphone.session()!, state: 'ACTIVE' });
      TestBed.tick();
    };

    it('a failed hang-up gives one toast and does not start ACW', async () => {
      await active();
      service.hangupOrReject();
      hangupRequest().flush({}, { status: 502, statusText: 'err' });
      TestBed.tick();

      expect(notifications.error).toHaveBeenCalledExactlyOnceWith(
        'agent.softphone.errors.action.hangup',
      );
      expect(notifications.warning).not.toHaveBeenCalled();
      expect(statusService.changeStatus).not.toHaveBeenCalledWith('AFTER_CONTACT');
      expect(store.tabs()[0].status).toBe('ACTIVE');
      softphone.ngOnDestroy();
    });

    it('a failed reject gives one toast', async () => {
      await setup('/agent/customers');
      ring();
      service.rejectRingingCall();
      rejectRequest().error(new ProgressEvent('error'));

      expect(notifications.error).toHaveBeenCalledExactlyOnceWith(
        'agent.softphone.errors.action.reject',
      );
      expect(notifications.warning).not.toHaveBeenCalled();
    });

    it('a 401 is left to the auth interceptor', async () => {
      await active();
      service.hangupOrReject();
      hangupRequest().flush({}, { status: 401, statusText: 'err' });

      expect(notifications.error).not.toHaveBeenCalled();
      expect(notifications.warning).not.toHaveBeenCalled();
      softphone.ngOnDestroy();
    });

    it('CALL_HANGUP of a consultation leg dropped by cancel keeps the customer call', async () => {
      await active();
      softphone.initiateAttendedTransfer('+48XXXXXXXXX');
      const http = TestBed.inject(HttpTestingController);
      http.expectOne((r) => r.url.endsWith('/transfer')).flush({ secondLegCallId: 'leg-2' });
      softphone.cancelTransfer();
      hangupRequest().flush(null);

      events$.next({
        eventType: 'CALL_HANGUP',
        payload: { contactId: 'c-1', callId: 'leg-2' },
      } as WsEvent);

      expect(softphone.session()?.state).toBe('ACTIVE');
      softphone.ngOnDestroy();
    });

    it('token refresh failure: toast off the desktop, only the banner on it', async () => {
      await setup('/agent/desktop');
      const failure = {
        action: 'tokenRefresh' as const,
        error: new HttpErrorResponse({ status: 500 }),
      };
      const emit = () =>
        (
          softphone as unknown as { actionFailedSubject: Subject<unknown> }
        ).actionFailedSubject.next(failure);
      emit();
      expect(notifications.warning).not.toHaveBeenCalled();

      await router.navigateByUrl('/agent/customers');
      emit();
      expect(notifications.warning).toHaveBeenCalledExactlyOnceWith(
        'agent.softphone.errors.tokenRefresh',
      );
    });
  });

  describe('answerRingingCall', () => {
    it('is a no-op when nothing rings', async () => {
      await setup('/agent/customers');
      expect(service.answerRingingCall()).toBe(false);
      expect(alerts.dismissAlert).not.toHaveBeenCalled();
    });

    it('answers off-desktop, activates the call tab and navigates to the desktop', async () => {
      await setup('/agent/customers');
      ring('c-1');
      store.openTab({
        id: 'tab-mail',
        type: 'EMAIL',
        contactId: 'c-mail',
        customerName: 'A',
        customerIdentifier: 'a@b.c',
        status: 'ACTIVE',
        startedAt: new Date(),
      });

      expect(service.answerRingingCall()).toBe(true);

      expect(softphone.session()?.state).toBe('ACTIVE');
      expect(store.activeTab()?.id).toBe('tab-c-1');
      expect(alerts.dismissAlert).toHaveBeenCalled();
      expect(router.navigate).toHaveBeenCalledWith(['/agent/desktop']);
    });

    it('does NOT navigate while a modal dialog is open and keeps a call-in-progress indicator', async () => {
      await setup('/agent/customers');
      const dialog = document.createElement('dialog');
      dialog.setAttribute('open', '');
      document.body.appendChild(dialog);
      ring('c-1');

      expect(service.answerRingingCall()).toBe(true);

      expect(softphone.session()?.state).toBe('ACTIVE');
      expect(router.navigate).not.toHaveBeenCalled();
      expect(alerts.markCallInProgress).toHaveBeenCalledTimes(1);
      expect(alerts.dismissAlert).not.toHaveBeenCalled();
    });

    it('does not navigate when already on the desktop', async () => {
      await setup('/agent/desktop');
      ring('c-1');
      service.answerRingingCall();
      expect(router.navigate).not.toHaveBeenCalled();
      expect(alerts.dismissAlert).toHaveBeenCalled();
    });

    it('accepts the Twilio leg that is already waiting', async () => {
      await setup('/agent/customers');
      const call = { accept: vi.fn(), reject: vi.fn() };
      softphone['activeCall'] = call as never;
      ring();
      service.answerRingingCall();
      expect(call.accept).not.toHaveBeenCalled();
      answerRequest().flush(null);
      expect(call.accept).toHaveBeenCalledTimes(1);
    });

    it('auto-accepts a Twilio leg that arrives after the call was answered', async () => {
      await setup('/agent/customers');
      ring();
      service.answerRingingCall();
      const late = { accept: vi.fn(), reject: vi.fn(), on: vi.fn() };
      answerRequest().flush(null);
      softphone['handleIncomingCall'](late as never);
      expect(late.accept).toHaveBeenCalledTimes(1);
    });
  });

  describe('answer refused by the backend', () => {
    const refuse = (status: number) => {
      const http = TestBed.inject(HttpTestingController);
      http
        .expectOne((r) => r.url.endsWith('/telephony/calls/c-1/answer'))
        .flush({ message: 'no' }, { status, statusText: 'err' });
      TestBed.tick();
    };

    const answerFrom = async (prior: string) => {
      await setup('/agent/desktop');
      (statusService.currentStatus as unknown as { set: (v: string) => void }).set(prior);
      ring('c-1');
      TestBed.tick();
      vi.useFakeTimers();
      service.answerRingingCall();
      // A slow answer: the leg is accepted by the fallback and the agent goes BUSY.
      vi.advanceTimersByTime(ANSWER_LEG_HOLD_MS);
      TestBed.tick();
      (statusService.currentStatus as unknown as { set: (v: string) => void }).set('BUSY');
      statusService.changeStatus.mockClear();
    };

    it('drops the tab and banner, restores the previous status, no notice on 409', async () => {
      await answerFrom('AFTER_CONTACT');
      refuse(409);
      expect(softphone.session()).toBeNull();
      expect(store.tabs().some((t) => t.contactId === 'c-1')).toBe(false);
      expect(alerts.dismissAlert).toHaveBeenCalled();
      expect(statusService.changeStatus).toHaveBeenLastCalledWith('AFTER_CONTACT', {
        silent: true,
      });
      expect(notifications.info).not.toHaveBeenCalled();
    });

    it('restores BREAK, never a guessed AVAILABLE', async () => {
      await answerFrom('BREAK');
      refuse(403);
      expect(statusService.changeStatus).toHaveBeenCalledTimes(1);
      expect(statusService.changeStatus).toHaveBeenCalledWith('BREAK', { silent: true });
    });

    it('a refusal in good time changes no status at all', async () => {
      await setup('/agent/desktop');
      ring('c-1');
      TestBed.tick();
      service.answerRingingCall();
      TestBed.tick();
      refuse(409);
      expect(statusService.changeStatus).not.toHaveBeenCalled();
      expect(softphone.session()).toBeNull();
    });

    it('leaves a BUSY agent (another contact) as it is', async () => {
      await answerFrom('BUSY');
      refuse(409);
      expect(statusService.changeStatus).not.toHaveBeenCalled();
    });

    it('tells the agent the call ended before it was answered on 404', async () => {
      await answerFrom('AVAILABLE');
      refuse(404);
      expect(notifications.info).toHaveBeenCalledWith('agent.incomingCall.endedBeforeAnswer');
    });
  });

  describe('rejectRingingCall', () => {
    it('is a no-op when nothing rings', async () => {
      await setup('/agent/customers');
      expect(service.rejectRingingCall()).toBe(false);
    });

    it('closes the PHONE tab and the alert once the server confirms', async () => {
      await setup('/agent/customers');
      ring();
      alerts.pendingAlert.set({ contactId: 'c-1' });
      expect(service.rejectRingingCall()).toBe(true);
      expect(store.tabs()).toHaveLength(1);
      expect(service.answerRingingCall()).toBe(false);

      rejectRequest().flush(null);
      expect(softphone.session()).toBeNull();
      expect(store.tabs()).toHaveLength(0);
      expect(alerts.dismissAlert).toHaveBeenCalled();
    });

    it('keeps the card when the request fails', async () => {
      await setup('/agent/customers');
      ring();
      service.rejectRingingCall();
      rejectRequest().flush({}, { status: 502, statusText: 'err' });
      expect(store.tabs()).toHaveLength(1);
      expect(softphone.session()?.state).toBe('RINGING');
    });

    it('CALL_ANSWERED_BY_AGENT drops the card, tells the agent and leaves the status alone', async () => {
      await setup('/agent/desktop');
      ring();
      events$.next({
        eventType: 'CALL_ANSWERED_BY_AGENT',
        payload: { callId: 'CA-1', contactId: 'c-1' },
      });
      TestBed.tick();

      expect(softphone.session()).toBeNull();
      expect(store.tabs()).toHaveLength(0);
      expect(statusService.changeStatus).not.toHaveBeenCalled();
      expect(notifications.info).toHaveBeenCalledExactlyOnceWith(
        'agent.incomingCall.answeredElsewhere',
      );
    });
  });

  describe('hangupOrReject / toggleMute', () => {
    it('hangs up an ON_HOLD call', async () => {
      await setup('/agent/customers');
      ring();
      service.answerRingingCall();
      softphone.session.set({ ...softphone.session()!, state: 'ON_HOLD' });
      expect(service.hangupOrReject()).toBe(true);
      hangupRequest().flush(null);
      expect(softphone.session()?.state).toBe('ENDED');
    });

    it('is a no-op without a call', async () => {
      await setup('/agent/customers');
      expect(service.hangupOrReject()).toBe(false);
      expect(service.toggleMute()).toBe(false);
    });

    it('mutes only during an active call', async () => {
      await setup('/agent/customers');
      ring();
      expect(service.toggleMute()).toBe(false);
      service.answerRingingCall();
      expect(service.toggleMute()).toBe(true);
      expect(softphone.session()?.isMuted).toBe(true);
    });
  });

  describe('call side effects without AgentDesktopComponent', () => {
    it('answer then hang up off-desktop: BUSY, then AFTER_CONTACT and the tab enters WRAPPING', async () => {
      await setup('/agent/customers');
      ring();

      service.answerRingingCall();
      TestBed.tick();
      // Not BUSY before the server has taken the answer (BE-433).
      expect(statusService.changeStatus).not.toHaveBeenCalled();
      answerRequest().flush(null);
      TestBed.tick();
      expect(statusService.changeStatus).toHaveBeenLastCalledWith('BUSY', {
        yieldToMissedOffer: true,
      });

      hangUpConfirmed();
      expect(statusService.changeStatus).toHaveBeenLastCalledWith('AFTER_CONTACT');
      expect(store.tabs().find((t) => t.type === 'PHONE')?.status).toBe('WRAPPING');
    });

    it('a call ended on /agent/customers leaves a pending ACW tab and does not move focus (FE-122)', async () => {
      await setup('/agent/customers');
      const field = document.createElement('input');
      document.body.appendChild(field);
      field.focus();
      ring();
      service.answerRingingCall();
      TestBed.tick();
      field.focus();

      hangUpConfirmed();

      const tab = store.acwTabs()[0];
      expect(tab).toBeDefined();
      expect(tab.wrappingSince).toBeTypeOf('number');
      expect(document.activeElement).toBe(field);
      field.remove();
    });

    describe('focus handed to the ACW form (only when the call ends under the agent focus)', () => {
      const endCall = () => {
        ring();
        service.answerRingingCall();
        store.setActiveTab(store.tabs()[0].id);
        TestBed.tick();
      };
      const hangUp = () => hangUpConfirmed();

      it('requests it when the active desktop tab ends with focus inside the softphone', async () => {
        await setup('/agent/desktop');
        const host = document.createElement('app-softphone');
        const btn = document.createElement('button');
        host.appendChild(btn);
        document.body.appendChild(host);
        endCall();
        btn.focus();
        hangUp();
        expect(store.consumeAcwFocus(store.tabs()[0].id)).toBe(true);
      });

      it('requests it when the focus is lost (hotkey hang-up), not when the agent types', async () => {
        await setup('/agent/desktop');
        endCall();
        (document.activeElement as HTMLElement | null)?.blur();
        hangUp();
        expect(store.consumeAcwFocus(store.tabs()[0].id)).toBe(true);
      });

      it('does not request it while the agent is typing', async () => {
        await setup('/agent/desktop');
        const input = document.createElement('textarea');
        document.body.appendChild(input);
        endCall();
        input.focus();
        hangUp();
        expect(store.consumeAcwFocus(store.tabs()[0].id)).toBe(false);
        expect(document.activeElement).toBe(input);
      });

      it('does not request it off the desktop, behind another tab or behind the calendar', async () => {
        await setup('/agent/customers');
        endCall();
        hangUp();
        expect(store.consumeAcwFocus(store.tabs()[0].id)).toBe(false);
      });

      it('does not request it while the calendar covers the tab', async () => {
        await setup('/agent/desktop');
        endCall();
        store.calendarOpen.set(true);
        hangUp();
        expect(store.consumeAcwFocus(store.tabs()[0].id)).toBe(false);
      });
    });

    it('a remote hangup (CALL_HANGUP) off-desktop also enters ACW', async () => {
      await setup('/agent/customers');
      ring();
      service.answerRingingCall();
      TestBed.tick();

      events$.next({
        eventType: 'CALL_HANGUP',
        payload: { contactId: 'c-1', callId: 'CA1' },
      } as WsEvent);
      TestBed.tick();

      expect(softphone.session()?.state).toBe('ENDED');
      expect(statusService.changeStatus).toHaveBeenLastCalledWith('AFTER_CONTACT');
      expect(store.tabs()[0].status).toBe('WRAPPING');
    });

    it('ENDED is cleared by the softphone after 2 s - ACW has already been entered by then', async () => {
      vi.useFakeTimers();
      await setup('/agent/customers');
      ring();
      service.answerRingingCall();
      hangUpConfirmed();
      expect(store.tabs()[0].status).toBe('WRAPPING');

      vi.advanceTimersByTime(2500);
      expect(softphone.session()).toBeNull();
      expect(store.tabs()[0].status).toBe('WRAPPING');
    });

    it('CALL_HANGUP ahead of the hang-up response enters ACW exactly once', async () => {
      await setup('/agent/customers');
      ring();
      service.answerRingingCall();
      TestBed.tick();
      service.hangupOrReject();
      const request = hangupRequest();

      events$.next({
        eventType: 'CALL_HANGUP',
        payload: { contactId: 'c-1', callId: 'CA1' },
      } as WsEvent);
      TestBed.tick();
      request.flush(null);
      TestBed.tick();

      expect(softphone.session()?.state).toBe('ENDED');
      expect(
        statusService.changeStatus.mock.calls.filter(([s]) => s === 'AFTER_CONTACT'),
      ).toHaveLength(1);
      expect(store.tabs()[0].status).toBe('WRAPPING');
      expect(notifications.error).not.toHaveBeenCalled();
    });

    describe('CALL_CONSULT_CANCELLED', () => {
      const cancelled = (contactId: string, callId = 'CA-leg') => {
        events$.next({
          eventType: 'CALL_CONSULT_CANCELLED',
          payload: { contactId, callId },
        } as WsEvent);
        TestBed.tick();
      };
      /** Initiator: an answered call with a note, consulting somebody. */
      const consulting = async () => {
        await setup('/agent/desktop');
        ring();
        service.answerRingingCall();
        TestBed.tick();
        TestBed.inject(ContactDraftStore).setPhoneNote('c-1', 'note');
        softphone.initiateAttendedTransfer('+48XXXXXXXXX');
        TestBed.inject(HttpTestingController)
          .expectOne((r) => r.url.endsWith('/transfer'))
          .flush({ secondLegCallId: 'CA-leg' });
      };

      it('keeps the initiator on the call, with the tab, the note and its own message', async () => {
        await consulting();
        cancelled('c-1');

        expect(softphone.session()?.state).toBe('ACTIVE');
        expect(store.tabs().map((t) => t.contactId)).toEqual(['c-1']);
        expect(TestBed.inject(ContactDraftStore).phoneNote('c-1')).toBe('note');
        expect(notifications.info.mock.calls).toEqual([['agent.desktop.consultEnded']]);

        hangUpConfirmed();
        expect(store.tabs()[0].status).toBe('WRAPPING');
      });

      it('ignores a consultation event about another call', async () => {
        await consulting();
        cancelled('c-other', 'CA-other');

        expect(softphone.session()?.state).toBe('TRANSFERRING');
        expect(softphone.getSecondLegCallId()).toBe('CA-leg');
        expect(store.tabs()).toHaveLength(1);
        expect(notifications.info).not.toHaveBeenCalled();
      });

      it('changes nothing for an initiator who has just cancelled the consultation', async () => {
        await consulting();
        softphone.cancelTransfer();
        hangupRequest().flush(null);
        const disconnect = vi.spyOn(softphone, 'cancelConsultSession');
        cancelled('c-1');

        expect(disconnect).not.toHaveBeenCalled();
        expect(softphone.session()?.state).toBe('ACTIVE');
        expect(store.tabs()).toHaveLength(1);
        expect(notifications.info).not.toHaveBeenCalled();
      });

      it('closes the consultation tab and session on the consulted side, without ACW', async () => {
        await setup('/agent/desktop');
        store.openTab({
          id: 'tab-consult',
          type: 'PHONE',
          contactId: 'CA-leg',
          originalContactId: 'c-1',
          customerName: '[Konsultacja] Jan',
          customerIdentifier: '+48XXXXXXXXX',
          status: 'ACTIVE',
          startedAt: new Date(),
        });
        softphone.incomingCall({
          contactId: 'CA-leg',
          customerName: '[Konsultacja] Jan',
          customerPhone: '+48XXXXXXXXX',
          queueName: '',
        } as never);
        cancelled('c-1');

        expect(softphone.session()).toBeNull();
        expect(store.tabs()).toHaveLength(0);
        expect(notifications.info.mock.calls).toEqual([['agent.desktop.consultCancelled']]);
        expect(statusService.changeStatus).not.toHaveBeenCalledWith('AFTER_CONTACT');
      });
    });

    describe('CALL_CONSULT_TRANSFERRED (BE-466)', () => {
      const transferred = () => {
        events$.next({
          eventType: 'CALL_CONSULT_TRANSFERRED',
          payload: { contactId: 'c-1', callId: 'CA-1', secondLegCallId: 'CA-leg' },
        } as WsEvent);
        TestBed.tick();
      };
      const bridging = async () => {
        await setup('/agent/desktop');
        ring();
        service.answerRingingCall();
        TestBed.tick();
        softphone.initiateAttendedTransfer('+48XXXXXXXXX');
        TestBed.inject(HttpTestingController)
          .expectOne((r) => r.url.endsWith('/transfer'))
          .flush({ secondLegCallId: 'CA-leg' });
        softphone.completeAttendedTransfer();
        return TestBed.inject(HttpTestingController).expectOne((r) => r.url.includes('/bridge/'));
      };
      const acwChanges = () =>
        statusService.changeStatus.mock.calls.filter(([s]) => s === 'AFTER_CONTACT');

      it('enters ACW exactly once when the event overtakes the response', async () => {
        const bridge = await bridging();
        transferred();
        bridge.flush(null);
        transferred();

        expect(store.tabs()[0].status).toBe('WRAPPING');
        expect(acwChanges()).toHaveLength(1);
        expect(notifications.info).not.toHaveBeenCalled();
        softphone.ngOnDestroy();
      });

      it('tells the agent when the event resolves a lost response', async () => {
        const bridge = await bridging();
        bridge.error(new ProgressEvent('error'));
        transferred();

        expect(store.tabs()[0].status).toBe('WRAPPING');
        expect(acwChanges()).toHaveLength(1);
        expect(notifications.info.mock.calls).toEqual([['agent.softphone.bridgeConfirmed']]);
        softphone.ngOnDestroy();
      });
    });

    describe('CALL_BRIDGE_COMPLETE delivered twice (BE-466)', () => {
      const complete = () => {
        events$.next({
          eventType: 'CALL_BRIDGE_COMPLETE',
          payload: { secondLegCallId: 'CA-leg', newContactId: 'c-new', queueName: 'Sprzedaz' },
        } as WsEvent);
        TestBed.tick();
      };
      const consulted = async () => {
        await setup('/agent/desktop');
        ring('CA-leg');
        complete();
      };

      it('moves the consultation to the new contact once', async () => {
        await consulted();
        complete();

        expect(softphone.session()?.contactId).toBe('c-new');
        expect(store.tabs().map((t) => t.contactId)).toEqual(['c-new']);
      });

      it('leaves a newer call and consultation tab alone', async () => {
        await consulted();
        store.tabs.set([]);
        softphone.session.set(null);
        ring('CA-other');
        store.tabs.update((tabs) => tabs.map((t) => ({ ...t, originalContactId: 'c-9' })));
        complete();

        expect(softphone.session()?.contactId).toBe('CA-other');
        expect(store.tabs().map((t) => t.contactId)).toEqual(['CA-other']);
      });
    });

    it('a CALL_HANGUP for a ringing call closes its tab', async () => {
      await setup('/agent/customers');
      ring();
      events$.next({
        eventType: 'CALL_HANGUP',
        payload: { contactId: 'c-1', callId: 'CA1' },
      } as WsEvent);
      expect(store.tabs()).toHaveLength(0);
    });
  });
});
