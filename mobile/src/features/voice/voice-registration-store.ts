import {
  HttpError,
  ProblemCode,
  RequestAbortedError,
  hasProblemCode,
  isTransientError,
  type HttpClient,
} from '@/services/api';
import {
  IncompleteSessionError,
  NoSessionError,
  SessionEndedError,
  type SignedOutNotice,
} from '@/services/auth';
import type { SessionState } from '@/services/auth/session-manager';
import {
  getVoiceEndpoint,
  issueMobileVoiceToken,
  registerDevice,
  setVoiceEndpoint,
  type InstallationIdSource,
} from '@/services/mobile-device';
import type { AppStateSource, NetworkSource } from '@/services/realtime';
import type { VoiceSession } from '@/services/voice';
import type {
  AgentStatus,
  MobileVoiceTokenResponse,
  RegisterMobileDeviceRequest,
  VoiceEndpoint,
  VoiceEndpointResponse,
  WsEvent,
} from '@/shared/models';

import { canTakeCalls, type CallPermissions, type CallPermissionsPort } from './call-permissions';

/** Why the phone is not (yet) ready for calls; each has its own text on the Status tab. */
export type VoiceProblem =
  /** 409 `PUSH_NOT_CONFIGURED` / `PUSH_*`: the organization's telephony has no push (admin). */
  | 'pushNotConfigured'
  /** 404 `TWILIO_APIKEY_MISSING`: the organization's Twilio account is not set up (admin). */
  | 'telephonyNotConfigured'
  /** 403 `MOBILE_APP_DISABLED`: the session signs out with its own message too. */
  | 'appDisabled'
  /** 403 `MOBILE_ROLE_NOT_ALLOWED`: the session signs out with its own message too. */
  | 'roleNotAllowed'
  /** 403 without a code: no access (e.g. not the AGENT role, BE-407). */
  | 'forbidden'
  /** No answer, 5xx (incl. 502 `PUSH_PROVISIONING_FAILED`), 429 or the SDK failed: retried. */
  | 'unavailable'
  /**
   * 403 `MOBILE_DEVICE_NOT_ACTIVE` / `MOBILE_DEVICE_SESSION_MISMATCH` again and again, also after
   * registering the device anew ({@link DEVICE_REFUSED_LIMIT} attempts; for the heartbeat too,
   * MOB-029): stopped (N1).
   */
  | 'deviceRefused'
  /** Anything else: the agent retries by hand. */
  | 'failed';

export type RegistrationPhase =
  /** Nobody signed in. */
  | 'idle'
  | 'registering'
  /** Device registered on the server and Voice registered with a valid token. */
  | 'registered'
  /** A transient failure; the next attempt is at `retryAt` (or on the next foreground). */
  | 'retrying'
  /** Stopped: needs the administrator or the agent (`problem`). No loop. */
  | 'blocked';

export type SwitchError =
  /** 409 `CALL_IN_PROGRESS`. */
  | 'callInProgress'
  /** 409 `NO_ACTIVE_DEVICE`: the device is registered again. */
  | 'noDevice'
  /** 503 + Retry-After: the agent is busy with another operation. */
  | 'busy'
  /** Microphone or notifications not granted: nothing was sent. */
  | 'permissions'
  | 'failed';

export interface VoiceSnapshot {
  registration: RegistrationPhase;
  problem: VoiceProblem | null;
  /** Epoch ms of the next automatic attempt while `retrying`. */
  retryAt: number | null;
  /** The effective channel from the server (GET is the source of truth), null until read. */
  endpoint: VoiceEndpoint | null;
  /** The channel being set (PUT in flight). */
  switching: VoiceEndpoint | null;
  switchError: SwitchError | null;
  /** Last known state of the call permissions, null until checked. */
  permissions: CallPermissions | null;
}

const IDLE: VoiceSnapshot = {
  registration: 'idle',
  problem: null,
  retryAt: null,
  endpoint: null,
  switching: null,
  switchError: null,
  permissions: null,
};

/** Attempts in a row refused with `NOT_ACTIVE` / `SESSION_MISMATCH` before the stop (N1). */
export const DEVICE_REFUSED_LIMIT = 5;

/**
 * The owner's condition for an automatic AVAILABLE (2026-12-26): this phone is the active voice
 * channel (`MOBILE` by the server), its Voice registration succeeded AND it can ring: microphone
 * and notifications granted (S2; without them the SDK skips the call). Permissions not yet read
 * count as not ready.
 */
export function isReadyForCalls(snapshot: VoiceSnapshot): boolean {
  return (
    snapshot.registration === 'registered' &&
    snapshot.endpoint === 'MOBILE' &&
    canTakeCalls(snapshot.permissions)
  );
}

