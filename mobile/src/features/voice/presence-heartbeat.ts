import { ProblemCode, hasProblemCode, isHttpError, type HttpClient } from '@/services/api';
import type { SessionState } from '@/services/auth/session-manager';
import { sendHeartbeat, type InstallationIdSource } from '@/services/mobile-device';
import type { AppStateSource } from '@/services/realtime';

/** Heartbeats of the foreground timer come at most this often (the server's write interval). */
export const HEARTBEAT_MIN_GAP_MS = 60_000;

/**
 * Default period of the foreground timer: well inside the shortest silence limit of a tenant
 * (15 min, BE-358), so an agent who keeps the app open never goes OFFLINE.
 */
export const HEARTBEAT_INTERVAL_MS = 5 * 60_000;

/** The registration's side of the heartbeat (`VoiceRegistrationStore`). */
export interface HeartbeatDevicePort {
  /** The device is registered on the server in this session. */
  isDeviceRegistered(): boolean;
  /** `PUT` of the device after 403 `MOBILE_DEVICE_NOT_ACTIVE`; true if accepted; never rejects. */
  registerDeviceAgain(): Promise<boolean>;
  /** Refused again after the new registration: the registration's error path (MOB-010). */
  heartbeatRefused(error: unknown): void;
  /** Accepted (204): ends a run of refusals (their stop, N1). */
  heartbeatAccepted(): void;
}

export interface PresenceHeartbeatOptions {
  /** The signed-in HTTP client (read at call time). */
  http: () => HttpClient;
  session: {
    getState(): SessionState;
    subscribe(listener: () => void): () => void;
  };
  installationId: InstallationIdSource;
  device: HeartbeatDevicePort;
  appState: AppStateSource;
  /** Period of the foreground timer; `null` or `0` switches the timer off. */
  intervalMs?: number | null;
  now?: () => number;
  setTimer?: (callback: () => void, ms: number) => unknown;
  clearTimer?: (handle: unknown) => void;
}

/**
 * The app's presence signal (MOB-029, BE-358): the server counts a mobile agent present while the
 * device's `last_seen_at` is younger than the tenant's silence limit.
 *
 * - A heartbeat on EVERY return of `AppState` from `background` to the foreground, and on a timer
 *   while the app stays in the foreground (at most once per {@link HEARTBEAT_MIN_GAP_MS}). Only
 *   while signed in and with the device registered in this session; one at a time. Foreground is
 *   everything but `background`, as for the registration, the live link and the ACW store:
 *   `inactive` (iOS: notification centre, app switcher; Android: practically never) is no return.
 * - No retry of a failed heartbeat (network, 5xx): the next return or tick sends a new one.
 * - 403 `MOBILE_DEVICE_NOT_ACTIVE`: the device is registered again (`PUT`), then exactly one more
 *   heartbeat; refused again → the registration's error path. No loop.
 * - The heartbeat does not restore a status: after a server-side OFFLINE the agent sets it.
 *
 * Nothing here is logged (no token, no installation id).
 */
export class PresenceHeartbeat {
  private readonly options: PresenceHeartbeatOptions;
  private readonly intervalMs: number | null;
  private readonly now: () => number;
  private readonly setTimer: (callback: () => void, ms: number) => unknown;
  private readonly clearTimer: (handle: unknown) => void;
  private unsubscribers: (() => void)[] = [];
  private started = false;
  private userId: string | null = null;
  /** Moves with every session change and stop: answers of before are dropped. */
  private generation = 0;
  private active = false;
  private inFlight = false;
  /** When the last heartbeat was sent (the timer's throttle). */
  private lastSentAt: number | null = null;
  private timer: unknown = null;

  constructor(options: PresenceHeartbeatOptions) {
    this.options = options;
    this.intervalMs =
      options.intervalMs === undefined ? HEARTBEAT_INTERVAL_MS : options.intervalMs || null;
    this.now = options.now ?? Date.now;
    this.setTimer = options.setTimer ?? ((callback, ms) => setTimeout(callback, ms));
    this.clearTimer =
      options.clearTimer ?? ((handle) => clearTimeout(handle as ReturnType<typeof setTimeout>));
  }

  start(): void {
    if (this.started) return;
    this.started = true;
    const { session, appState } = this.options;
    this.active = isForeground(appState.current());
    this.userId = signedInUser(session.getState());
    this.unsubscribers = [
      session.subscribe(() => this.onSession()),
      appState.subscribe((state) => this.onAppState(state)),
    ];
    this.schedule();
  }

  stop(): void {
    if (!this.started) return;
    this.started = false;
    for (const unsubscribe of this.unsubscribers) unsubscribe();
    this.unsubscribers = [];
    this.forget();
    this.userId = null;
  }

  private onSession(): void {
    const userId = signedInUser(this.options.session.getState());
    if (userId === this.userId) return;
    this.forget();
    this.userId = userId;
    this.schedule();
  }

  private onAppState(state: string): void {
    const was = this.active;
    this.active = isForeground(state);
    if (!this.active) {
      this.cancelTimer();
      return;
    }
    if (was) return;
    void this.beat();
    this.schedule();
  }

  /** The foreground timer: only in the foreground and signed in. */
  private schedule(): void {
    this.cancelTimer();
    if (!this.started || !this.active || this.userId === null || this.intervalMs === null) return;
    this.timer = this.setTimer(() => {
      this.timer = null;
      const last = this.lastSentAt;
      if (last === null || this.now() - last >= HEARTBEAT_MIN_GAP_MS) void this.beat();
      this.schedule();
    }, this.intervalMs);
  }

  private async beat(): Promise<void> {
    if (this.userId === null || this.inFlight) return;
    const { device } = this.options;
    if (!device.isDeviceRegistered()) return;
    const generation = this.generation;
    this.inFlight = true;
    this.lastSentAt = this.now();
    try {
      let id: string;
      try {
        id = await this.options.installationId.get();
      } catch {
        return; // no installation id: the next return or tick tries again
      }
      if (generation !== this.generation) return;
      const first = await this.send(id);
      if (generation !== this.generation) return;
      if (first === null) {
        device.heartbeatAccepted();
        return;
      }
      if (!isNotActive(first)) return;
      // Never rejects by contract; a broken port counts as a failed registration.
      const registered = await device.registerDeviceAgain().catch(() => false);
      if (!registered || generation !== this.generation) return;
      const second = await this.send(id);
      if (generation !== this.generation) return;
      if (second === null) device.heartbeatAccepted();
      else if (isNotActive(second)) device.heartbeatRefused(second);
    } finally {
      if (generation === this.generation) this.inFlight = false;
    }
  }

  /** One heartbeat; resolves with its error (null on success), never rejects. */
  private async send(id: string): Promise<unknown> {
    try {
      await sendHeartbeat(this.options.http(), id);
      return null;
    } catch (error) {
      return error ?? new Error('Heartbeat failed');
    }
  }

  private forget(): void {
    this.generation++;
    this.inFlight = false;
    this.lastSentAt = null;
    this.cancelTimer();
  }

  private cancelTimer(): void {
    if (this.timer !== null) {
      this.clearTimer(this.timer);
      this.timer = null;
    }
  }
}

/** As `VoiceRegistrationStore` and `RealtimeClient`: anything but `background` (also unknown). */
function isForeground(state: string | null): boolean {
  return state !== 'background';
}

function signedInUser(state: SessionState): string | null {
  return state.kind === 'signedIn' ? state.user.userId : null;
}

function isNotActive(error: unknown): boolean {
  return isHttpError(error, 403) && hasProblemCode(error, ProblemCode.MOBILE_DEVICE_NOT_ACTIVE);
}
