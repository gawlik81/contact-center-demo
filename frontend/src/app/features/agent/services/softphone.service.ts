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
  retry,
  timeout,
  throwError,
  timer,
} from 'rxjs';
import {
  SILENT_ERROR_CODES,
  SKIP_ERROR_TOAST,
  SKIP_UNCONFIRMED_TOAST,
  problemErrorCode,
} from '../../../core/interceptors/error-handler.interceptor';
import { Device, Call as TwilioCall } from '@twilio/voice-sdk';
import {
  CallSession,
  TransferAgentItem,
  TransferQueueItem,
  TransferTargetType,
} from '../models/call-session.model';
import {
  CallAnsweredByAgentPayload,
  CallConsultTransferredPayload,
  CallIncomingPayload,
  ContactAssignedPayload,
} from '../models/ws-event.model';
import { environment } from '../../../../environments/environment';
import { CallAction } from './call-action-error-message';
import { isIncompleteAuthError } from '../../../core/services/auth-incomplete';

/** i18n keys for Twilio Device errors exposed through `twilioDeviceError`. */
export type TwilioDeviceErrorKey =
  | 'agent.softphone.errors.tokenFetch'
  | 'agent.softphone.errors.tokenRefresh'
  | 'agent.softphone.errors.device';

/** A call control request that has not answered by now counts as unconfirmed. */
export const CALL_ACTION_TIMEOUT_MS = 30_000;
/** Refresh retries: the token is renewed 5 minutes before it expires, so all fit in that window. */
export const TOKEN_REFRESH_RETRIES = 3;
export const TOKEN_REFRESH_RETRY_MS = 30_000;
/** Asking whether an answer with no usable response went through. */
export const ANSWER_CHECK_TIMEOUT_MS = 10_000;
/** An answer request this slow no longer holds the Twilio leg back: the agent gets the audio. */
export const ANSWER_LEG_HOLD_MS = 10_000;
/** Names the browser tab's answer, so a lost response can be told from another tab's answer. */
export const ANSWER_ATTEMPT_HEADER = 'X-Answer-Attempt-Id';
/** Asking again cannot change these answers. */
const TOKEN_REFRESH_FINAL_STATUSES = [401, 403, 404];

/**
 * 409 codes of a dialer / callback offer this browser was never connected to (BE-433): it rings on
 * the agent's phone, or has moved on. Only the card goes: nothing to hang up or to dispose of.
 */
const OFFER_LOST_CODES: readonly string[] = ['OFFERED_ON_PHONE', 'OFFER_GONE'];

const isOfferLost = (error: HttpErrorResponse): boolean =>
  error.status === 409 && OFFER_LOST_CODES.includes(problemErrorCode(error) ?? '');

export interface CallActionFailure {
  action: CallAction | 'tokenRefresh';
  error: HttpErrorResponse;
}

/** Actions that wait for the server; a second click is ignored until the first one is settled. */
export type PendingAction = 'hangup' | 'reject' | 'hold' | 'mute' | 'bridge' | 'cancel';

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

/**
 * Whose answer the server registered, by its attempt id. `unknown` (no id: older backend) is never
 * a match and never proof of another tab.
 */
type AnswerOwner = 'mine' | 'elsewhere' | 'unknown';

/**
 * What the session says about an answer whose response was lost. `answered`: by this agent, the tab
 * is unknown.
 */
type AnswerCheck = 'mine' | 'elsewhere' | 'answered' | 'unanswered' | 'gone' | 'forbidden';

/** Incomplete MFA ends the session with its own notice, so it counts as plain unanswered. */
const toAnswerCheck = (error: HttpErrorResponse): AnswerCheck => {
  if (error.status === 404) return 'gone';
  return error.status === 403 && !isIncompleteAuthError(error) ? 'forbidden' : 'unanswered';
};

