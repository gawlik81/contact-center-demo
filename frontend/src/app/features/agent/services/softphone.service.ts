import { Injectable, computed, inject, signal, OnDestroy } from '@angular/core';
import { HttpClient, HttpContext, HttpErrorResponse } from '@angular/common/http';
import {
  Observable,
  Subject,
  catchError,
  map,
  of,
  interval,
  switchMap,
  Subscription,
  firstValueFrom,
} from 'rxjs';
import { SKIP_ERROR_TOAST } from '../../../core/interceptors/error-handler.interceptor';
import { Device, Call as TwilioCall } from '@twilio/voice-sdk';
import {
  CallSession,
  TransferAgentItem,
  TransferQueueItem,
  TransferTargetType,
} from '../models/call-session.model';
import { CallIncomingPayload, ContactAssignedPayload } from '../models/ws-event.model';
import { environment } from '../../../../environments/environment';

/** i18n keys for Twilio Device errors exposed through `twilioDeviceError`. */
export type TwilioDeviceErrorKey =
  | 'agent.softphone.errors.tokenFetch'
  | 'agent.softphone.errors.device';

export interface TransferFailure {
  targetType: TransferTargetType;
  error: HttpErrorResponse;
}

type TransferTarget =
  | { targetType: 'PHONE'; phoneNumber: string }
  | { targetType: 'AGENT'; agentId: string }
  | { targetType: 'QUEUE'; queueId: string };

interface VoiceTokenResponse {
  token: string;
  identity: string;
}

@Injectable({ providedIn: 'root' })
export class SoftphoneService implements OnDestroy {
  private readonly http = inject(HttpClient);

  readonly session = signal<CallSession | null>(null);

  /**
   * True while the schedule-callback modal is open inside SoftphoneComponent.
   * When a call ends (ENDED) and this flag is true, the disposition panel (ACW)
   * is deferred until the modal is closed (confirmed or cancelled).
   */
  readonly callbackModalOpen = signal(false);

  /**
   * Emits once when the consultation target answers the call (CALL_CONSULT_ANSWERED WS event).
   * SoftphoneComponent subscribes to this to set attendedConnected=true only at the right moment.
   */
  readonly consultAnswered$ = new Subject<void>();

  /**
   * Called by AgentDesktopComponent when it receives a CALL_CONSULT_ANSWERED WS event.
   * Notifies SoftphoneComponent that the consultation target has answered — the "Przekaż"
   * (complete transfer) button should now become active.
   */
  markConsultAnswered(): void {
    this.consultAnswered$.next();
  }

  private readonly transferFailedSubject = new Subject<TransferFailure>();
  /**
   * A transfer request failed. The call is already back to ACTIVE (unless it ended meanwhile);
   * CallLifecycleService tells the agent why, so these requests skip the global error toast.
   */
  readonly transferFailed$ = this.transferFailedSubject.asObservable();

  // ── Twilio Voice SDK state ─────────────────────────────────────────────────
  private twilioDevice: Device | null = null;
  /** Signal behind `activeCall`, so "a Twilio leg exists" can feed `computed()` / `effect()`. */
  private readonly activeCallSignal = signal<TwilioCall | null>(null);

  private get activeCall(): TwilioCall | null {
    return this.activeCallSignal();
  }

  private set activeCall(call: TwilioCall | null) {
    this.activeCallSignal.set(call);
  }
  private tokenRefreshSub: Subscription | null = null;

  /** True while Twilio Device is registering or registered */
  readonly twilioDeviceReady = signal<boolean>(false);
  /**
   * i18n key of the last Twilio Device initialization error. Consumers must resolve it with
   * the transloco pipe; raw error detail goes to the console only.
   */
  readonly twilioDeviceError = signal<TwilioDeviceErrorKey | null>(null);
  /** True while a (re)initialization of the Twilio Device is in flight. */
  readonly twilioDeviceInitializing = signal<boolean>(false);
  private initInFlight: Promise<void> | null = null;
  /** Bumped by resetForLogout(); an init started under an older generation must not touch state. */
  private initGeneration = 0;

  // ── UI timers ──────────────────────────────────────────────────────────────
  private durationInterval: ReturnType<typeof setInterval> | null = null;
  private cleanupTimeout: ReturnType<typeof setTimeout> | null = null;
  private transferTimeout: ReturnType<typeof setTimeout> | null = null;

  /**
   * Stores the second-leg call ID returned by the backend after an attended transfer
   * is initiated. Required to call the bridge endpoint when the agent completes the transfer.
   */
  private secondLegCallId: string | null = null;