/** The part of the agent status store the automatic AVAILABLE needs (`AgentStatusStore`). */
export interface StatusPort {
  getSnapshot(): { status: AgentStatus | null; loading: boolean; changing: AgentStatus | null };
  subscribe(listener: () => void): () => void;
  change(status: AgentStatus): Promise<void>;
  /** The agent chose OFFLINE by hand in this session (and nothing else by hand since). */
  manualOffline?(): boolean;
  /** Counts the status answers (reads, events, accepted changes): a fresh one after an entry. */
  readCount?(): number;
  /** Every status answer, also one that changed nothing. */
  subscribeReads?(listener: () => void): () => void;
}

export interface VoiceRegistrationOptions {
  /** The signed-in HTTP client (read at call time). */
  http: () => HttpClient;
  session: {
    getState(): SessionState;
    subscribe(listener: () => void): () => void;
    refreshSession(): Promise<string>;
    signOut(notice?: SignedOutNotice): Promise<void>;
    /**
     * The end-of-session work of the last session (its Voice unregister and device DELETE). The
     * first registration of a new session waits for it, bounded (S1).
     */
    settled?(): Promise<void>;
  };
  voiceSession: Pick<VoiceSession, 'register' | 'expiresAt'>;
  installationId: InstallationIdSource;
  device: () => RegisterMobileDeviceRequest;
  permissions: CallPermissionsPort;
  realtime: {
    onConnect(listener: () => void): () => void;
    onEvent(listener: (event: WsEvent) => void): () => void;
  };
  appState: AppStateSource;
  network?: NetworkSource;
  agentStatus: StatusPort;
  now?: () => number;
  setTimer?: (callback: () => void, ms: number) => unknown;
  clearTimer?: (handle: unknown) => void;
  random?: () => number;
  /** Waits between automatic attempts after a transient failure (then the last one repeats). */
  retryDelaysMs?: readonly number[];
  /** A new Voice token this long before the current one expires (TTL 3600 s). */
  renewBeforeMs?: number;
  /** The automatic AVAILABLE applies only this long after an entry (sign-in, foreground). */
  entryWindowMs?: number;
  /** The longest wait of a new session for the end of the last one (S1). */
  previousSessionWaitMs?: number;
  /** A return to the foreground this soon after an accepted device `PUT` sends none (F1). */
  foregroundPutDebounceMs?: number;
}

/** Thrown inside an attempt to stop it without a state change (session over, superseded). */
class Stop extends Error {}

/** A transient failure of `voice.register` (not an HTTP answer). */
class VoiceRegisterFailed extends Error {}

type Reason = 'start' | 'foreground' | 'retry' | 'renew' | 'manual' | 'noDevice';

/**
 * The phone's side of the voice channel (MOB-010, ADR-18, ADR-19, ADR-22):
 *
 * - After sign-in (and cold start) the device is registered (`PUT` device: binds it to this
 *   session, refreshes `last_seen_at`), a mobile Voice token is fetched and `voice.register` runs.
 *   The token is renewed before it expires; a return to the foreground registers the device
 *   again (presence, ADR-19) and renews a token close to its end. Returns coalesce (F1): no `PUT`
 *   while one is ahead or in flight, none within 30 s after an accepted one, and none for a
 *   return caused by our own permission dialogs.
 * - 403 `MOBILE_DEVICE_NOT_ACTIVE` / `MOBILE_DEVICE_SESSION_MISMATCH` of the token: the device is
 *   registered again in this session, once per attempt. 422: one refresh of the access token and
 *   a retry, then a local sign-out. `MOBILE_APP_DISABLED` / `MOBILE_ROLE_NOT_ALLOWED`: stopped
 *   (the session signs out with its message). `PUSH_*`, `TWILIO_APIKEY_MISSING`: stopped with an
 *   instruction. 502 and other transient failures: retried with backoff, without a new device
 *   registration.
 * - The channel comes from `GET /api/agent/me/voice-endpoint` after the registration, on every
 *   (re)connect of the live link, on return to the foreground and after `VOICE_ENDPOINT_CHANGED`
 *   (a hint only, BE-353). The device registration may reset a stale MOBILE to WEB, so the agent
 *   takes calls on the phone consciously ("Odbieraj na tym urządzeniu", `takeCalls`).
 * - Automatic AVAILABLE (owner decisions 2026-12-26): at the session start, on EVERY return to
 *   the foreground and after the agent took the calls on this phone (`takeCalls`, F2), when the
 *   phone is ready for calls ({@link isReadyForCalls}), only from OFFLINE and not after the agent
 *   chose OFFLINE by hand (an OFFLINE set by the server does not count).
 * - The presence heartbeat (MOB-029, `PresenceHeartbeat`) asks here whether the device is
 *   registered and, after 403 `MOBILE_DEVICE_NOT_ACTIVE`, for a new registration
 *   ({@link registerDeviceAgain}); a second refusal takes this store's error path, and
 *   {@link DEVICE_REFUSED_LIMIT} of them in a row stop it (`deviceRefused`).
 *
 * Nothing here is logged; the Voice token lives only in VoiceSession (memory).
 */