/** A timeout (and anything else without a response) reads as status 0. */
function asHttpError(error: unknown): HttpErrorResponse {
  return error instanceof HttpErrorResponse ? error : new HttpErrorResponse({ status: 0, error });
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

  /** The server ended the consultation (CALL_CONSULT_CANCELLED): "answered" no longer holds. */
  readonly consultCancelled$ = new Subject<void>();

  private readonly transferFailedSubject = new Subject<TransferFailure>();
  /**
   * A transfer request failed. The call is already back to ACTIVE (unless it ended meanwhile);
   * CallLifecycleService tells the agent why, so these requests skip the global error toast.
   */
  readonly transferFailed$ = this.transferFailedSubject.asObservable();

  private readonly handoverConfirmedSubject = new Subject<void>();
  /**
   * A handover the agent could not be sure of (lost bridge response, or a cancel that came too
   * late) turned out to be done. An ordinary successful bridge does not emit.
   */
  readonly handoverConfirmed$ = this.handoverConfirmedSubject.asObservable();

  private readonly actionFailedSubject = new Subject<CallActionFailure>();
  /** A call action failed; the session already shows what the server has. */
  readonly actionFailed$ = this.actionFailedSubject.asObservable();

  /** Contact id per action that is waiting for the server. */
  private readonly pending = signal<Partial<Record<PendingAction, string>>>({});

  /** True while the action is in flight for the call on screen. Safe in templates. */
  isPending(action: PendingAction): boolean {
    const contactId = this.pending()[action];
    return contactId != null && contactId === this.session()?.contactId;
  }

  /**
   * Contact whose bridge request got no definite answer (network error, timeout, 5xx): the
   * customer may already be with the other party.
   */
  private readonly unconfirmedBridge = signal<string | null>(null);

  /**
   * The last bridge whose outcome the server did not report. Outlives the consultation view (the
   * consultation may be cancelled server-side), because the server then refuses to hang up the call
   * until the bridge is retried.
   */
  private unknownBridge: { contactId: string; leg: string; label: string | null } | null = null;

  isBridgeUnconfirmed(): boolean {
    const s = this.session();
    return s?.state === 'TRANSFERRING' && this.unconfirmedBridge() === s.contactId;
  }

  /**
   * True while the customer may be with someone else (bridge in flight or unconfirmed). Hanging up
   * the original contact would then drop the customer's own leg, so nothing may send it.
   */
  isHangupBlocked(): boolean {
    return this.isBridgeUnconfirmed() || this.isPending('bridge');
  }

  private readonly callRejectedSubject = new Subject<string>();
  /** Contact id of a ringing call the server has confirmed as rejected (or as already gone). */
  readonly callRejected$ = this.callRejectedSubject.asObservable();

  private readonly offerLostSubject = new Subject<string>();
  /**
   * Contact id of a call the server says is not (or no longer) offered to this browser (BE-433), as
   * the answer to a reject or hang-up. The session is already gone and nothing else is to be sent.
   */
  readonly offerLost$ = this.offerLostSubject.asObservable();

  /** True from the "answer" click until the server settles it (or the slow-answer fallback). */
  isAnswerUnconfirmed(contactId: string): boolean {
    return this.answerUnconfirmed() === contactId;
  }

  private readonly answeredElsewhereSubject = new Subject<string>();
  /**
   * Contact id of a ringing copy this tab gave up because the call was answered in another tab,
   * browser or device (FE-226). Nothing was sent to the server about it.
   */
  readonly answeredElsewhere$ = this.answeredElsewhereSubject.asObservable();

  /** Contact whose answer the server has not settled yet: its Twilio leg is not accepted. */
  private readonly answerUnconfirmed = signal<string | null>(null);
  private answerHoldTimeout: ReturnType<typeof setTimeout> | null = null;
  /** Last leg this tab accepted: it can only be dropped with disconnect(). */
  private acceptedLeg: TwilioCall | null = null;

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

  /** Contact the server has already transferred away; nothing may bring its call back. */
  private handedOverContactId: string | null = null;

  /** Consultation legs this agent has dropped: their hang-up events are not about the customer. */
  private readonly droppedLegs = new Set<string>();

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
    this.legCancelledFor = null;
    call.on('cancel', () => {
      if (this.activeCall !== call) return;
      this.activeCall = null;
      this.onLegCancelled();
    });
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
          // Not reject(): it may end the leg for every device of the agent, and this tab does not
          // know whether another one is answering it.
          if (this.activeCall === call) this.ignoreIncomingCall();
        } else if (currentSession.state === 'ACTIVE') {
          if (this.activeCall === call && this.answerUnconfirmed() !== currentSession.contactId) {
            this.acceptIncomingCall();
          }
        }
        // state RINGING: wait for answerCall() to call acceptIncomingCall()
      }, 1500);
      return;
    }

    if (session.state === 'ACTIVE' && this.answerUnconfirmed() !== session.contactId) {
      // Agent clicked "Odbierz" before Twilio call arrived — accept immediately
      console.log(
        '[SoftphoneService] Auto-accepting Twilio incoming call for contact:',
        session.contactId,
      );
      this.acceptIncomingCall();
    }
    // RINGING or answer unconfirmed: keep the leg, answerCall() accepts it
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
    this.acceptedLeg = this.activeCall;
    this.audioContact = this.session()?.contactId ?? null;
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

  /** Silences the stored leg in this tab only. */
  private ignoreIncomingCall(): void {
    try {
      this.activeCall?.ignore();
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

  isDroppedConsultLeg(callId: string | null | undefined): boolean {
    return !!callId && this.droppedLegs.has(callId);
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
    this.handedOverContactId = null;
    this.forgetConsultation();
    this.unknownBridge = null;
    this.pending.set({});
    this.answerUnconfirmed.set(null);
    this.answerNotConfirmed = null;
    this.answerRequestOpen = null;
    this.answerSeenByServer = null;
    this.legCancelledFor = null;
    this.toldToAnswerAgain = null;
    this.audioContact = null;
    this.claimedElsewhere = null;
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

  private readonly answerRefusedSubject = new Subject<{
    contactId: string;
    status: number;
    code: string | null;
  }>();
  /**
   * Contact id whose answer the backend refused (4xx), with the HTTP status and error code: 404
   * means the call is gone (customer hung up first), anything else that it is not this agent's.
   */
  readonly answerRefused$ = this.answerRefusedSubject.asObservable();

  private readonly answerFailedSubject = new Subject<string>();
  /**
   * Contact id whose answer the server did not confirm (network error, timeout, 5xx) and which is
   * ringing again. The message goes out on `actionFailed$`.
   */
  readonly answerFailed$ = this.answerFailedSubject.asObservable();

  private readonly answerLostSubject = new Subject<string>();
  /**
   * Contact id of a card given up after an unconfirmed answer, because Twilio cancelled this tab's
   * leg: the call was taken elsewhere, or is gone.
   */
  readonly answerLost$ = this.answerLostSubject.asObservable();

  /** Contact whose answer was not confirmed and whose audio is not connected here. */
  private answerNotConfirmed: string | null = null;
  /** Contact whose Twilio leg was cancelled since the card last rang or was answered. */
  private legCancelledFor: string | null = null;
  /** Contact already told to press "Answer" again: repeated events stay silent. */
  private toldToAnswerAgain: string | null = null;
  /** Contact whose answer is not settled (request or session check); outlives the leg fallback. */
  private answerRequestOpen: string | null = null;
  /** Contact for which CALL_ANSWERED_BY_AGENT arrived while that request was open. */
  private answerSeenByServer: string | null = null;
  /** Contact whose open answer the server has already attributed to this tab. */
  private answerProven: string | null = null;
  /** Contact given up to another tab's answer: a late response of this tab's request is void. */
  private answerGivenAway: string | null = null;
  /**
   * Contact whose leg this tab has accepted (connecting, open or over). It outranks another attempt
   * id for good; only Twilio cancelling the leg takes that back.
   */
  private audioContact: string | null = null;
  /** Contact kept for its audio although the server names another attempt: a cancel settles it. */
  private claimedElsewhere: string | null = null;
  /** One answer attempt id per call for this tab (in memory only), reused by every retry. */
  private readonly answerAttemptIds = new Map<string, string>();

  answerCall(): void {
    const s = this.session();
    if (!s || s.state !== 'RINGING' || this.isPending('reject')) return;
    // Optimistically update UI state; the Twilio leg waits for the server
    const now = new Date();
    this.session.set({ ...s, state: 'ACTIVE', startedAt: now });
    this.startDurationTimer();

    // Accepted only once the server takes the answer: another tab may be rejecting the call, and
    // accepting first would take the leg away from it (FE-226).
    this.answerUnconfirmed.set(s.contactId);
    this.answerNotConfirmed = null;
    this.answerSeenByServer = null;
    this.answerProven = null;
    this.answerGivenAway = null;
    this.legCancelledFor = null;
    this.toldToAnswerAgain = null;
    this.answerRequestOpen = s.contactId;
    if (!this.answerAttemptIds.has(s.contactId)) {
      this.answerAttemptIds.set(s.contactId, crypto.randomUUID());
    }
    this.clearAnswerHold();
    this.answerHoldTimeout = setTimeout(() => {
      // Already reported as answered, maybe by another tab: only a response may take the leg.
      if (this.answerSeenByServer !== s.contactId) this.acceptAnsweredLeg(s.contactId);
    }, ANSWER_LEG_HOLD_MS);

    const generation = this.initGeneration;
    this.answerCallHttp(s.contactId)
      .pipe(timeout(CALL_ACTION_TIMEOUT_MS))
      .subscribe({
        next: (body) => {
          if (this.answerGivenAway === s.contactId) return;
          this.closeAnswerRequest(s.contactId);
          // A 200 may only repeat another tab's answer. Audio accepted here outranks it (dropping
          // the card could cut the customer off), so that answer is still settled.
          if (
            this.answerOwner(s.contactId, body?.answeredByAttemptId) === 'elsewhere' &&
            this.session()?.state !== 'ENDED'
          ) {
            this.giveUpToOtherTab(s.contactId);
            if (this.audioContact !== s.contactId) return;
          }
          this.settleAnswer(s.contactId);
        },
        error: (err: unknown) => {
          if (generation !== this.initGeneration || this.answerGivenAway === s.contactId) return;
          // From here only a response or a new click may take the leg. A late failure must not
          // stop the hold of a newer call.
          if (this.answerUnconfirmed() === s.contactId) this.clearAnswerHold();
          const error = asHttpError(err);
          if (error.status >= 400 && error.status < 500) {
            this.closeAnswerRequest(s.contactId);
            this.rollbackRefusedAnswer(s.contactId, error);
          } else this.verifyAnswer(s.contactId, error);
        },
      });
  }

  private closeAnswerRequest(contactId: string): void {
    if (this.answerRequestOpen === contactId) this.answerRequestOpen = null;
  }

  /** The server has the answer: the contact is this agent's. */
  private settleAnswer(contactId: string): void {
    // Cancelled while the request was open: never ACTIVE without audio. A call that has ended
    // meanwhile keeps its card for the disposition.
    if (this.isLiveCall(contactId) && this.isLegCancelled(contactId)) {
      this.giveUpAnswer(contactId);
      return;
    }
    this.acceptAnsweredLeg(contactId);
    this.answeredSubject.next(contactId);
  }

  /** The response may have been lost after the server registered the answer, so it is asked. */
  private verifyAnswer(contactId: string, error: HttpErrorResponse): void {
    const generation = this.initGeneration;
    const check$: Observable<AnswerCheck> =
      this.answerProven === contactId || this.answerSeenByServer === contactId
        ? of('answered')
        : this.http
            .get<{
              answeredByAgent?: boolean;
              answeredByAttemptId?: string | null;
            } | null>(
              `${environment.apiUrl}/telephony/calls/${encodeURIComponent(contactId)}/session`,
              { context: new HttpContext().set(SKIP_ERROR_TOAST, true) },
            )
            .pipe(
              timeout(ANSWER_CHECK_TIMEOUT_MS),
              map((body): AnswerCheck => {
                const owner = this.answerOwner(contactId, body?.answeredByAttemptId);
                if (owner !== 'unknown') return owner;
                return body?.answeredByAgent ? 'answered' : 'unanswered';
              }),
              catchError((err: unknown) => of(toAnswerCheck(asHttpError(err)))),
            );
    check$.subscribe((check) => {
      // An event arriving during the check still counts, so the request closes only now.
      const seen = this.answerSeenByServer === contactId;
      this.closeAnswerRequest(contactId);
      if (generation !== this.initGeneration || !this.isLiveCall(contactId)) return;
      let result = check;
      if (this.answerProven === contactId) result = 'mine';
      else if (seen && check !== 'mine' && check !== 'elsewhere') result = 'answered';
      this.resolveUnconfirmedAnswer(contactId, result, error);
    });
  }

  /**
   * An unconfirmed answer is this tab's own if the server names its attempt id or the audio is
   * connected here. Another id, or a cancelled leg, shows that it was not. In between (no id), the
   * card rings again: nothing can be hung up from a ringing card, and answering again is safe for
   * the same agent.
   */
  private resolveUnconfirmedAnswer(
    contactId: string,
    check: AnswerCheck,
    error: HttpErrorResponse,
  ): void {
    const s = this.session();
    if (!s) return;
    if (check === 'elsewhere') {
      this.giveUpToOtherTab(contactId);
      if (this.audioContact === contactId) this.settleAnswer(contactId);
      return;
    }
    if (this.isAudioConnected()) {
      if (check === 'mine' || check === 'answered') {
        this.settleAnswer(contactId);
      } else this.keepUnconfirmed('answerUnchecked', error);
      return;
    }
    if (check === 'mine') {
      this.settleAnswer(contactId);
      return;
    }
    // A hang-up already on its way decides the card.
    if (this.isPending('hangup')) {
      this.keepUnconfirmed('answerNeutral', error);
    } else if (check === 'gone' || check === 'forbidden') {
      if (!this.dropOffer(contactId)) return;
      this.answerRefusedSubject.next(
        check === 'gone'
          ? { contactId, status: 404, code: null }
          : { contactId, status: 403, code: 'OFFER_GONE' },
      );
    } else if (this.isLegCancelled(contactId)) {
      this.giveUpAnswer(contactId);
    } else if (s.state !== 'ACTIVE' || (this.activeCall && this.activeCall === this.acceptedLeg)) {
      // Acted on, or accepted and still connecting: it cannot ring again.
      this.answerNotConfirmed = contactId;
      this.keepUnconfirmed('answerNeutral', error);
    } else {
      this.stopDurationTimer();
      this.answerUnconfirmed.set(null);
      this.answerNotConfirmed = contactId;
      // A leg that ended without a cancel no longer protects a ringing card from another id.
      this.audioContact = null;
      this.claimedElsewhere = null;
      this.session.set({ ...s, state: 'RINGING', startedAt: null, duration: 0, isMuted: false });
      this.answerFailedSubject.next(contactId);
      if (check === 'answered') this.toldToAnswerAgain = contactId;
      this.reportFailure(check === 'answered' ? 'answerAgain' : 'answer', error);
    }
  }

  private answerOwner(contactId: string, attemptId: string | null | undefined): AnswerOwner {
    if (!attemptId) return 'unknown';
    return attemptId === this.answerAttemptIds.get(contactId) ? 'mine' : 'elsewhere';
  }

  /**
   * The server names another attempt: drop this copy without /hangup and without taking its audio.
   * Only a ringing card or one this tab tried to answer. A leg accepted here, even one still
   * connecting, is left to Twilio: it cancels the leg if the call really is elsewhere.
   */
  private giveUpToOtherTab(contactId: string): void {
    const s = this.session();
    if (!s || s.contactId !== contactId || s.state === 'ENDED') return;
    if (this.audioContact === contactId) {
      this.claimedElsewhere = contactId;
      return;
    }
    if (s.state !== 'RINGING' && !this.answerAttemptIds.has(contactId)) return;
    if (!this.dropOffer(contactId)) return;
    this.answerGivenAway = contactId;
    this.closeAnswerRequest(contactId);
    this.answeredElsewhereSubject.next(contactId);
  }

  /** The server names this tab's attempt, outside of the response to it. */
  private onOwnAnswerProven(contactId: string): void {
    if (this.answerRequestOpen === contactId) {
      this.answerProven = contactId;
      if (!this.isLegCancelled(contactId)) this.acceptAnsweredLeg(contactId);
      return;
    }
    const s = this.session();
    if (!s || this.answerNotConfirmed !== contactId) return;
    if (s.state === 'RINGING') {
      // A reject on its way decides the card.
      if (this.isPending('reject')) return;
      if (this.isLegCancelled(contactId)) {
        this.giveUpAnswer(contactId);
        return;
      }
      this.session.set({ ...s, state: 'ACTIVE', startedAt: new Date() });
      this.startDurationTimer();
      this.answerUnconfirmed.set(contactId);
    }
    this.answerNotConfirmed = null;
    this.settleAnswer(contactId);
  }

  private isLegCancelled(contactId: string): boolean {
    return this.legCancelledFor === contactId && !this.activeCall;
  }

  private giveUpAnswer(contactId: string): void {
    if (this.dropOffer(contactId)) this.answerLostSubject.next(contactId);
  }

  /** Twilio cancelled this tab's leg. After an unconfirmed answer the call is not this tab's. */
  private onLegCancelled(): void {
    const s = this.session();
    if (!s || s.state === 'ENDED') return;
    this.legCancelledFor = s.contactId;
    if (this.audioContact === s.contactId) this.audioContact = null;
    if (this.claimedElsewhere === s.contactId) {
      this.claimedElsewhere = null;
      this.giveUpToOtherTab(s.contactId);
      return;
    }
    if (this.answerNotConfirmed === s.contactId) this.giveUpAnswer(s.contactId);
  }

  /**
   * The server reports this agent's answer for a ringing card. A tab that tried to answer keeps it
   * while its leg can still be taken; any other copy is stale (FE-226).
   */
  private onAnsweredByServer(contactId: string, repeat: boolean): void {
    if (!this.isRinging(contactId)) return;
    if (this.answerNotConfirmed !== contactId || this.isLegCancelled(contactId)) {
      this.dropStaleCopy(contactId);
    } else if (repeat || this.toldToAnswerAgain !== contactId) {
      this.toldToAnswerAgain = contactId;
      this.reportFailure('answerAgain', new HttpErrorResponse({ status: 0 }));
    }
  }

  /** The card stays, but the answer counts as not confirmed: no `answered$`. */
  private keepUnconfirmed(action: CallAction, error: HttpErrorResponse): void {
    this.answerUnconfirmed.set(null);
    this.clearAnswerHold();
    this.reportFailure(action, error);
  }

  private isAudioConnected(): boolean {
    const call = this.activeCall;
    if (!call || call !== this.acceptedLeg) return false;
    const status = call.status();
    return status === 'open' || status === 'reconnecting';
  }

  /** A leg that has not arrived yet is accepted by handleIncomingCall() when it does. */
  private acceptAnsweredLeg(contactId: string): void {
    if (this.answerUnconfirmed() !== contactId) return;
    this.answerUnconfirmed.set(null);
    this.clearAnswerHold();
    if (this.isLiveCall(contactId) && this.activeCall) this.acceptIncomingCall();
  }

  private clearAnswerHold(): void {
    if (this.answerHoldTimeout !== null) clearTimeout(this.answerHoldTimeout);
    this.answerHoldTimeout = null;
  }

  /**
   * The backend refused the answer (403/409/404): the call is not offered to this agent, so the
   * optimistic ACTIVE state must not stay on screen as a live call that does not exist.
   */
  private rollbackRefusedAnswer(contactId: string, error: HttpErrorResponse): void {
    if (!this.dropOffer(contactId)) return;
    const code = problemErrorCode(error);
    this.answerRefusedSubject.next({ contactId, status: error.status, code });
  }

  /**
   * Forgets a call that was never connected to this agent: no /hangup, no ENDED state (which would
   * start ACW). Returns false when the session is not this contact's (idempotent).
   */
  dropOffer(contactId: string): boolean {
    if (this.session()?.contactId !== contactId) return false;
    this.clearTimers();
    this.forgetConsultation();
    this.answerUnconfirmed.set(null);
    this.pending.set({});
    this.callbackModalOpen.set(false);
    this.session.set(null);
    // Already accepted (a refusal after the fallback): the agent must not stay on a hidden line.
    // Otherwise ignore(), not reject(): reject would end the leg for every device of the agent.
    if (this.activeCall && this.activeCall === this.acceptedLeg) {
      try {
        this.activeCall.disconnect();
      } catch {
        // the leg may already be gone
      }
      this.activeCall = null;
    } else this.ignoreIncomingCall();
    return true;
  }

  /**
   * Ends the call only once the server confirms it: showing ENDED earlier would start ACW while
   * the customer may still be on the line. 404 means the call is already gone.
   */
  hangupCall(): void {
    const s = this.session();
    if (!s || s.state === 'ENDED' || s.state === 'RINGING') {
      this.clearTimers();
      this.session.set(null);
      return;
    }
    if (this.isPending('hangup') || this.isHangupBlocked()) return;
    const ended = () => {
      if (this.isLiveCall(s.contactId)) this.endCall();
    };
    this.runAction('hangup', s.contactId, this.hangupCallHttp(s.contactId), ended, (error) => {
      if (error.status === 404) ended();
      else if (isOfferLost(error)) this.loseOffer(s.contactId);
      else if (!this.isLiveCall(s.contactId)) return;
      else if (error.status === 409 && problemErrorCode(error) === 'CALL_NOT_CONNECTED') {
        this.reportFailure('hangupNotConnected', error);
      } else if (error.status === 502 && this.reopenUnknownBridge(s.contactId)) {
        this.reportFailure('bridgeRetryNeeded', error);
      } else this.reportFailure('hangup', error);
    });
  }

  /**
   * A refused hang-up after a bridge with an unknown outcome: only retrying the bridge settles it,
   * so bring back the consultation view with that leg.
   */
  private reopenUnknownBridge(contactId: string): boolean {
    const current = this.session();
    const bridge = this.unknownBridge;
    if (bridge?.contactId !== contactId) return false;
    if (current?.state !== 'ACTIVE' && current?.state !== 'ON_HOLD') return false;
    this.stopDurationTimer();
    this.droppedLegs.delete(bridge.leg);
    this.secondLegCallId = bridge.leg;
    this.unconfirmedBridge.set(contactId);
    this.session.set({
      ...current,
      state: 'TRANSFERRING',
      holdStartedAt: null,
      transferTarget: bridge.label,
    });
    return true;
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
    this.clearAnswerHold();
    this.forgetConsultation();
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
    this.forgetConsultation();
    this.consultCancelled$.next();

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
    this.forgetConsultation();
    this.consultCancelled$.next();
    this.session.set({ ...s, state: 'ACTIVE', transferTarget: null });
    this.startDurationTimer();
  }

  /**
   * Asks the server to reject the ringing call. The server refuses when the call is already
   * answered elsewhere, so a stale copy can never drop the customer (FE-226). The session stays
   * RINGING until the server has spoken: a failed request can be retried, a Twilio leg arriving
   * meanwhile is kept, and closing the browser tab still asks for confirmation.
   */
  rejectCall(): void {
    const s = this.session();
    if (!s || s.state !== 'RINGING' || this.isPending('reject')) return;
    const generation = this.initGeneration;
    const rejected = () => {
      if (generation !== this.initGeneration) return;
      // CALL_HANGUP may have cleared the session already; a newer call must be left alone.
      if (this.session() !== null) {
        if (!this.isRinging(s.contactId)) return;
        this.clearTimers();
        this.session.set(null);
        this.rejectIncomingCall();
      }
      this.callRejectedSubject.next(s.contactId);
    };
    this.runAction('reject', s.contactId, this.rejectCallHttp(s.contactId), rejected, (error) => {
      if (generation !== this.initGeneration) return;
      const code = problemErrorCode(error);
      // 404: the caller is already gone, which is what rejecting was after.
      if (error.status === 404) rejected();
      else if (isOfferLost(error)) this.loseOffer(s.contactId);
      else if (error.status === 409 && code === 'ALREADY_ANSWERED') {
        this.onAnsweredByServer(s.contactId, true);
      } else if (this.isRinging(s.contactId)) {
        // Not answered yet: another tab is trying, so the card stays.
        const answering = error.status === 409 && code === 'ANSWER_IN_PROGRESS';
        this.reportFailure(answering ? 'rejectWhileAnswering' : 'reject', error);
      }
    });
  }

  /**
   * CALL_ANSWERED_BY_AGENT reaches every tab of the agent. The attempt id says whose answer it was.
   * Without one: the tab that answered is no longer RINGING, and a tab still ringing for exactly
   * this call gives its copy up.
   */
  answeredByAgent(event: CallAnsweredByAgentPayload): void {
    const s = this.session();
    if (!s) return;
    if (s.contactId !== event.callId && s.contactId !== event.contactId) return;
    const owner = this.answerOwner(s.contactId, event.answeredByAttemptId);
    if (owner === 'mine') this.onOwnAnswerProven(s.contactId);
    else if (owner === 'elsewhere') this.giveUpToOtherTab(s.contactId);
    else if (this.answerRequestOpen === s.contactId) this.answerSeenByServer = s.contactId;
    else this.onAnsweredByServer(s.contactId, false);
  }

  private loseOffer(contactId: string): void {
    if (this.dropOffer(contactId)) this.offerLostSubject.next(contactId);
  }

  private isRinging(contactId: string): boolean {
    const s = this.session();
    return s?.state === 'RINGING' && s.contactId === contactId;
  }

  /** Lets go of the ringing copy without telling the server: the call is live somewhere else. */
  private dropStaleCopy(contactId: string): void {
    if (!this.isRinging(contactId)) return;
    this.clearTimers();
    this.session.set(null);
    // Not reject(): that would end the leg of the tab that answered.
    this.ignoreIncomingCall();
    // After an unconfirmed answer from this tab it may have been that one, so the wording differs.
    if (this.answerNotConfirmed === contactId) this.answerLostSubject.next(contactId);
    else this.answeredElsewhereSubject.next(contactId);
  }

  toggleMute(): void {
    const s = this.session();
    if (!s || (s.state !== 'ACTIVE' && s.state !== 'ON_HOLD') || this.isPending('mute')) return;
    const newMuted = !s.isMuted;
    this.session.set({ ...s, isMuted: newMuted });
    this.runAction(
      'mute',
      s.contactId,
      this.muteCallHttp(s.contactId, newMuted),
      undefined,
      (error) => {
        const cur = this.session();
        if (!cur || !this.isLiveCall(s.contactId)) return;
        // The server did not confirm the change: show the previous mute state again.
        this.session.set({ ...cur, isMuted: !newMuted });
        this.reportFailure(newMuted ? 'mute' : 'unmute', error);
      },
    );
  }

  toggleHold(): void {
    const s = this.session();
    if (!s || this.isPending('hold')) return;
    if (s.state === 'ACTIVE') {
      this.stopDurationTimer();
      this.session.set({ ...s, state: 'ON_HOLD', holdStartedAt: new Date() });
      this.runAction(
        'hold',
        s.contactId,
        this.holdCallHttp(s.contactId, true),
        undefined,
        (error) => {
          const cur = this.session();
          if (!cur || !this.isLiveCall(s.contactId)) return;
          if (cur.state === 'ON_HOLD') {
            this.session.set({ ...cur, state: 'ACTIVE', holdStartedAt: null });
            this.startDurationTimer();
          }
          this.reportFailure('hold', error);
        },
      );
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
      this.runAction(
        'hold',
        s.contactId,
        this.holdCallHttp(s.contactId, false),
        undefined,
        (error) => {
          const cur = this.session();
          if (!cur || !this.isLiveCall(s.contactId)) return;
          if (cur.state === 'ACTIVE') {
            // Still on hold on the server: put the hold clock back where it was.
            this.stopDurationTimer();
            this.session.set({
              ...cur,
              state: 'ON_HOLD',
              holdStartedAt: s.holdStartedAt,
              holdDuration: s.holdDuration,
            });
          }
          this.reportFailure('resume', error);
        },
      );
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
    if (!s || s.state !== 'TRANSFERRING' || this.isPending('bridge') || this.isPending('cancel')) {
      onSettled?.();
      return;
    }
    if (!this.secondLegCallId) {
      console.warn('[SoftphoneService] completeAttendedTransfer: brak secondLegCallId, anulowanie');
      onSettled?.();
      return;
    }
    const leg = this.secondLegCallId;
    this.runAction(
      'bridge',
      s.contactId,
      this.bridgeCallHttp(s.contactId, leg),
      () => {
        onSettled?.();
        if (!this.isLiveCall(s.contactId)) return;
        this.endCall();
      },
      (error) => {
        onSettled?.();
        if (!this.isLiveCall(s.contactId)) return;
        if (error.status === 0 || error.status >= 500) {
          this.unknownBridge = { contactId: s.contactId, leg, label: s.transferTarget };
          if (this.session()?.state === 'TRANSFERRING') this.unconfirmedBridge.set(s.contactId);
        }
        this.reportBridgeFailure(s.contactId, error);
      },
    );
  }

  /**
   * After a lost response a 409 does not mean "not transferred": the first request may still be
   * running on the server.
   */
  private reportBridgeFailure(contactId: string, error: HttpErrorResponse): void {
    const stillUnknown = error.status === 409 && this.unconfirmedBridge() === contactId;
    this.reportFailure(stillUnknown ? 'bridgeUnconfirmed' : 'bridge', error);
  }

  /**
   * CALL_CONSULT_TRANSFERRED: the server has handed the customer over. It may arrive before, after
   * or instead of the bridge response; whichever comes first ends the call, the other is ignored.
   * The event reaches every tab of the agent, so only the tab that ran this consultation acts.
   */
  confirmHandover(event: CallConsultTransferredPayload): void {
    const s = this.session();
    if (!s || s.state === 'ENDED' || s.state === 'RINGING') return;
    if (s.contactId !== event.contactId && s.contactId !== event.callId) return;
    // A cancel or a server-side cancellation may already have moved the leg to the dropped ones.
    const leg = event.secondLegCallId;
    if (leg !== this.secondLegCallId && !this.droppedLegs.has(leg)) return;
    const wasUncertain = this.unconfirmedBridge() === s.contactId || this.isPending('cancel');
    this.completeHandover(s.contactId, wasUncertain);
  }

  /**
   * Cancels a transfer. With a consultation leg on record the call leaves TRANSFERRING only once
   * that leg is down; without one (request still in flight) it goes back at once and a leg that
   * arrives later is dropped by `attendedTransfer`.
   */
  cancelTransfer(onCancelled?: () => void): void {
    const s = this.session();
    if (!s || s.state !== 'TRANSFERRING') return;
    // Too late, or a bridge / cancel is already on its way.
    if (this.handedOverContactId === s.contactId) return;
    if (this.isPending('bridge') || this.isPending('cancel')) return;

    const leg = this.secondLegCallId;
    if (!leg) {
      this.returnToActive();
      onCancelled?.();
      return;
    }
    const bridgeMayBeDone = this.unconfirmedBridge() === s.contactId;
    // Before the request: CALL_CONSULT_CANCELLED may clear `secondLegCallId` while it is in
    // flight, and the leg's own CALL_HANGUP must still not end the customer's call.
    this.droppedLegs.add(leg);
    const dropped = () => {
      if (!this.isLiveCall(s.contactId)) return;
      if (this.unknownBridge?.leg === leg) this.unknownBridge = null;
      // CALL_CONSULT_CANCELLED may have restored the call already.
      if (this.session()?.state === 'TRANSFERRING') {
        this.secondLegCallId = null;
        this.returnToActive();
      }
      onCancelled?.();
    };
    this.runAction('cancel', s.contactId, this.hangupCallHttp(leg), dropped, (error) => {
      // The leg is no longer this agent's to drop: the lost bridge has probably handed it over.
      // (404 only means the leg has ended, so it stays a plain cancel.)
      if (bridgeMayBeDone && error.status === 403 && !isIncompleteAuthError(error)) {
        if (this.isLiveCall(s.contactId) && this.secondLegCallId === leg) {
          this.verifyHandover(s.contactId, leg);
        }
      } else if (error.status === 404) dropped();
      // A leg the server has meanwhile ended (secondLegCallId cleared) needs no warning.
      else if (this.isLiveCall(s.contactId) && this.secondLegCallId === leg) {
        // With the bridge outcome unknown, "cancel again" is the wrong advice for these two:
        // 502 = the customer may be with the other party, 409 = the bridge is still running.
        let action: CallAction = 'consultCancel';
        if (bridgeMayBeDone && error.status === 502) action = 'bridgeRetryNeeded';
        else if (bridgeMayBeDone && error.status === 409) action = 'bridgeUnconfirmed';
        this.reportFailure(action, error);
      }
    });
  }

  /**
   * The CALL_CONSULT_TRANSFERRED event was missed (WebSocket down): ask again instead of guessing.
   * A bridge that already succeeded answers 204.
   */
  private verifyHandover(contactId: string, leg: string): void {
    this.runAction(
      'bridge',
      contactId,
      this.bridgeCallHttp(contactId, leg),
      () => {
        if (this.isLiveCall(contactId)) this.completeHandover(contactId, true);
      },
      (error) => {
        if (!this.isLiveCall(contactId)) return;
        // 409 is no answer: the first bridge request may still be running.
        if (error.status !== 403 || isIncompleteAuthError(error)) {
          this.reportBridgeFailure(contactId, error);
          return;
        }
        // Neither the leg nor the bridge is this agent's any more: nothing left to retry. Ending
        // locally sends nothing, so it cannot drop the customer.
        this.handedOverContactId = contactId;
        this.endCall();
        this.reportFailure('bridgeHandedOver', error);
      },
    );
  }

  private completeHandover(contactId: string, announce: boolean): void {
    this.handedOverContactId = contactId;
    this.endCall();
    if (announce) this.handoverConfirmedSubject.next();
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
    const generation = this.initGeneration;
    this.unconfirmedBridge.set(null);
    this.stopDurationTimer();
    this.session.set({ ...s, state: 'TRANSFERRING', transferTarget: label });
    this.transferHttp(callId, 'BLIND', target).subscribe({
      next: () => {
        this.settleTransfer(attempt, onSettled);
        // Only the contact matters here: the server has moved the customer, even if this attempt
        // was cancelled or followed by another one in the meantime.
        if (generation === this.initGeneration) this.handOver(s.contactId, label);
      },
      error: (error: HttpErrorResponse) => {
        this.failTransfer(attempt, s.contactId, target.targetType, error);
        this.settleTransfer(attempt, onSettled);
      },
    });
  }

  /** The customer is with the target: show the transfer, then end the call. */
  private handOver(contactId: string, label: string): void {
    const current = this.session();
    if (!current || !this.isLiveCall(contactId)) return;
    this.handedOverContactId = contactId;
    this.stopDurationTimer();
    if (this.secondLegCallId) {
      this.dropLateLeg(this.secondLegCallId, contactId, this.transferAttempt, label);
      this.secondLegCallId = null;
    }
    this.session.set({ ...current, state: 'TRANSFERRING', transferTarget: label });
    if (this.transferTimeout !== null) clearTimeout(this.transferTimeout);
    this.transferTimeout = setTimeout(() => {
      if (this.isLiveCall(contactId)) this.endCall();
    }, 1500);
  }

  private attendedTransfer(
    s: CallSession,
    callId: string,
    target: TransferTarget,
    label: string,
    onSettled?: () => void,
  ): void {
    const attempt = ++this.transferAttempt;
    const generation = this.initGeneration;
    this.unconfirmedBridge.set(null);
    this.stopDurationTimer();
    this.session.set({ ...s, state: 'TRANSFERRING', transferTarget: label });
    this.transferHttp(callId, 'ATTENDED', target).subscribe({
      next: (resp) => {
        const leg = resp?.secondLegCallId;
        if (leg && generation === this.initGeneration) {
          const wanted =
            this.isCurrentTransfer(attempt, s.contactId) &&
            this.session()?.state === 'TRANSFERRING' &&
            this.handedOverContactId !== s.contactId;
          // Cancelled, superseded or ended while in flight: the leg must not keep ringing.
          if (wanted) {
            this.secondLegCallId = leg;
            this.unknownBridge = null;
          } else this.dropLateLeg(leg, s.contactId, attempt, label);
        }
        this.settleTransfer(attempt, onSettled);
      },
      error: (error: HttpErrorResponse) => {
        this.failTransfer(attempt, s.contactId, target.targetType, error);
        this.settleTransfer(attempt, onSettled);
      },
    });
  }

  private dropLateLeg(leg: string, contactId: string, attempt: number, label: string): void {
    this.droppedLegs.add(leg);
    const generation = this.initGeneration;
    this.hangupCallHttp(leg).subscribe({
      error: (error: HttpErrorResponse) => {
        if (error.status === 404 || generation !== this.initGeneration) return;
        const current = this.session();
        const canRetry =
          current?.state === 'ACTIVE' &&
          current.contactId === contactId &&
          attempt === this.transferAttempt;
        if (canRetry) {
          // Back to the consultation view, where "Anuluj" can try again.
          this.droppedLegs.delete(leg);
          this.secondLegCallId = leg;
          this.stopDurationTimer();
          this.session.set({ ...current, state: 'TRANSFERRING', transferTarget: label });
        }
        this.reportFailure(canRetry ? 'consultCancel' : 'consultLeft', error);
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

  private bridgeCallHttp(callId: string, secondCallId: string): Observable<void> {
    return this.http.post<void>(
      `${environment.apiUrl}/telephony/calls/${encodeURIComponent(callId)}/bridge/${encodeURIComponent(secondCallId)}`,
      {},
      { context: new HttpContext().set(SKIP_ERROR_TOAST, true) },
    );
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
    if (this.handedOverContactId === contactId) return;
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
  answerCallHttp(callId: string): Observable<{ answeredByAttemptId?: string | null } | null> {
    const attemptId = this.answerAttemptIds.get(callId);
    return this.http.post<{ answeredByAttemptId?: string | null } | null>(
      `${environment.apiUrl}/telephony/calls/${encodeURIComponent(callId)}/answer`,
      null,
      {
        headers: attemptId ? { [ANSWER_ATTEMPT_HEADER]: attemptId } : undefined,
        context: new HttpContext()
          .set(SILENT_ERROR_CODES, OFFER_LOST_CODES)
          .set(SKIP_UNCONFIRMED_TOAST, true),
      },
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

  /** Reject a ringing call; refused with 409 ALREADY_ANSWERED once someone has answered it. */
  rejectCallHttp(callId: string): Observable<void> {
    return this.http.post<void>(
      `${environment.apiUrl}/telephony/calls/${encodeURIComponent(callId)}/reject`,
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
          this.http
            .get<VoiceTokenResponse>(`${environment.apiUrl}/telephony/voice-token`, {
              context: new HttpContext().set(SKIP_ERROR_TOAST, true),
            })
            .pipe(
              timeout(CALL_ACTION_TIMEOUT_MS),
              catchError((error: unknown) => throwError(() => asHttpError(error))),
              retry({
                count: TOKEN_REFRESH_RETRIES,
                delay: (error: HttpErrorResponse) =>
                  TOKEN_REFRESH_FINAL_STATUSES.includes(error.status)
                    ? throwError(() => error)
                    : timer(TOKEN_REFRESH_RETRY_MS),
              }),
              catchError((error: HttpErrorResponse) => {
                // The auth interceptor is already ending the session.
                if (error.status === 401) return of(null);
                console.warn('[SoftphoneService] Token refresh failed, status:', error.status);
                // Shown by the telephony banner; the schedule keeps running.
                this.twilioDeviceError.set('agent.softphone.errors.tokenRefresh');
                this.actionFailedSubject.next({ action: 'tokenRefresh', error });
                return of(null);
              }),
            ),
        ),
      )
      .subscribe((response) => {
        if (response && this.twilioDevice) {
          this.twilioDevice.updateToken(response.token);
          if (this.twilioDeviceError() === 'agent.softphone.errors.tokenRefresh') {
            this.twilioDeviceError.set(null);
          }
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
    this.answerAttemptIds.clear();
    this.answerProven = null;
    this.answerGivenAway = null;
    this.audioContact = null;
    this.claimedElsewhere = null;
    this.initGeneration++;
    this.initInFlight = null;
    this.twilioDeviceInitializing.set(false);
    this.destroyTwilioDevice();
    this.clearTimers();
    this.session.set(null);
    this.twilioDeviceError.set(null);
    this.secondLegCallId = null;
    this.unconfirmedBridge.set(null);
    this.handedOverContactId = null;
    this.answerUnconfirmed.set(null);
    this.answerRequestOpen = null;
    this.answerSeenByServer = null;
    this.answerNotConfirmed = null;
    this.legCancelledFor = null;
    this.toldToAnswerAgain = null;
    this.unknownBridge = null;
    this.droppedLegs.clear();
    this.pending.set({});
  }

  ngOnDestroy(): void {
    this.destroyTwilioDevice();
    this.clearTimers();
  }

  // ── Internal helpers ───────────────────────────────────────────────────────

  /** True while the session still shows a running call of this contact. */
  private isLiveCall(contactId: string): boolean {
    const s = this.session();
    return s?.contactId === contactId && s.state !== 'ENDED';
  }

  private endCall(): void {
    const s = this.session();
    if (!s) return;
    this.clearTimers();
    this.forgetConsultation();
    this.session.set({ ...s, state: 'ENDED' });
    this.cleanupTimeout = setTimeout(() => {
      this.session.set(null);
      this.activeCall = null;
    }, 2000);
  }

  /**
   * Drops everything known about the consultation, so it cannot leak into the next state or call.
   * The leg is remembered as dropped: its late CALL_HANGUP must not end a call.
   */
  private forgetConsultation(): void {
    if (this.secondLegCallId) this.droppedLegs.add(this.secondLegCallId);
    this.secondLegCallId = null;
    this.unconfirmedBridge.set(null);
  }

  private returnToActive(): void {
    const s = this.session();
    if (!s) return;
    this.session.set({ ...s, state: 'ACTIVE', transferTarget: null });
    this.startDurationTimer();
  }

  private runAction(
    pending: PendingAction,
    contactId: string,
    request$: Observable<void>,
    onSuccess: (() => void) | undefined,
    onError: (error: HttpErrorResponse) => void,
  ): void {
    this.pending.update((p) => ({ ...p, [pending]: contactId }));
    // A late answer for an earlier call must not unlock the same action of the current one.
    const release = () =>
      this.pending.update((p) => (p[pending] === contactId ? { ...p, [pending]: undefined } : p));
    request$.pipe(timeout(CALL_ACTION_TIMEOUT_MS)).subscribe({
      next: () => {
        release();
        onSuccess?.();
      },
      error: (error: unknown) => {
        release();
        // A timeout is as unconfirmed as a lost connection.
        onError(asHttpError(error));
      },
    });
  }

  private reportFailure(action: CallAction, error: HttpErrorResponse): void {
    this.actionFailedSubject.next({ action, error });
  }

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
    this.clearAnswerHold();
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