  /** Sequence number of the latest transfer request; older responses are stale. */
  private transferAttempt = 0;

  // ── Twilio Device lifecycle ────────────────────────────────────────────────

  /** Factory seam for the Twilio Device (overridden in tests; the SDK needs WebRTC). */
  protected createTwilioDevice(token: string): Device {
    return new Device(token, {
      logLevel: 1,
      codecPreferences: [TwilioCall.Codec.Opus, TwilioCall.Codec.PCMU],
    });
  }

  /**
   * Initializes the Twilio Voice Device by fetching an Access Token with VoiceGrant
   * from the backend and registering the device under the agent's identity.
   *
   * Safe to call multiple times — destroys the previous device before creating a new one.
   */
  initializeTwilioDevice(): Promise<void> {
    // Coalesce concurrent calls so two Devices are never registered for one agent.
    if (this.initInFlight) return this.initInFlight;
    this.twilioDeviceInitializing.set(true);
    const generation = this.initGeneration;
    const run = this.doInitializeTwilioDevice(generation).finally(() => {
      if (generation !== this.initGeneration) return; // reset owns the flags now
      this.initInFlight = null;
      this.twilioDeviceInitializing.set(false);
    });
    this.initInFlight = run;
    return run;
  }

  /**
   * Manual retry from the UI. Coalesces with an init in flight; no-op during a call (destroying
   * the Device would drop it). The visible error is cleared only once the Device registers.
   */
  retryTwilioDevice(): Promise<void> {
    if (this.isCallInProgress()) return Promise.resolve();
    return this.initializeTwilioDevice();
  }

  /** True while a call exists in any direction (see `callOrLegActive`). */
  isCallInProgress(): boolean {
    return this.callOrLegActive();
  }

  /** Signal-only view of "a call exists", safe to read from `computed()` in components. */
  readonly callInProgress = computed(() => {
    const s = this.session();
    return s != null && s.state !== 'ENDED';
  });

  /**
   * A session exists (not ENDED) OR a Twilio leg is held. The leg is set before the session while
   * an outbound call is being dialled (about 1.5 s), so this is the single source for "do not
   * unload / reload the page now" (beforeunload guard and RELOAD_BLOCKERS).
   */
  readonly callOrLegActive = computed(
    () => this.callInProgress() || this.activeCallSignal() != null,
  );

  private async doInitializeTwilioDevice(generation: number): Promise<void> {
    const stale = () => generation !== this.initGeneration;

    let response: VoiceTokenResponse;
    try {
      response = await firstValueFrom(
        this.http.get<VoiceTokenResponse>(`${environment.apiUrl}/telephony/voice-token`, {
          context: new HttpContext().set(SKIP_ERROR_TOAST, true),
        }),
      );
    } catch (err) {
      if (stale()) return;
      if (err instanceof HttpErrorResponse && err.status === 404) {
        console.info(
          '[SoftphoneService] Brak konfiguracji Twilio dla tenanta – Voice SDK wyłączony.',
        );
        this.twilioDeviceError.set(null);
        return;
      }
      const msg = err instanceof Error ? err.message : String(err);
      console.warn(
        '[SoftphoneService] Nie udało się pobrać voice-token — Twilio Device nie zostanie zainicjalizowany.',
        msg,
      );
      this.twilioDeviceError.set('agent.softphone.errors.tokenFetch');
      return;
    }

    // Logout happened while the token was in flight, or a call started: do not touch the Device.
    if (stale() || this.isCallInProgress()) return;

    // Cleanup previous device if exists
    this.destroyTwilioDevice();

    let device: Device | null = null;
    try {
      device = this.createTwilioDevice(response.token);

      device.on('incoming', (call: TwilioCall) => {
        if (stale()) return;
        this.handleIncomingCall(call);
      });

      // Handlers of a Device from an older generation (reset during register()) must be inert.
      device.on('registered', () => {
        if (stale()) return;
        console.log('[SoftphoneService] Twilio Device zarejestrowany jako:', response.identity);
        this.twilioDeviceError.set(null);
        this.twilioDeviceReady.set(true);
      });

      device.on('unregistered', () => {
        if (stale()) return;
        console.log('[SoftphoneService] Twilio Device wyrejestrowany.');
        this.twilioDeviceReady.set(false);
      });

      // Twilio emits (twilioError, call?): `call` is set for errors scoped to a single call,
      // which must not mark the whole telephony as unavailable.
      device.on('error', (error: Error, call?: unknown) => {
        if (stale()) return;
        console.error('[SoftphoneService] Twilio Device error:', error.message);
        if (call) return;
        this.twilioDeviceError.set('agent.softphone.errors.device');
        this.twilioDeviceReady.set(false);
      });

      await device.register();
      if (stale()) {
        // resetForLogout() ran during register(): this Device belongs to the previous session.
        device.removeAllListeners();
        device.destroy();
        return;
      }
      this.twilioDevice = device;

      this.startTokenRefreshSchedule();
    } catch (err) {
      try {
        device?.removeAllListeners();
        device?.destroy();
      } catch {
        // ignore errors during cleanup
      }
      if (stale()) return;
      const msg = err instanceof Error ? err.message : String(err);
      console.error('[SoftphoneService] Błąd inicjalizacji Twilio Device:', msg);
      this.twilioDeviceError.set('agent.softphone.errors.device');
      this.twilioDeviceReady.set(false);
    }
  }