export class VoiceRegistrationStore {
  private snapshot: VoiceSnapshot = IDLE;
  private readonly listeners = new Set<() => void>();
  private readonly options: VoiceRegistrationOptions;
  private readonly now: () => number;
  private readonly setTimer: (callback: () => void, ms: number) => unknown;
  private readonly clearTimer: (handle: unknown) => void;
  private readonly random: () => number;
  private readonly retryDelaysMs: readonly number[];
  private readonly renewBeforeMs: number;
  private readonly entryWindowMs: number;
  private unsubscribers: (() => void)[] = [];
  private started = false;
  private userId: string | null = null;
  /** Moves with every session change: answers of an older session are dropped. */
  private generation = 0;
  private running = false;
  private again: Reason | null = null;
  /** The device was registered on the server in this session (a retry skips the PUT). */
  private deviceRegistered = false;
  private retryAttempt = 0;
  private retryTimer: unknown = null;
  private renewTimer: unknown = null;
  private endpointSeq = 0;
  private foreground = true;
  private online = true;
  /** Epoch ms until which the automatic AVAILABLE of the last entry may still happen. */
  private entryUntil: number | null = null;
  private entryCancel: (() => void) | null = null;
  /** Moves with every entry; what was read for it carries its number (fresh, not from before). */
  private entry = 0;
  private endpointEntry = -1;
  private permissionsEntry = -1;
  private statusReadsAtEntry = 0;
  /** Attempts in a row refused with NOT_ACTIVE / SESSION_MISMATCH (N1). */
  private deviceRefusals = 0;
  /**
   * Heartbeats refused with NOT_ACTIVE right after a new registration, in a row (MOB-029). Reset
   * only by an accepted heartbeat (a `PUT` the server accepts proves nothing here), by the agent's
   * "try again" and by a new session; at {@link DEVICE_REFUSED_LIMIT} the store stops (N1).
   */
  private heartbeatRefusals = 0;
  private readonly previousSessionWaitMs: number;
  /** A permission request is on screen (a second tap must not open the dialogs again). */
  private asking = false;
  private readonly foregroundPutDebounceMs: number;
  /** When the server last accepted the device `PUT` (F1). */
  private lastDevicePutAt: number | null = null;
  /** The attempt in progress still has a device `PUT` ahead of it or in flight (F1). */
  private devicePutPending = false;
  /** The device `PUT` in flight, if any (the heartbeat's new registration joins it, MOB-029). */
  private devicePut: Promise<void> | null = null;
  /** Permission requests in progress: their system dialogs send the app to the background. */
  private permissionRequests = 0;
  /** The app went to the background while our own permission dialogs were on screen (F1). */
  private backgroundForPermissions = false;

  constructor(options: VoiceRegistrationOptions) {
    this.options = options;
    this.now = options.now ?? Date.now;
    this.setTimer = options.setTimer ?? ((callback, ms) => setTimeout(callback, ms));
    this.clearTimer =
      options.clearTimer ?? ((handle) => clearTimeout(handle as ReturnType<typeof setTimeout>));
    this.random = options.random ?? Math.random;
    this.retryDelaysMs = options.retryDelaysMs ?? [2_000, 5_000, 15_000, 30_000, 60_000];
    this.renewBeforeMs = options.renewBeforeMs ?? 5 * 60_000;
    this.entryWindowMs = options.entryWindowMs ?? 2 * 60_000;
    this.previousSessionWaitMs = options.previousSessionWaitMs ?? 20_000;
    this.foregroundPutDebounceMs = options.foregroundPutDebounceMs ?? 30_000;
  }

  getSnapshot = (): VoiceSnapshot => this.snapshot;

  subscribe = (listener: () => void): (() => void) => {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  };

  /** Ready for calls now (the post-disposition status, MOB-009). */
  readyForCalls = (): boolean => isReadyForCalls(this.snapshot);

  start(): void {
    if (this.started) return;
    this.started = true;
    this.foreground = this.options.appState.current() !== 'background';
    this.online = this.options.network?.isOnline() ?? true;
    const { session, realtime, appState, network } = this.options;
    this.unsubscribers = [
      session.subscribe(() => this.evaluate()),
      realtime.onConnect(() => void this.refreshEndpoint()),
      realtime.onEvent((event) => {
        if (event.eventType === 'VOICE_ENDPOINT_CHANGED') void this.refreshEndpoint();
      }),
      appState.subscribe((state) => {
        const was = this.foreground;
        this.foreground = state !== 'background';
        // In the background nothing is retried: the next foreground tries again at once.
        if (!this.foreground) {
          this.cancelRetry();
          if (was) this.backgroundForPermissions = this.permissionRequests > 0;
        }
        if (this.foreground && !was) this.onForeground();
      }),
      ...(network
        ? [
            network.subscribe((online) => {
              const was = this.online;
              this.online = online;
              if (online && !was && this.snapshot.registration === 'retrying') {
                this.register('retry');
              }
            }),
          ]
        : []),
    ];
    this.evaluate();
  }

