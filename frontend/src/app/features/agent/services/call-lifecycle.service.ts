import { DestroyRef, Injectable, computed, effect, inject, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router } from '@angular/router';
import { filter } from 'rxjs';
import { TranslocoService } from '@jsverse/transloco';
import { WebSocketService } from '../../../core/services/websocket.service';
import { NotificationService } from '../../../core/services/notification.service';
import { isEditableElement } from '../../../shared/utils/focus.util';
import { currentUrlSignal } from '../../../shared/utils/router-url.util';
import { AgentStatus } from '../models/agent-status.model';
import { AgentStatusService } from './agent-status.service';
import { ContactTabStore } from './contact-tab.store';
import { IncomingCallAlertService } from './incoming-call-alert.service';
import { CallActionFailure, SoftphoneService, TransferFailure } from './softphone.service';
import { callActionErrorMessage } from './call-action-error-message';
import { transferErrorMessage } from './transfer-error-message';
import {
  WsEvent,
  CallHangupPayload,
  CallBridgeCompletePayload,
  CallConsultCancelledPayload,
  CallConsultAnsweredPayload,
  CallAnsweredByAgentPayload,
  CallConsultTransferredPayload,
  CallOfferWithdrawnPayload,
} from '../models/ws-event.model';

/**
 * Owns everything that must happen to a call regardless of which agent page is showing:
 * session-state side effects (ACTIVE -> BUSY, ENDED -> AFTER_CONTACT + ACW tab), call-related
 * WebSocket events, and the single implementation of answer / reject / hang up used by the
 * incoming-call banner, the softphone buttons and the keyboard shortcuts.
 *
 * Root-provided and created by AgentShellComponent, so behaviour is identical with or without
 * AgentDesktopComponent mounted. (SoftphoneService clears an ENDED session after 2 s; the effects
 * below react within the same tick, so ACW is always entered.)
 */