  /**
   * Handles an incoming Twilio Voice call leg directed at this agent's identity
   * (e.g. client:agent-{UUID}).
   *
   * Auto-accepts if the agent already has an active softphone session in state RINGING
   * or ACTIVE (i.e. they already clicked "Odbierz" in the UI), otherwise rejects.
   */
  private handleIncomingCall(call: TwilioCall): void {
    this.activeCall = call;

    // The SDK ends a leg on its own (caller cancelled, remote hangup, rejection). Clear the stored
    // leg then, but only if it is still the current one: an event of an old leg must not drop a
    // newer one. Session state is untouched here; the existing WS/hangup flows own it.
    const clearIfCurrent = (): void => {
      if (this.activeCall === call) {
        this.activeCall = null;
      }
    };
    call.on('cancel', clearIfCurrent);
    call.on('disconnect', clearIfCurrent);
    call.on('reject', clearIfCurrent);

    const session = this.session();

    if (session === null) {
      // Give WS event time to arrive (race: SDK may fire before CALL_TRANSFER_CONSULT WS event)
      setTimeout(() => {
        const currentSession = this.session();
        if (currentSession === null) {
          console.warn(
            '[SoftphoneService] Incoming Twilio call received but no active softphone session — rejecting.',
          );
          if (this.activeCall === call) {
            try {
              call.reject();
            } catch {
              // the leg may already be cancelled; it is gone either way
            } finally {
              this.activeCall = null;
            }
          }
        } else if (currentSession.state === 'ACTIVE') {
          if (this.activeCall === call) {
            call.accept();
          }
        }
        // state RINGING: wait for answerCall() to call acceptIncomingCall()
      }, 1500);
      return;
    }

    if (session.state === 'ACTIVE') {
      // Agent clicked "Odbierz" before Twilio call arrived — accept immediately
      console.log(
        '[SoftphoneService] Auto-accepting Twilio incoming call for contact:',
        session.contactId,
      );
      call.accept();
    }
    // state === 'RINGING': store the call and wait for answerCall() to call acceptIncomingCall()
  }

  /**
   * Accepts the stored Twilio incoming call leg.
   * Called indirectly through answerCall() after HTTP acknowledge.
   */
  acceptIncomingCall(): void {
    if (!this.activeCall) {
      console.warn('[SoftphoneService] acceptIncomingCall: brak aktywnego połączenia Twilio.');
      return;
    }
    this.activeCall.accept();
  }

  /**
   * Rejects the stored Twilio incoming call leg.
   */
  rejectIncomingCall(): void {
    if (!this.activeCall) {
      return;
    }
    try {
      this.activeCall.reject();
    } catch {
      // the leg may already be cancelled; it is gone either way
    } finally {
      this.activeCall = null;
    }
  }

  // ── Call state machine ─────────────────────────────────────────────────────

  /**
   * Returns the second-leg call ID stored during attended transfer initiation.
   * Used by AgentDesktop to filter out CALL_HANGUP events for the consultation leg
   * so they do not prematurely end the main session.
   */
  getSecondLegCallId(): string | null {
    return this.secondLegCallId;
  }

  /**
   * Updates the contactId in the current session.
   * Called when attended transfer bridge completes – Agent2 gets a proper contact UUID
   * to replace the Twilio CA... SID that was used during consultation.
   */
  updateContactId(newContactId: string): void {
    const s = this.session();
    if (!s) return;
    this.session.set({ ...s, contactId: newContactId });
  }

  /**
   * Updates the session after an attended transfer bridge completes on Agent2's side.
   * Clears the consultation prefix from customerName and resets queueName.
   * Called by AgentDesktop on CALL_BRIDGE_COMPLETE.
   */
  updateSessionAfterBridge(newContactId: string, customerName: string, queueName: string): void {
    const s = this.session();
    if (!s) return;
    this.session.set({ ...s, contactId: newContactId, customerName, queueName });
  }