  stop(): void {
    if (!this.started) return;
    this.started = false;
    for (const unsubscribe of this.unsubscribers) unsubscribe();
    this.unsubscribers = [];
    this.reset();
  }

  /** Forgets everything of the last session (it does NOT unregister: the session end does). */
  reset(): void {
    this.generation++;
    this.userId = null;
    this.running = false;
    this.again = null;
    this.deviceRegistered = false;
    this.lastDevicePutAt = null;
    this.devicePutPending = false;
    this.devicePut = null;
    this.backgroundForPermissions = false;
    this.retryAttempt = 0;
    this.deviceRefusals = 0;
    this.heartbeatRefusals = 0;
    this.cancelTimers();
    this.cancelEntry();
    this.entryUntil = null;
    this.set(IDLE);
  }

  /** "Try again" after a stop that the administrator or the agent may have fixed. */
  retry(): void {
    if (this.userId === null || this.running) return;
    this.retryAttempt = 0;
    this.deviceRefusals = 0;
    this.heartbeatRefusals = 0;
    this.register('manual');
  }

  /**
   * "Odbieraj na tym urządzeniu": asks for the microphone and notifications (and Bluetooth), then
   * `PUT` MOBILE. Nothing is sent without the microphone and notifications.
   */
  async takeCalls(): Promise<void> {
    if (this.userId === null || this.snapshot.switching !== null) return;
    if (this.snapshot.registration !== 'registered') return;
    const generation = this.generation;
    this.set({ ...this.snapshot, switching: 'MOBILE', switchError: null });
    let permissions: CallPermissions | null = null;
    try {
      permissions = await this.askForPermissions();
    } catch {
      permissions = null;
    }
    if (generation !== this.generation) return;
    if (!canTakeCalls(permissions)) {
      this.set({
        ...this.snapshot,
        switching: null,
        switchError: 'permissions',
        permissions: permissions ?? this.snapshot.permissions,
      });
      return;
    }
    // The take-over is an entry too (F2, owner 2026-12-26): after sign-in the server resets the
    // channel to WEB, so the entry of the sign-in found the phone not ready. The status shown now
    // is live (no background in between), so it need not be read again.
    this.armEntry({ statusReadAgain: false });
    this.permissionsEntry = this.entry;
    this.set({ ...this.snapshot, permissions });
    await this.switchTo('MOBILE', generation);
  }

  /** "Odbieraj w przeglądarce": the channel back to WEB. */
  async useWeb(): Promise<void> {
    if (this.userId === null || this.snapshot.switching !== null) return;
    const generation = this.generation;
    this.set({ ...this.snapshot, switching: 'WEB', switchError: null });
    await this.switchTo('WEB', generation);
  }

  /** Asks again for what is missing (from the warning on the Status tab); one request at a time. */
  async requestPermissions(): Promise<void> {
    if (this.asking) return;
    this.asking = true;
    const generation = this.generation;
    try {
      const permissions = await this.askForPermissions();
      if (generation === this.generation) {
        // Granted now: the old "no permissions" error of a switch no longer applies.
        const switchError =
          this.snapshot.switchError === 'permissions' && canTakeCalls(permissions)
            ? null
            : this.snapshot.switchError;
        this.applyPermissions(permissions, switchError);
      }
    } catch {
      // Nothing to show beyond the current state.
    } finally {
      this.asking = false;
    }
  }

  /** The system dialogs send the app to the background; that return is not a new visit (F1). */
  private async askForPermissions(): Promise<CallPermissions> {
    this.permissionRequests++;
    try {
      return await this.options.permissions.request();
    } finally {
      this.permissionRequests--;
    }
  }

  /** The device is registered on the server in this session (heartbeat condition, MOB-029). */
  isDeviceRegistered(): boolean {
    return (
      this.userId !== null && this.deviceRegistered && this.heartbeatRefusals < DEVICE_REFUSED_LIMIT
    );
  }

  /**
   * MOB-029: the heartbeat found no active device (403 `MOBILE_DEVICE_NOT_ACTIVE`, revoked or not
   * registered): the device is registered again (`PUT`), joining a `PUT` already in flight. True
   * when the server accepted it. A failure of its own `PUT` takes the registration's error path
   * (MOB-010: session errors, stops, backoff); nothing is retried here.
   */
  async registerDeviceAgain(): Promise<boolean> {
    if (this.userId === null) return false;
    const generation = this.generation;
    // The server says it is gone: the next attempt must not skip the PUT either.
    this.deviceRegistered = false;
    const inFlight = this.devicePut;
    if (inFlight) {
      // The attempt that sent it handles its own failure.
      const accepted = await inFlight.then(
        () => true,
        () => false,
      );
      return accepted && generation === this.generation && this.deviceRegistered;
    }
    try {
      const id = await this.options.installationId.get();
      this.check(generation);
      await this.putDevice(id, generation, { value: false });
    } catch (error) {
      // A running attempt finishes on its own; it registers the device (no skip any more).
      if (!(error instanceof Stop) && generation === this.generation && !this.running) {
        this.fail(error, this.snapshot.registration === 'registered');
      }
      return false;
    }
    // A revoked device also moved the channel to WEB: show the server's answer.
    void this.refreshEndpoint();
    return true;
  }