@Injectable({ providedIn: 'root' })
export class CallLifecycleService {
  private readonly ws = inject(WebSocketService);
  private readonly statusService = inject(AgentStatusService);
  private readonly tabStore = inject(ContactTabStore);
  private readonly notifications = inject(NotificationService);
  private readonly transloco = inject(TranslocoService);
  private readonly softphoneService = inject(SoftphoneService);
  private readonly alerts = inject(IncomingCallAlertService);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);
  private readonly url = currentUrlSignal();

  /**
   * Derived signal that emits only the session state string (or null), so the effects below do
   * not fire on every duration tick.
   */
  private readonly sessionState = computed(() => this.softphoneService.session()?.state ?? null);

  /**
   * Monitors SoftphoneService session state.
   * When a call transitions to ENDED, puts the active PHONE tab into WRAPPING state
   * so the disposition panel appears automatically, and sets agent status to AFTER_CONTACT.
   * Uses sessionState (not session()) to avoid re-triggering on every duration tick.
   * tabStore.tabs() is read inside untracked() to prevent tab closure from re-triggering.
   */
  private readonly endedEffect = effect(() => {
    const state = this.sessionState();
    if (state === 'ENDED') {
      untracked(() => {
        // Status change always happens immediately
        this.statusService
          .changeStatus('AFTER_CONTACT')
          .pipe(takeUntilDestroyed(this.destroyRef))
          .subscribe();

        // Wrapping is deferred if callback modal is open — SoftphoneComponent
        // will call markAsWrapping() itself when the modal is closed.
        if (!this.softphoneService.callbackModalOpen()) {
          const phoneTab = this.tabStore
            .tabs()
            .find((t) => t.type === 'PHONE' && t.status !== 'WRAPPING');
          if (phoneTab) {
            const wantsFocus = this.shouldMoveFocusToForm(phoneTab.isActive);
            this.tabStore.markAsWrapping(phoneTab.id);
            if (wantsFocus) this.tabStore.requestAcwFocus(phoneTab.id);
          }
        }
      });
    }
  });

  /**
   * The call ended on the PHONE tab the agent is looking at on the desktop: the hang-up button
   * disappears under their focus, so the disposition form takes it over. Never when the call
   * ended elsewhere (other page / other tab / calendar view: the banner handles those) nor while
   * the agent is typing somewhere (e.g. the call note).
   */
  private shouldMoveFocusToForm(tabIsActive: boolean): boolean {
    if (!tabIsActive || !this.isOnDesktop() || this.tabStore.calendarOpen()) return false;
    const el = document.activeElement;
    if (isEditableElement(el)) return false;
    const lost = !el || el === document.body;
    return lost || !!el.closest('app-softphone');
  }

  /**
   * True once a call is ACTIVE and the server has taken the answer. The optimistic ACTIVE alone is
   * not enough (BE-433): an offer that has moved on puts the agent on BREAK, and a BUSY sent on the
   * click would overwrite it.
   */
  private readonly onCall = computed(() => {
    const s = this.softphoneService.session();
    return s?.state === 'ACTIVE' && !this.softphoneService.isAnswerUnconfirmed(s.contactId);
  });

  /**
   * When the agent is on a call, sets the agent status to BUSY so the backend dialer skips this
   * agent during poll for available agents.
   */
  private readonly activeEffect = effect(() => {
    if (this.onCall()) {
      untracked(() => this.goBusy(this.softphoneService.session()!.contactId));
    }
  });

  /**
   * A change already in flight (the restore after an unconfirmed answer) would swallow this one and
   * leave the agent AVAILABLE on a live call, so it waits for that to settle.
   */
  private goBusy(contactId: string, attempt = 0): void {
    if (!this.onCall() || this.softphoneService.session()?.contactId !== contactId) return;
    if (this.statusService.isChanging() && attempt < 50) {
      setTimeout(() => this.goBusy(contactId, attempt + 1), 200);
      return;
    }
    const current = this.statusService.currentStatus();
    // Remember the status the answer replaces, in case the backend refuses the answer.
    this.statusBeforeBusy = current === 'BUSY' ? null : { contactId, status: current };
    this.statusService
      .changeStatus('BUSY', { yieldToMissedOffer: true })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe();
  }

  constructor() {
    this.subscribeToCallEvents();
    // The backend refused the answer: the call is not this agent's (or is already gone).
    this.softphoneService.answerRefused$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(({ contactId, status, code }) => {
        const tab = this.findPhoneTab(contactId);
        if (tab) this.tabStore.closeTab(tab.id);
        this.alerts.dismissAlert();
        if (code === 'OFFERED_ON_PHONE' || code === 'OFFER_GONE') {
          // The server owns the status now (BREAK after a missed offer): never restore over it.
          this.notifications.info(
            this.transloco.translate(
              code === 'OFFERED_ON_PHONE'
                ? 'agent.incomingCall.offeredOnPhone'
                : 'agent.incomingCall.offerGone',
            ),
          );
          this.adoptServerStatus();
          return;
        }
        if (status === 404) {
          // The customer hung up before the answer reached the server.
          this.notifications.info(this.transloco.translate('agent.incomingCall.endedBeforeAnswer'));
        }
        this.restoreStatusBeforeAnswer(contactId);
      });
    // The server did not confirm the answer: the call rings again, as before the click.
    this.softphoneService.answerFailed$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((contactId) => {
        this.restoreStatusBeforeAnswer(contactId);
        this.alerts.ringAgain(contactId);
      });
    // Answered, but not provably by this tab: drop the card and adopt the server's status.
    this.softphoneService.answerLost$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((contactId) => {
        this.closeRingingCard(contactId);
        this.notifications.warning(
          this.transloco.translate('agent.incomingCall.answerNotVerified'),
        );
        this.adoptServerStatus();
      });
    this.softphoneService.offerLost$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((contactId) => {
        this.closeRingingCard(contactId);
        this.adoptServerStatus();
      });
    this.softphoneService.callRejected$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((contactId) => this.closeRingingCard(contactId));
    // This tab's copy was stale: drop its card. No /hangup, and no status change unless this tab
    // had already moved the agent to BUSY for it.
    this.softphoneService.answeredElsewhere$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((contactId) => {
        this.closeRingingCard(contactId);
        this.notifications.info(this.transloco.translate('agent.incomingCall.answeredElsewhere'));
        if (this.statusBeforeBusy?.contactId === contactId) this.adoptServerStatus();
      });
    this.softphoneService.transferFailed$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((failure) => this.notifyTransferFailed(failure));
    this.softphoneService.actionFailed$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((failure) => this.notifyActionFailed(failure));
    this.softphoneService.handoverConfirmed$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() =>
        this.notifications.info(this.transloco.translate('agent.softphone.bridgeConfirmed')),
      );
  }

  private notifyActionFailed({ action, error }: CallActionFailure): void {
    if (action === 'tokenRefresh') {
      // The desktop shows the telephony banner with a retry button; elsewhere a toast is all there is.
      if (!this.isOnDesktop()) {
        this.notifications.warning(this.transloco.translate('agent.softphone.errors.tokenRefresh'));
      }
      return;
    }
    const message = callActionErrorMessage(action, error);
    if (message) this.notifications[message.severity](this.transloco.translate(message.key));
  }

  private notifyTransferFailed({ targetType, error }: TransferFailure): void {
    const message = transferErrorMessage(targetType, error);
    if (!message) return;
    this.notifications[message.severity](
      'key' in message ? this.transloco.translate(message.key) : message.text,
    );
  }

  /** Status the agent had when the answer flipped them to BUSY; null when nothing was changed. */
  private statusBeforeBusy: { contactId: string; status: AgentStatus } | null = null;

  /**
   * A refusal that came after the slow-answer fallback had already moved the agent to BUSY. Put back
   * what they had (BREAK, ACW, BUSY with another contact...), never a guessed AVAILABLE.
   */
  private restoreStatusBeforeAnswer(contactId: string, attempt = 0): void {
    const prior = this.statusBeforeBusy;
    // Answered again meanwhile: the agent is on the call and stays BUSY.
    if (prior?.contactId !== contactId || this.onCall()) return;
    if (this.statusService.isChanging() && attempt < 5) {
      // The BUSY change is still in flight and a second change would be dropped.
      setTimeout(() => this.restoreStatusBeforeAnswer(contactId, attempt + 1), 200);
      return;
    }
    this.statusBeforeBusy = null;
    if (this.statusService.currentStatus() !== 'BUSY') return;
    this.statusService
      .changeStatus(prior.status, { silent: true })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe();
  }

  /**
   * The server changed (or kept) the status of an agent whose offer it took back. A BUSY still on
   * its way would show over it, so the server's value is read once that has settled.
   */
  private adoptServerStatus(undoAcw = false, attempt = 0): void {
    this.statusBeforeBusy = null;
    if (this.statusService.isChanging() && attempt < 25) {
      setTimeout(() => this.adoptServerStatus(undoAcw, attempt + 1), 200);
      return;
    }
    if (undoAcw && this.statusService.currentStatus() === 'AFTER_CONTACT') {
      // Our own AFTER_CONTACT for a call that never connected; the server had made the agent free.
      this.statusService
        .changeStatus('AVAILABLE', { silent: true })
        .pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe();
      return;
    }
    this.statusService.resync();
  }

  /**
   * CALL_OFFER_WITHDRAWN (BE-433): closes whatever this tab shows of the offer. Sends nothing about
   * the call. A repeated or late event finds nothing and says nothing.
   */
  private onOfferWithdrawn({ contactId, reason }: CallOfferWithdrawnPayload): void {
    const session = this.softphoneService.session();
    const hasSession = session?.contactId === contactId;
    const tab = this.findPhoneTab(contactId);
    // CALL_HANGUP can get here first and start after-contact work for the never connected call.
    const acwStarted = (hasSession && session?.state === 'ENDED') || tab?.status === 'WRAPPING';
    const ownReject = hasSession && this.softphoneService.isPending('reject');
    // Also without a card: CALL_OUTBOUND travels another way and may still be coming.
    this.tabStore.markContactClosed(contactId);
    if (this.alerts.pendingAlert()?.contactId === contactId) this.alerts.dismissAlert();
    if (!hasSession && !tab) return;

    this.softphoneService.dropOffer(contactId);
    if (tab) this.tabStore.closeTab(tab.id);
    if (!(reason === 'REJECTED' && ownReject)) {
      const key = `agent.incomingCall.withdrawn.${reason}`;
      this.notifications[reason === 'UNREACHABLE' ? 'warning' : 'info'](
        this.transloco.translate(key),
      );
    }
    this.adoptServerStatus(acwStarted);
  }

  // ── Public API ─────────────────────────────────────────────────────────────

  /**
   * Answers the ringing call from anywhere in the agent surface. SoftphoneService is a root
   * singleton that owns the Twilio Device, so this works while SoftphoneComponent is not mounted.
   *
   * Navigation to the desktop would destroy unsaved work in an open modal (e.g. an e-mail draft),
   * so when a modal dialog is open the call is answered WITHOUT navigating and the banner turns
   * into a persistent "call in progress" indicator instead. Returns false when nothing rings.
   */
  answerRingingCall(): boolean {
    const session = this.softphoneService.session();
    if (session?.state !== 'RINGING' || this.softphoneService.isPending('reject')) return false;

    const modalOpen = document.querySelector('dialog[open]') !== null;
    this.softphoneService.answerCall();
    const tab = this.findPhoneTab(session.contactId);
    if (tab) this.tabStore.setActiveTab(tab.id);

    if (this.isOnDesktop()) {
      this.alerts.dismissAlert();
    } else if (modalOpen) {
      this.alerts.markCallInProgress();
    } else {
      this.alerts.dismissAlert();
      this.router.navigate(['/agent/desktop']);
    }
    return true;
  }

  /**
   * Rejects the ringing call. Its PHONE tab and alert go once the server confirms (`callRejected$`),
   * so a failed request leaves the card to retry from. Used by the banner, the softphone button,
   * the tab close and the hotkey.
   */
  rejectRingingCall(): boolean {
    const session = this.softphoneService.session();
    if (session?.state !== 'RINGING') return false;

    this.softphoneService.rejectCall();
    return true;
  }

  /** A rejected or stale call must not leave a tab occupying the single phone slot. */
  private closeRingingCard(contactId: string): void {
    const tab = this.findPhoneTab(contactId);
    if (tab) this.tabStore.closeTab(tab.id);
    if (this.alerts.pendingAlert()?.contactId === contactId) this.alerts.dismissAlert();
  }

  /** Hangs up an active / held call, or rejects a ringing one. Returns false with no call. */
  hangupOrReject(): boolean {
    const state = this.softphoneService.session()?.state;
    if (state === 'RINGING') return this.rejectRingingCall();
    if (state === 'ACTIVE' || state === 'ON_HOLD') {
      this.softphoneService.hangupCall();
      return true;
    }
    return false;
  }

  /** Mutes / unmutes during an active or held call. Returns false otherwise. */
  toggleMute(): boolean {
    const state = this.softphoneService.session()?.state;
    if (state !== 'ACTIVE' && state !== 'ON_HOLD') return false;
    this.softphoneService.toggleMute();
    return true;
  }

  private onConsultCancelled(payload: CallConsultCancelledPayload): void {
    const session = this.softphoneService.session();
    // Only the consulted side has a consultation tab: it carries the second leg's call id and
    // remembers the original contact.
    const consultTab = this.tabStore
      .tabs()
      .find(
        (t) =>
          t.type === 'PHONE' &&
          t.originalContactId !== undefined &&
          (t.contactId === payload.callId || t.originalContactId === payload.contactId),
      );

    if (consultTab) {
      // No customer on this side: no ACW. The backend has already made the agent available.
      // The agent's own reject ends the leg too; this event may beat the response.
      const ownReject =
        session?.contactId === consultTab.contactId && this.softphoneService.isPending('reject');
      if (session?.contactId === consultTab.contactId) this.softphoneService.cancelConsultSession();
      this.tabStore.closeTab(consultTab.id);
      if (!ownReject) {
        this.notifications.info(this.transloco.translate('agent.desktop.consultCancelled'));
      }
      return;
    }

    // Initiator: the customer is still on the line, so the tab and its drafts stay. Nothing to do
    // when the call is no longer transferring, or the event is about another call.
    if (
      session?.state !== 'TRANSFERRING' ||
      (payload.contactId !== session.contactId &&
        payload.callId !== this.softphoneService.getSecondLegCallId())
    ) {
      return;
    }
    this.softphoneService.restoreToActiveAfterConsultCancel();
    this.notifications.info(this.transloco.translate('agent.desktop.consultEnded'));
  }

  private isOnDesktop(): boolean {
    return this.url().startsWith('/agent/desktop');
  }

  private findPhoneTab(contactId: string) {
    return this.tabStore.tabs().find((t) => t.type === 'PHONE' && t.contactId === contactId);
  }

  // ── Call-related WebSocket events ──────────────────────────────────────────

  private subscribeToCallEvents(): void {
    // Gdy klient rozłączy połączenie wychodzące (lub przychodzące) po stronie Twilio,
    // backend wysyła CALL_HANGUP przez WebSocket. Przekazujemy to do softphoneService
    // aby softphone przeszedł w stan ENDED i uruchomił panel dyspozycji (ACW).
    //
    // WAŻNE: Filtrujemy po contactId/callId aby nie czyścić sesji konsultacji (RINGING)
    // gdy nadchodzi CALL_HANGUP dla innego połączenia (np. drugiej nogi attended transfer
    // która była odrzucona przez agenta docelowego). Bez tego filtra race condition powoduje,
    // że CALL_HANGUP wysłany do Agent1 (docelowego) czyści jego sesję RINGING zanim
    // zdąży odebrać połączenie konsultacyjne.
    this.ws.events$
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        filter((e: WsEvent) => e.eventType === 'CALL_HANGUP'),
      )
      .subscribe((e: WsEvent) => {
        const hangup = e.payload as CallHangupPayload;
        const session = this.softphoneService.session();

        // BUG #2 fix: jeśli CALL_HANGUP dotyczy nogi konsultacji (np. busy/unavailable),
        // NIE kończymy głównej sesji agenta – tylko odrzucamy ten event.
        const secondLegId = this.softphoneService.getSecondLegCallId();
        if (
          (secondLegId && hangup.callId === secondLegId) ||
          this.softphoneService.isDroppedConsultLeg(hangup.callId)
        ) {
          console.warn(
            '[CallLifecycle] CALL_HANGUP dla nogi konsultacji (transfer nieudany) – zachowuję główną sesję:',
            hangup.callId,
          );
          return;
        }

        // Jeśli mamy aktywną sesję, sprawdź czy CALL_HANGUP dotyczy jej.
        // session.contactId może być UUID kontaktu (normalne połączenie) lub CA... SID
        // (druga noga konsultacji — ustawiony przez handleCallTransferConsult).
        // hangup.contactId to UUID z DB (może być null), hangup.callId to Twilio SID.
        // Pasuje jeśli którykolwiek identyfikator się zgadza.
        if (session !== null) {
          const matchesContact = hangup.contactId != null && hangup.contactId === session.contactId;
          const matchesCallId = hangup.callId != null && hangup.callId === session.contactId;
          if (!matchesContact && !matchesCallId) {
            // Ten hangup dotyczy innego połączenia (np. drugiej nogi konsultacji
            // zwróconej przez Twilio przed odebraniem) — ignoruj.
            console.log(
              '[CallLifecycle] CALL_HANGUP ignorowany — nie dotyczy aktywnej sesji:',
              hangup.callId,
              '/ sesja:',
              session.contactId,
            );
            return;
          }
        }

        const wasRinging = session?.state === 'RINGING';
        this.softphoneService.remoteHangup();
        if (wasRinging) {
          // remoteHangup() sets session to null immediately for RINGING state (no ACW needed),
          // so softphoneEndedEffect never fires — close the PHONE tab manually here.
          const phoneTab = this.tabStore.tabs().find((t) => t.type === 'PHONE');
          if (phoneTab) {
            this.tabStore.closeTab(phoneTab.id);
          }
        }
      });

    // When attended transfer bridge completes, Agent2's session gets a proper contact UUID.
    // Update session.contactId, customerName (strip "[Konsultacja] " prefix) and the PHONE tab.
    this.ws.events$
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        filter((e: WsEvent) => e.eventType === 'CALL_BRIDGE_COMPLETE'),
      )
      .subscribe((e: WsEvent) => {
        const payload = e.payload as CallBridgeCompletePayload;

        // Only the consultation this event is about. The event may be delivered twice, and by then
        // the agent can have a newer call or consultation that must keep its own contactId.
        const phoneTab = this.tabStore
          .tabs()
          .find((t) => t.type === 'PHONE' && t.contactId === payload.secondLegCallId);
        const session = this.softphoneService.session();
        const ownSession = session?.contactId === payload.secondLegCallId ? session : null;
        if (!phoneTab && !ownSession) return;

        // BUG #1/#3 fix: strip "[Konsultacja] " prefix from customerName and
        // use the tab's queueName (if any) when updating the softphone session.
        const CONSULT_PREFIX = '[Konsultacja] ';
        const rawName = phoneTab?.customerName ?? ownSession?.customerName ?? '';
        const cleanName = rawName.startsWith(CONSULT_PREFIX)
          ? rawName.slice(CONSULT_PREFIX.length)
          : rawName;
        // Prefer queueName from the bridge event (copied from original contact by backend).
        // Fall back to current session only when backend doesn't send it (old version).
        const queueName = payload.queueName ?? ownSession?.queueName ?? '';

        // Update softphone session: new contactId + clean customerName + queueName.
        if (ownSession) {
          this.softphoneService.updateSessionAfterBridge(
            payload.newContactId,
            cleanName,
            queueName,
          );
        }

        // Update the PHONE tab: new contactId + clean customerName.
        if (phoneTab) {
          this.tabStore.updateTabContactId(phoneTab.id, payload.newContactId, cleanName);
        }
      });

    // The consultation of an attended transfer ended before the bridge. When the consult leg is
    // hung up in the app, the backend sends this to the leg's `agentId`, the consulted agent (also
    // after the initiator's own cancel). The initiator gets it only through the Twilio webhook
    // (no answer / busy / phone disconnect), or when that webhook wins a race.
    this.ws.events$
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        filter((e: WsEvent) => e.eventType === 'CALL_CONSULT_CANCELLED'),
      )
      .subscribe((e: WsEvent) => {
        const payload = e.payload as CallConsultCancelledPayload;
        console.warn('[CallLifecycle] CALL_CONSULT_CANCELLED:', payload);
        this.onConsultCancelled(payload);
      });

    // The bridge handed the customer over: ends the initiator's call even if the response was lost.
    this.ws.events$
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        filter((e: WsEvent) => e.eventType === 'CALL_CONSULT_TRANSFERRED'),
      )
      .subscribe((e: WsEvent) =>
        this.softphoneService.confirmHandover(e.payload as CallConsultTransferredPayload),
      );

    this.ws.events$
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        filter((e: WsEvent) => e.eventType === 'CALL_OFFER_WITHDRAWN'),
      )
      .subscribe((e: WsEvent) => this.onOfferWithdrawn(e.payload as CallOfferWithdrawnPayload));

    // Unicast on answer to every tab of the agent: the ones still ringing drop their copy.
    this.ws.events$
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        filter((e: WsEvent) => e.eventType === 'CALL_ANSWERED_BY_AGENT'),
      )
      .subscribe((e: WsEvent) =>
        this.softphoneService.answeredByAgent(e.payload as CallAnsweredByAgentPayload),
      );

    // Cel konsultacji odebrał połączenie — odblokuj przycisk "Przekaż" u inicjatora.
    // Emitujemy do SoftphoneService zamiast bezpośrednio do komponentu, żeby nie
    // tworzyć zależności between desktop a softphone.component.
    this.ws.events$
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        filter((e: WsEvent) => e.eventType === 'CALL_CONSULT_ANSWERED'),
      )
      .subscribe((e: WsEvent) => {
        const payload = e.payload as CallConsultAnsweredPayload;
        console.warn('[CallLifecycle] CALL_CONSULT_ANSWERED – konsultacja odebrana:', payload);
        this.softphoneService.markConsultAnswered();
      });
  }
}