  updateCustomerName(customerName: string): void {
    const s = this.session();
    if (!s) return;
    this.session.set({ ...s, customerName });
  }

  /**
   * Starts a RINGING session. Idempotent per contact (FE-186): a repeated event for a call that is
   * still in progress must not reset it (an ACTIVE call would fall back to RINGING).
   */
  incomingCall(payload: CallIncomingPayload | ContactAssignedPayload): void {
    const current = this.session();
    if (current?.contactId === payload.contactId && current.state !== 'ENDED') return;

    const customerPhone =
      'customerPhone' in payload ? payload.customerPhone : payload.customerIdentifier;
    const queueName = 'queueName' in payload ? payload.queueName : '';
    this.clearTimers();
    this.session.set({
      contactId: payload.contactId,
      customerName: payload.customerName,
      customerPhone,
      queueName: queueName ?? '',
      state: 'RINGING',
      startedAt: null,
      duration: 0,
      isMuted: false,
      holdStartedAt: null,
      holdDuration: 0,
      transferTarget: null,
    });
  }

  private readonly answeredSubject = new Subject<string>();
  /** Contact id, once the answer request has settled: the contact is the agent's by then. */
  readonly answered$ = this.answeredSubject.asObservable();

  private readonly answerRefusedSubject = new Subject<{ contactId: string; status: number }>();
  /**
   * Contact id whose answer the backend refused (4xx), with the HTTP status: 404 means the call
   * is gone (customer hung up first), anything else that it is not this agent's.
   */
  readonly answerRefused$ = this.answerRefusedSubject.asObservable();

  answerCall(): void {
    const s = this.session();
    if (!s || s.state !== 'RINGING') return;
    // Optimistically update UI state; fire-and-forget the HTTP request
    const now = new Date();
    this.session.set({ ...s, state: 'ACTIVE', startedAt: now });
    this.startDurationTimer();

    // If a Twilio incoming call is already waiting (race condition: arrived before answerCall),
    // accept it now. If it has not arrived yet, handleIncomingCall() will auto-accept it.
    if (this.activeCall) {
      this.acceptIncomingCall();
    }

    this.answerCallHttp(s.contactId)
      .pipe(
        map(() => true),
        catchError((err: unknown) => {
          if (err instanceof HttpErrorResponse && err.status >= 400 && err.status < 500) {
            this.rollbackRefusedAnswer(s.contactId, err.status);
            return of(false);
          }
          return of(true);
        }),
      )
      .subscribe((ok) => {
        if (ok) this.answeredSubject.next(s.contactId);
      });
  }

  /**
   * The backend refused the answer (403/409/404): the call is not offered to this agent, so the
   * optimistic ACTIVE state must not stay on screen as a live call that does not exist.
   */
  private rollbackRefusedAnswer(contactId: string, status: number): void {
    const current = this.session();
    if (current?.contactId !== contactId) return;
    this.clearTimers();
    this.session.set(null);
    try {
      this.rejectIncomingCall();
    } catch {
      this.activeCall = null;
    }
    this.answerRefusedSubject.next({ contactId, status });
  }

  hangupCall(): void {
    const s = this.session();
    if (!s || s.state === 'ENDED' || s.state === 'RINGING') {
      this.clearTimers();
      this.session.set(null);
      return;
    }
    // Optimistically update UI state; fire-and-forget the HTTP request
    this.stopDurationTimer();
    this.session.set({ ...s, state: 'ENDED' });
    this.hangupCallHttp(s.contactId)
      .pipe(
        catchError((err) => {
          console.error('[SoftphoneService] hangupCall HTTP error:', err);
          return of(null);
        }),
      )
      .subscribe();
    this.cleanupTimeout = setTimeout(() => {
      this.session.set(null);
      this.activeCall = null;
    }, 2000);
  }