  /**
   * MOB-029: the heartbeat is refused again right after the new registration. MOB-010's path: a
   * later attempt with backoff that registers the device again, and on the next return to the
   * foreground a `PUT` at once (the F1 debounce does not apply). After
   * {@link DEVICE_REFUSED_LIMIT} such refusals in a row: stopped (`deviceRefused`), no loop.
   * `fail()` keeps counting its own `deviceRefusals` (refused attempts of the registration, reset
   * by any successful attempt) independently of `heartbeatRefusals` here.
   */
  heartbeatRefused(error: unknown): void {
    if (this.userId === null) return;
    this.deviceRegistered = false;
    this.lastDevicePutAt = null;
    if (++this.heartbeatRefusals >= DEVICE_REFUSED_LIMIT) {
      this.stopRefused();
      return;
    }
    if (!this.running) this.fail(error, this.snapshot.registration === 'registered');
  }

  /** MOB-029: an accepted heartbeat (204) ends a run of refusals. */
  heartbeatAccepted(): void {
    this.heartbeatRefusals = 0;
  }

  /**
   * N1 stop: nothing more is tried until the agent's "try again" or a new session; neither the
   * retry nor the token renewal (`retry()` fetches a new token: the registration is not
   * `registered` then, so its attempt schedules the renewal again).
   */
  private stopRefused(): void {
    this.cancelTimers();
    this.set({
      ...this.snapshot,
      registration: 'blocked',
      problem: 'deviceRefused',
      retryAt: null,
    });
  }

  openSettings(): void {
    void this.options.permissions.openSettings().catch(() => undefined);
  }

  /** Re-reads the permissions (the agent may have changed them in the system settings). */
  async checkPermissions(): Promise<void> {
    const generation = this.generation;
    try {
      const permissions = await this.options.permissions.check();
      if (generation !== this.generation) return;
      this.applyPermissions(permissions, this.snapshot.switchError);
    } catch {
      // Keep the last known state.
    }
  }

  private applyPermissions(permissions: CallPermissions, switchError: SwitchError | null): void {
    this.permissionsEntry = this.entry;
    this.set({ ...this.snapshot, permissions, switchError });
    this.evaluateEntry();
  }

  // ---------------------------------------------------------------------------------------------

  private evaluate(): void {
    const state = this.options.session.getState();
    const userId = state.kind === 'signedIn' ? state.user.userId : null;
    if (userId === this.userId) return;
    this.reset();
    if (userId === null) return;
    this.userId = userId;
    this.armEntry();
    this.set({ ...this.snapshot, registration: 'registering' });
    void this.checkPermissions();
    this.register('start');
  }

  private onForeground(): void {
    if (this.userId === null) return;
    // Every return to the app is an entry (owner decision 2026-12-26, S4).
    this.armEntry();
    void this.checkPermissions();
    const byOwnDialog = this.backgroundForPermissions;
    this.backgroundForPermissions = false;
    if (this.snapshot.registration === 'blocked') {
      void this.refreshEndpoint();
      return;
    }
    // ADR-19: a return to the foreground renews `last_seen_at` (PUT device) and the channel. Not
    // for a return from our own permission dialogs, not while a PUT is ahead or in flight, and not
    // right after an accepted one (F1: three dialogs = three returns within a second).
    const recentPut =
      this.lastDevicePutAt !== null &&
      this.now() - this.lastDevicePutAt < this.foregroundPutDebounceMs;
    if (!byOwnDialog && !this.devicePutPending && !recentPut) {
      this.register('foreground');
      return;
    }
    if (this.running) {
      void this.refreshEndpoint();
    } else if (this.snapshot.registration === 'retrying') {
      this.register('retry');
    } else if (this.tokenCloseToEnd()) {
      this.register('renew');
    } else {
      void this.refreshEndpoint();
    }
  }

  private tokenCloseToEnd(): boolean {
    const left = (this.options.voiceSession.expiresAt() ?? 0) - this.now();
    return left < 3 * this.renewBeforeMs;
  }

  private register(reason: Reason): void {
    if (this.userId === null) return;
    if (this.running) {
      this.again = this.again === null || reason !== 'renew' ? reason : this.again;
      return;
    }
    this.running = true;
    this.cancelRetry();
    const generation = this.generation;
    void this.attempt(reason, generation).finally(() => {
      if (generation !== this.generation) return;
      this.running = false;
      const next = this.again;
      this.again = null;
      if (next !== null) this.register(next);
    });
  }

  private async attempt(reason: Reason, generation: number): Promise<void> {
    const renewing = this.snapshot.registration === 'registered';
    // A retry after a transient failure of the token does not register the device again
    // (BE-352: 502 = retry with backoff, without a new registration).
    const skipDevice = this.deviceRegistered && (reason === 'retry' || reason === 'renew');
    this.devicePutPending = !skipDevice;
    if (!renewing) {
      this.set({ ...this.snapshot, registration: 'registering', problem: null, retryAt: null });
    }
    try {
      // A sign-in right after a sign-out: the last session's hook may still be unregistering
      // this phone or deleting its device row; registering now would be undone by it (S1).
      if (reason === 'start') await this.previousSessionSettled();
      this.check(generation);
      const id = await this.options.installationId.get();
      this.check(generation);
      const sessionRetried = { value: false };
      if (!skipDevice) {
        try {
          await this.putDevice(id, generation, sessionRetried);
        } finally {
          if (generation === this.generation) this.devicePutPending = false;
        }
      }
      const needsToken = !renewing || reason === 'renew' || this.tokenCloseToEnd();
      if (needsToken) {
        const issued = await this.issueToken(id, generation, sessionRetried);
        const expiresAt = this.now() + issued.ttlSeconds * 1000;
        try {
          await this.options.voiceSession.register(issued.token, expiresAt);
        } catch {
          throw new VoiceRegisterFailed();
        }
        this.check(generation);
        this.scheduleRenewal(expiresAt);
      }
      this.retryAttempt = 0;
      this.deviceRefusals = 0;
      // The heartbeat stop came while this attempt ran: it stays (MOB-029).
      if (this.heartbeatRefusals >= DEVICE_REFUSED_LIMIT) {
        this.stopRefused();
        return;
      }
      this.set({ ...this.snapshot, registration: 'registered', problem: null, retryAt: null });
      await this.refreshEndpoint();
    } catch (error) {
      if (generation === this.generation) this.devicePutPending = false;
      if (error instanceof Stop || generation !== this.generation) return;
      this.fail(error, renewing);
    }
  }

  /** {@link registerDeviceOnServer}, kept as the `PUT` in flight while it runs (MOB-029). */
  private putDevice(
    id: string,
    generation: number,
    sessionRetried: { value: boolean },
  ): Promise<void> {
    const put = this.registerDeviceOnServer(id, generation, sessionRetried);
    this.devicePut = put;
    const done = () => {
      if (this.devicePut === put) this.devicePut = null;
    };
    put.then(done, done);
    return put;
  }

  private async registerDeviceOnServer(
    id: string,
    generation: number,
    sessionRetried: { value: boolean },
  ): Promise<void> {
    for (;;) {
      try {
        await registerDevice(this.options.http(), id, this.options.device());
        this.check(generation);
        this.deviceRegistered = true;
        this.lastDevicePutAt = this.now();
        return;
      } catch (error) {
        this.check(generation);
        // 422 (token without `sid`) / 409 (the family died meanwhile): a session error.
        if (isHttpError(error, 422) || (isHttpError(error, 409) && !problemCode(error))) {
          await this.sessionError(generation, sessionRetried);
          continue;
        }
        throw error;
      }
    }
  }

  private async issueToken(
    id: string,
    generation: number,
    sessionRetried: { value: boolean },
  ): Promise<{ token: string; ttlSeconds: number }> {
    let registeredAgain = false;
    for (;;) {
      let response: MobileVoiceTokenResponse;
      try {
        response = await issueMobileVoiceToken(this.options.http(), id);
      } catch (error) {
        this.check(generation);
        if (
          isHttpError(error, 403) &&
          hasProblemCode(
            error,
            ProblemCode.MOBILE_DEVICE_NOT_ACTIVE,
            ProblemCode.MOBILE_DEVICE_SESSION_MISMATCH,
          ) &&
          !registeredAgain
        ) {
          // BE-352: register the device again in THIS session, then retry once.
          registeredAgain = true;
          await this.putDevice(id, generation, sessionRetried);
          continue;
        }
        if (isHttpError(error, 422)) {
          await this.sessionError(generation, sessionRetried);
          continue;
        }
        throw error;
      }
      this.check(generation);
      const token = response?.token;
      const ttl = response?.ttlSeconds;
      if (typeof token !== 'string' || token === '' || typeof ttl !== 'number' || ttl <= 0) {
        throw new Error('Unreadable Voice token answer');
      }
      // A little earlier than the server's expiry: the answer took some time to arrive.
      return { token, ttlSeconds: Math.max(ttl - 30, 60) };
    }
  }