  /**
   * Handles a remote hangup initiated by the customer (CALL_HANGUP WebSocket event).
   *
   * Unlike hangupCall() (agent-initiated), this does NOT fire an HTTP hangup request
   * because Twilio has already ended the call. It only transitions the local session
   * to ENDED so the disposition panel (ACW) appears automatically.
   *
   * Safe to call when session is null or already ENDED (no-op in those cases).
   */
  remoteHangup(): void {
    const s = this.session();
    if (!s || s.state === 'ENDED') {
      return;
    }
    this.stopDurationTimer();
    if (s.state === 'RINGING') {
      if (this.activeCall) {
        try {
          this.activeCall.reject();
        } catch {
          // ignore
        }
        this.activeCall = null;
      }
      this.clearTimers();
      this.session.set(null);
      return;
    }
    // Disconnect the Twilio call leg on the agent side if still active.
    // disconnectAll() covers outbound calls where activeCall reference may be null
    // (the outbound leg is owned by the Device, not stored in activeCall).
    if (this.twilioDevice) {
      try {
        this.twilioDevice.disconnectAll();
      } catch {
        // ignore — device may already be in a disconnected state
      }
    } else if (this.activeCall) {
      try {
        this.activeCall.disconnect();
      } catch {
        // ignore — call may already be disconnected
      }
    }
    this.session.set({ ...s, state: 'ENDED' });
    this.cleanupTimeout = setTimeout(() => {
      this.session.set(null);
      this.activeCall = null;
    }, 2000);
  }

  /**
   * Anuluje sesję konsultacji bez przechodzenia do ACW (After Contact Work).
   *
   * Wywoływane gdy Agent1 anuluje attended transfer przed wykonaniem bridge.
   * W odróżnieniu od remoteHangup() NIE ustawia stanu ENDED (który wyzwala ACW
   * w softphoneEndedEffect) — zamiast tego natychmiast czyści sesję do null,
   * co sprawia że effect nie przejdzie do AFTER_CONTACT.
   *
   * Backend już ustawił status Agent2 na AVAILABLE — frontend nie powinien
   * wywoływać API zmiany statusu.
   */
  cancelConsultSession(): void {
    const s = this.session();
    if (!s) return;

    this.clearTimers();

    // Rozłącz Twilio jeśli aktywne
    if (this.twilioDevice) {
      try {
        this.twilioDevice.disconnectAll();
      } catch {
        // ignore — device może być już rozłączony
      }
    } else if (this.activeCall) {
      try {
        this.activeCall.disconnect();
      } catch {
        // ignore
      }
    }

    // Wyczyść sesję bezpośrednio do null – omijamy stan ENDED żeby nie wyzwolić ACW
    this.session.set(null);
    this.activeCall = null;
  }

  /**
   * Przywraca sesję do stanu ACTIVE po tym, jak cel konsultacji (Agent1) był niedostępny
   * (busy / no-answer) i backend wysłał CALL_CONSULT_CANCELLED.
   *
   * Różni się od cancelConsultSession() tym, że:
   * - NIE rozłącza urządzenia Twilio — agent-inicjator nadal uczestniczy w konferencji z klientem.
   * - NIE czyści sesji do null — zamiast tego wraca do stanu ACTIVE.
   * - Kasuje secondLegCallId — noga konsultacyjna jest już zakończona server-side.
   *
   * Wywoływana wyłącznie gdy sesja jest w stanie TRANSFERRING (agent jest inicjatorem
   * konsultacji). Dla agenta będącego celem konsultacji używaj cancelConsultSession().
   */
  restoreToActiveAfterConsultCancel(): void {
    const s = this.session();
    if (!s || s.state !== 'TRANSFERRING') return;
    this.secondLegCallId = null;
    this.session.set({ ...s, state: 'ACTIVE', transferTarget: null });
    this.startDurationTimer();
  }

  rejectCall(): void {
    const s = this.session();
    if (!s || s.state !== 'RINGING') return;
    this.clearTimers();
    this.session.set(null);
    this.rejectIncomingCall();
    this.hangupCallHttp(s.contactId)
      .pipe(catchError(() => of(null)))
      .subscribe();
  }

  toggleMute(): void {
    const s = this.session();
    if (!s || (s.state !== 'ACTIVE' && s.state !== 'ON_HOLD')) return;
    const newMuted = !s.isMuted;
    this.session.set({ ...s, isMuted: newMuted });
    this.muteCallHttp(s.contactId, newMuted)
      .pipe(
        catchError(() => {
          // The server state did not change: show the real mute state again.
          const cur = this.session();
          if (cur?.contactId === s.contactId && cur.isMuted === newMuted) {
            this.session.set({ ...cur, isMuted: !newMuted });
          }
          return of(null);
        }),
      )
      .subscribe();
  }

  toggleHold(): void {
    const s = this.session();
    if (!s) return;
    if (s.state === 'ACTIVE') {
      this.stopDurationTimer();
      this.session.set({ ...s, state: 'ON_HOLD', holdStartedAt: new Date() });
      this.holdCallHttp(s.contactId, true)
        .pipe(
          catchError(() => {
            const cur = this.session();
            if (cur?.contactId === s.contactId && cur.state === 'ON_HOLD') {
              this.session.set({ ...cur, state: 'ACTIVE', holdStartedAt: null });
              this.startDurationTimer();
            }
            return of(null);
          }),
        )
        .subscribe();
    } else if (s.state === 'ON_HOLD') {
      const holdMs = s.holdStartedAt ? new Date().getTime() - s.holdStartedAt.getTime() : 0;
      const addedHoldSec = Math.floor(holdMs / 1000);
      this.session.set({
        ...s,
        state: 'ACTIVE',
        holdStartedAt: null,
        holdDuration: s.holdDuration + addedHoldSec,
      });
      this.startDurationTimer();
      this.holdCallHttp(s.contactId, false)
        .pipe(
          catchError(() => {
            const cur = this.session();
            if (cur?.contactId === s.contactId && cur.state === 'ACTIVE') {
              // Still on hold on the server: put the hold clock back where it was.
              this.stopDurationTimer();
              this.session.set({
                ...cur,
                state: 'ON_HOLD',
                holdStartedAt: s.holdStartedAt,
                holdDuration: s.holdDuration,
              });
            }
            return of(null);
          }),
        )
        .subscribe();
    }
  }

  initiateBlindTransfer(target: string, onSettled?: () => void): void {
    const s = this.session();
    if (!s || s.state !== 'ACTIVE') {
      onSettled?.();
      return;
    }
    this.blindTransfer(
      s,
      s.contactId,
      { targetType: 'PHONE', phoneNumber: target },
      target,
      onSettled,
    );
  }

  initiateAttendedTransfer(target: string, onSettled?: () => void): void {
    const s = this.session();
    if (!s || s.state !== 'ACTIVE') {
      onSettled?.();
      return;
    }
    this.attendedTransfer(
      s,
      s.contactId,
      { targetType: 'PHONE', phoneNumber: target },
      target,
      onSettled,
    );
  }

  completeAttendedTransfer(onSettled?: () => void): void {
    const s = this.session();
    if (!s || s.state !== 'TRANSFERRING') {
      onSettled?.();
      return;
    }
    if (!this.secondLegCallId) {
      console.warn('[SoftphoneService] completeAttendedTransfer: brak secondLegCallId, anulowanie');
      onSettled?.();
      return;
    }
    this.http
      .post(
        `${environment.apiUrl}/telephony/calls/${encodeURIComponent(s.contactId)}/bridge/${encodeURIComponent(this.secondLegCallId)}`,
        {},
      )
      .pipe(catchError(() => of(null)))
      .subscribe(() => {
        onSettled?.();
        this.secondLegCallId = null;
        this.session.set({ ...s, state: 'ENDED' });
        this.cleanupTimeout = setTimeout(() => {
          this.session.set(null);
          this.activeCall = null;
        }, 2000);
      });
  }

  cancelTransfer(): void {
    const s = this.session();
    if (!s || s.state !== 'TRANSFERRING') return;
    const secondLegId = this.secondLegCallId;
    this.secondLegCallId = null;
    this.session.set({ ...s, state: 'ACTIVE', transferTarget: null });
    this.startDurationTimer();
    if (secondLegId) {
      this.hangupCallHttp(secondLegId)
        .pipe(catchError(() => of(null)))
        .subscribe();
    }
  }

  // ── Transfer to AGENT ──────────────────────────────────────────────────────

  initiateBlindTransferToAgent(
    callId: string,
    agentId: string,
    displayName: string,
    onSettled?: () => void,
  ): void {
    const s = this.session();
    if (!s || s.state !== 'ACTIVE') {
      onSettled?.();
      return;
    }
    this.blindTransfer(s, callId, { targetType: 'AGENT', agentId }, displayName, onSettled);
  }

  initiateAttendedTransferToAgent(
    callId: string,
    agentId: string,
    displayName: string,
    onSettled?: () => void,
  ): void {
    const s = this.session();
    if (!s || s.state !== 'ACTIVE') {
      onSettled?.();
      return;
    }
    this.attendedTransfer(s, callId, { targetType: 'AGENT', agentId }, displayName, onSettled);
  }

  // ── Transfer to QUEUE ──────────────────────────────────────────────────────

  initiateBlindTransferToQueue(
    callId: string,
    queueId: string,
    displayName: string,
    onSettled?: () => void,
  ): void {
    const s = this.session();
    if (!s || s.state !== 'ACTIVE') {
      onSettled?.();
      return;
    }
    this.blindTransfer(s, callId, { targetType: 'QUEUE', queueId }, displayName, onSettled);
  }

  // ── Transfer requests ──────────────────────────────────────────────────────