  /** 422: one refresh of the access token and a retry; the second time a local sign-out. */
  private async sessionError(generation: number, retried: { value: boolean }): Promise<void> {
    if (retried.value) {
      this.set({ ...this.snapshot, registration: 'blocked', problem: 'failed' });
      void this.options.session.signOut('sessionExpired');
      throw new Stop();
    }
    retried.value = true;
    try {
      await this.options.session.refreshSession();
    } catch {
      throw new Stop(); // the session manager handles a refused refresh itself
    }
    this.check(generation);
  }

  private fail(error: unknown, wasRegistered: boolean): void {
    if (
      error instanceof SessionEndedError ||
      error instanceof NoSessionError ||
      error instanceof IncompleteSessionError ||
      error instanceof RequestAbortedError
    ) {
      return;
    }
    let problem = classify(error);
    if (isDeviceRefused(error) && ++this.deviceRefusals >= DEVICE_REFUSED_LIMIT) {
      problem = 'deviceRefused';
    }
    if (problem === 'unavailable') {
      // A failed renewal keeps the phone registered: the binding outlives the token (spike W0).
      this.scheduleRetry(wasRegistered);
      return;
    }
    this.cancelRetry();
    this.set({ ...this.snapshot, registration: 'blocked', problem, retryAt: null });
  }

  private scheduleRetry(keepRegistered: boolean): void {
    const delays = this.retryDelaysMs;
    const base = delays[Math.min(this.retryAttempt, delays.length - 1)] ?? 60_000;
    this.retryAttempt++;
    const delay = Math.round(base * (1 + 0.2 * this.random()));
    const retryAt = this.now() + delay;
    this.set(
      keepRegistered
        ? this.snapshot
        : { ...this.snapshot, registration: 'retrying', problem: 'unavailable', retryAt },
    );
    // In the background nothing is retried; the next foreground tries again.
    if (!this.foreground) return;
    this.cancelRetry();
    this.retryTimer = this.setTimer(() => {
      this.retryTimer = null;
      this.register('retry');
    }, delay);
  }

  private scheduleRenewal(expiresAt: number): void {
    if (this.renewTimer !== null) this.clearTimer(this.renewTimer);
    const delay = Math.max(expiresAt - this.renewBeforeMs - this.now(), 30_000);
    this.renewTimer = this.setTimer(() => {
      this.renewTimer = null;
      // In the background the next foreground renews it (a token close to its end).
      if (this.foreground) this.register('renew');
    }, delay);
  }

  /** GET of the channel; a newer answer always wins, failures keep the last known value. */
  private async refreshEndpoint(): Promise<void> {
    if (this.userId === null) return;
    const generation = this.generation;
    const seq = ++this.endpointSeq;
    try {
      const response = await getVoiceEndpoint(this.options.http());
      if (generation !== this.generation || seq !== this.endpointSeq) return;
      this.applyEndpoint(response);
    } catch {
      // The live link or the next foreground reads it again.
    }
  }

  private applyEndpoint(response: VoiceEndpointResponse | null | undefined): void {
    const endpoint = response?.endpoint;
    if (endpoint !== 'WEB' && endpoint !== 'MOBILE') return;
    this.endpointEntry = this.entry;
    this.set({ ...this.snapshot, endpoint });
    this.evaluateEntry();
  }

  private async switchTo(endpoint: VoiceEndpoint, generation: number): Promise<void> {
    const seq = ++this.endpointSeq;
    try {
      const response = await setVoiceEndpoint(this.options.http(), endpoint);
      if (generation !== this.generation) return;
      this.set({ ...this.snapshot, switching: null, switchError: null });
      if (seq === this.endpointSeq) this.applyEndpoint(response);
      else void this.refreshEndpoint();
    } catch (error) {
      if (generation !== this.generation) return;
      let switchError: SwitchError = 'failed';
      if (isHttpError(error, 409) && hasProblemCode(error, ProblemCode.CALL_IN_PROGRESS)) {
        switchError = 'callInProgress';
      } else if (isHttpError(error, 409) && hasProblemCode(error, ProblemCode.NO_ACTIVE_DEVICE)) {
        switchError = 'noDevice';
        this.register('noDevice');
      } else if (isHttpError(error, 503)) {
        switchError = 'busy';
      }
      this.set({ ...this.snapshot, switching: null, switchError });
      void this.refreshEndpoint();
    }
  }

  /**
   * An entry into the app (sign-in, cold start, every return to the foreground; owner decision
   * 2026-12-26, S4): the automatic AVAILABLE may happen once for it, within the entry window.
   */
  private armEntry({ statusReadAgain = true }: { statusReadAgain?: boolean } = {}): void {
    this.cancelEntry();
    this.entry++;
    this.entryUntil = this.now() + this.entryWindowMs;
    // After the background the status shown may be old: a read after this entry is awaited.
    this.statusReadsAtEntry = statusReadAgain ? (this.options.agentStatus.readCount?.() ?? 0) : -1;
  }