  private blindTransfer(
    s: CallSession,
    callId: string,
    target: TransferTarget,
    label: string,
    onSettled?: () => void,
  ): void {
    const attempt = ++this.transferAttempt;
    this.stopDurationTimer();
    this.session.set({ ...s, state: 'TRANSFERRING', transferTarget: label });
    this.transferHttp(callId, 'BLIND', target).subscribe({
      next: () => {
        this.settleTransfer(attempt, onSettled);
        if (!this.isCurrentTransfer(attempt, s.contactId)) return;
        this.transferTimeout = setTimeout(() => {
          if (!this.isCurrentTransfer(attempt, s.contactId)) return;
          this.session.set({ ...this.session()!, state: 'ENDED' });
          this.cleanupTimeout = setTimeout(() => {
            this.session.set(null);
            this.activeCall = null;
          }, 2000);
        }, 1500);
      },
      error: (error: HttpErrorResponse) => {
        this.failTransfer(attempt, s.contactId, target.targetType, error);
        this.settleTransfer(attempt, onSettled);
      },
    });
  }

  private attendedTransfer(
    s: CallSession,
    callId: string,
    target: TransferTarget,
    label: string,
    onSettled?: () => void,
  ): void {
    const attempt = ++this.transferAttempt;
    this.stopDurationTimer();
    this.session.set({ ...s, state: 'TRANSFERRING', transferTarget: label });
    this.transferHttp(callId, 'ATTENDED', target).subscribe({
      next: (resp) => {
        if (resp?.secondLegCallId && this.isCurrentTransfer(attempt, s.contactId)) {
          this.secondLegCallId = resp.secondLegCallId;
        }
        this.settleTransfer(attempt, onSettled);
      },
      error: (error: HttpErrorResponse) => {
        this.failTransfer(attempt, s.contactId, target.targetType, error);
        this.settleTransfer(attempt, onSettled);
      },
    });
  }

  /** False once a newer transfer was started or the session moved to another contact. */
  private isCurrentTransfer(attempt: number, contactId: string): boolean {
    return attempt === this.transferAttempt && this.session()?.contactId === contactId;
  }

  /** A superseded request must not release the buttons while the newer one is in flight. */
  private settleTransfer(attempt: number, onSettled?: () => void): void {
    if (attempt === this.transferAttempt) onSettled?.();
  }

  private transferHttp(
    callId: string,
    transferType: 'BLIND' | 'ATTENDED',
    target: TransferTarget,
  ): Observable<{ secondLegCallId?: string } | null> {
    return this.http.post<{ secondLegCallId?: string } | null>(
      `${environment.apiUrl}/telephony/calls/${encodeURIComponent(callId)}/transfer`,
      { transferType, ...target },
      { context: new HttpContext().set(SKIP_ERROR_TOAST, true) },
    );
  }

  /**
   * Puts the call back to ACTIVE, but only if it is still being transferred: a customer hangup or
   * a cancel while the request was in flight must not be undone. Stale errors are ignored.
   */
  private failTransfer(
    attempt: number,
    contactId: string,
    targetType: TransferTargetType,
    error: HttpErrorResponse,
  ): void {
    if (!this.isCurrentTransfer(attempt, contactId)) return;
    this.secondLegCallId = null;
    const current = this.session();
    if (current?.state === 'TRANSFERRING') {
      this.session.set({ ...current, state: 'ACTIVE', transferTarget: null });
      this.startDurationTimer();
    }
    this.transferFailedSubject.next({ targetType, error });
  }

  // ── Transfer list endpoints ────────────────────────────────────────────────

  /**
   * Fetches the list of available agents for transfer panel selection.
   */
  fetchTransferAgents(): Observable<TransferAgentItem[]> {
    return this.http.get<TransferAgentItem[]>(`${environment.apiUrl}/telephony/transfer/agents`);
  }

  /**
   * Fetches the list of available queues for transfer panel selection.
   */
  fetchTransferQueues(): Observable<TransferQueueItem[]> {
    return this.http.get<TransferQueueItem[]>(`${environment.apiUrl}/telephony/transfer/queues`);
  }

  // ── Telephony HTTP API ─────────────────────────────────────────────────────

  /** Answer an incoming call. callId is the contact ID. */
  answerCallHttp(callId: string): Observable<void> {
    return this.http.post<void>(
      `${environment.apiUrl}/telephony/calls/${encodeURIComponent(callId)}/answer`,
      null,
    );
  }

  /** Hang up an active or ringing call. */
  hangupCallHttp(callId: string): Observable<void> {
    return this.http.post<void>(
      `${environment.apiUrl}/telephony/calls/${encodeURIComponent(callId)}/hangup`,
      null,
      { context: new HttpContext().set(SKIP_ERROR_TOAST, true) },
    );
  }