  /**
   * The automatic AVAILABLE of an entry: once, within the entry window, after the registration,
   * the channel, the permissions and the status were all read for this entry (nothing from before
   * the app went to the background); only when the phone is ready for calls
   * ({@link isReadyForCalls}), only from OFFLINE, and never after the agent chose OFFLINE by hand
   * in this session. A server-side OFFLINE (presence lost in the background) does not count.
   */
  private evaluateEntry(): void {
    const until = this.entryUntil;
    if (until === null || this.snapshot.registration !== 'registered') return;
    // A channel switch in flight decides it: its answer is read for the entry (F2).
    if (this.snapshot.switching !== null) return;
    if (this.endpointEntry !== this.entry || this.permissionsEntry !== this.entry) return;
    if (this.now() > until) {
      this.entryUntil = null;
      return;
    }
    const port = this.options.agentStatus;
    const generation = this.generation;
    const entry = this.entry;
    const decide = () => {
      if (generation !== this.generation || entry !== this.entry) return true;
      const status = port.getSnapshot();
      const fresh = (port.readCount?.() ?? 1) > this.statusReadsAtEntry || !port.readCount;
      if (status.status === null || status.changing !== null || !fresh) return false;
      this.entryUntil = null;
      this.cancelEntry();
      if (
        status.status === 'OFFLINE' &&
        this.readyForCalls() &&
        !(port.manualOffline?.() ?? false) &&
        this.now() <= until
      ) {
        void port.change('AVAILABLE').catch(() => undefined);
      }
      return true;
    };
    if (decide()) return;
    if (this.entryCancel === null) {
      const again = () => {
        decide();
      };
      const unsubscribers = [port.subscribe(again), port.subscribeReads?.(again)];
      this.entryCancel = () => {
        for (const unsubscribe of unsubscribers) unsubscribe?.();
      };
    }
  }

  private cancelEntry(): void {
    this.entryCancel?.();
    this.entryCancel = null;
  }

  private check(generation: number): void {
    if (generation !== this.generation) throw new Stop();
  }

  /** Waits (bounded) for the end-of-session work of the last session; never rejects. */
  private async previousSessionSettled(): Promise<void> {
    const settled = this.options.session.settled?.();
    if (!settled) return;
    let timer: unknown = null;
    try {
      await Promise.race([
        settled,
        new Promise<void>((resolve) => {
          timer = this.setTimer(resolve, this.previousSessionWaitMs);
        }),
      ]);
    } catch {
      // Never blocks the registration.
    } finally {
      if (timer !== null) this.clearTimer(timer);
    }
  }

  private cancelRetry(): void {
    if (this.retryTimer !== null) {
      this.clearTimer(this.retryTimer);
      this.retryTimer = null;
    }
  }

  private cancelTimers(): void {
    this.cancelRetry();
    if (this.renewTimer !== null) {
      this.clearTimer(this.renewTimer);
      this.renewTimer = null;
    }
  }

  private set(next: VoiceSnapshot): void {
    this.snapshot = next;
    for (const listener of [...this.listeners]) listener();
  }
}

function isHttpError(error: unknown, status: number): error is HttpError {
  return error instanceof HttpError && error.status === status;
}

function problemCode(error: HttpError): string | null {
  return error.code;
}

function isDeviceRefused(error: unknown): boolean {
  return (
    error instanceof HttpError &&
    error.status === 403 &&
    hasProblemCode(
      error,
      ProblemCode.MOBILE_DEVICE_NOT_ACTIVE,
      ProblemCode.MOBILE_DEVICE_SESSION_MISMATCH,
    )
  );
}

/** The problem shown for a failed attempt (after the retries inside it). */
export function classify(error: unknown): VoiceProblem {
  if (error instanceof VoiceRegisterFailed) return 'unavailable';
  if (!(error instanceof HttpError)) {
    return isTransientError(error) ? 'unavailable' : 'failed';
  }
  if (error.status === 403) {
    if (hasProblemCode(error, ProblemCode.MOBILE_APP_DISABLED)) return 'appDisabled';
    if (hasProblemCode(error, ProblemCode.MOBILE_ROLE_NOT_ALLOWED)) return 'roleNotAllowed';
    if (
      hasProblemCode(
        error,
        ProblemCode.MOBILE_DEVICE_NOT_ACTIVE,
        ProblemCode.MOBILE_DEVICE_SESSION_MISMATCH,
      )
    ) {
      // Registered again and still refused: try again later, not in a loop.
      return 'unavailable';
    }
    return 'forbidden';
  }
  if (error.status === 409 && (error.code?.startsWith('PUSH_') ?? false)) {
    return 'pushNotConfigured';
  }
  if (error.status === 404 && hasProblemCode(error, ProblemCode.TWILIO_APIKEY_MISSING)) {
    return 'telephonyNotConfigured';
  }
  return isTransientError(error) ? 'unavailable' : 'failed';
}