  /** Place a call on hold or take it off hold. */
  holdCallHttp(callId: string, hold: boolean): Observable<void> {
    return this.http.post<void>(
      `${environment.apiUrl}/telephony/calls/${encodeURIComponent(callId)}/hold`,
      null,
      { params: { hold: String(hold) }, context: new HttpContext().set(SKIP_ERROR_TOAST, true) },
    );
  }

  /** Mute or unmute the microphone for a call. */
  muteCallHttp(callId: string, mute: boolean): Observable<void> {
    return this.http.post<void>(
      `${environment.apiUrl}/telephony/calls/${encodeURIComponent(callId)}/mute`,
      null,
      { params: { mute: String(mute) }, context: new HttpContext().set(SKIP_ERROR_TOAST, true) },
    );
  }

  // ── Token refresh ──────────────────────────────────────────────────────────

  /**
   * Schedules a token refresh every 55 minutes (token TTL is 3600s).
   * The Device.updateToken() call re-registers without destroying the device.
   */
  private startTokenRefreshSchedule(): void {
    this.tokenRefreshSub?.unsubscribe();
    // 3300000 ms = 55 minutes
    this.tokenRefreshSub = interval(3_300_000)
      .pipe(
        switchMap(() =>
          this.http.get<VoiceTokenResponse>(`${environment.apiUrl}/telephony/voice-token`).pipe(
            catchError((err) => {
              console.warn('[SoftphoneService] Token refresh failed:', err);
              return of(null);
            }),
          ),
        ),
      )
      .subscribe((response) => {
        if (response && this.twilioDevice) {
          this.twilioDevice.updateToken(response.token);
          console.log('[SoftphoneService] Twilio Device token odświeżony.');
        }
      });
  }

  // ── Cleanup ────────────────────────────────────────────────────────────────

  private destroyTwilioDevice(): void {
    this.clearTimers();
    this.tokenRefreshSub?.unsubscribe();
    this.tokenRefreshSub = null;
    if (this.twilioDevice) {
      try {
        this.twilioDevice.removeAllListeners();
        this.twilioDevice.destroy();
      } catch {
        // ignore errors during cleanup
      }
      this.twilioDevice = null;
      this.twilioDeviceReady.set(false);
    }
    this.activeCall = null;
  }

  /**
   * Fully resets the softphone state when the agent logs out.
   *
   * SoftphoneService is `providedIn: 'root'`, so it survives across
   * login/logout cycles within the same browser tab — Angular DI does not
   * recreate root singletons on route changes. Without this reset, a stale
   * Twilio Device (registered under the previous agent's identity, with its
   * own signaling WebSocket and media/AudioContext resources) keeps running
   * in the background. When the next agent logs in and a new Device is
   * created, it can end up "registered" (fires the `registered` event) while
   * its underlying media layer is left in a broken state inherited from the
   * stale device's teardown — resulting in calls that reach ACTIVE/
   * CALL_ANSWERED on the backend but never establish audio on either side.
   *
   * Called from AgentShellComponent.ngOnDestroy() (i.e. when navigating away
   * from the agent area, such as on logout) to guarantee the next
   * initializeTwilioDevice() call starts from a completely clean slate.
   */
  resetForLogout(): void {
    this.initGeneration++;
    this.initInFlight = null;
    this.twilioDeviceInitializing.set(false);
    this.destroyTwilioDevice();
    this.clearTimers();
    this.session.set(null);
    this.twilioDeviceError.set(null);
    this.secondLegCallId = null;
  }

  ngOnDestroy(): void {
    this.destroyTwilioDevice();
    this.clearTimers();
  }

  // ── Internal helpers ───────────────────────────────────────────────────────

  private startDurationTimer(): void {
    this.stopDurationTimer();
    this.durationInterval = setInterval(() => {
      const s = this.session();
      if (s && s.state === 'ACTIVE') {
        this.session.set({ ...s, duration: s.duration + 1 });
      }
    }, 1000);
  }

  private stopDurationTimer(): void {
    if (this.durationInterval !== null) {
      clearInterval(this.durationInterval);
      this.durationInterval = null;
    }
  }

  private clearTimers(): void {
    this.stopDurationTimer();
    if (this.cleanupTimeout !== null) {
      clearTimeout(this.cleanupTimeout);
      this.cleanupTimeout = null;
    }
    if (this.transferTimeout !== null) {
      clearTimeout(this.transferTimeout);
      this.transferTimeout = null;
    }
  }
}
