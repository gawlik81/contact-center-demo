import { HttpError, isTransientError, type HttpClient } from '@/services/api';
import type { SessionState } from '@/services/auth/session-manager';
import type { AppStateSource, NetworkSource } from '@/services/realtime';
import {
  ALL_AGENT_STATUSES,
  type AgentStatus,
  type AgentStatusChangedPayload,
  type WsEvent,
} from '@/shared/models';
import { parseServerInstant, type ServerInstant } from '@/shared/time/server-instant';

/** The part of `GET /api/users/me` (and of the PATCH answer) the status needs. */
interface UserStatusResponse {
  id?: string;
  status?: string;
  /** ISO-8601 start of the current status; null / absent = unknown. */
  statusSince?: ServerInstant | null;
}

/**
 * The statuses an agent sets by hand in the app (owner decision 2026-12-25). BUSY and
 * AFTER_CONTACT belong to the system (a call, the disposition of MOB-009): shown, never chosen.
 * The server accepts any of these from any status, BUSY and AFTER_CONTACT included.
 */
export const SELECTABLE_STATUSES: readonly AgentStatus[] = ['AVAILABLE', 'BREAK', 'OFFLINE'];

/** Statuses only the system sets; the screen shows them read-only. */
export function isSystemStatus(status: AgentStatus): boolean {
  return !SELECTABLE_STATUSES.includes(status);
}

/** Statuses of an agent at work (web `ACTIVE_STATUSES`). */
const ACTIVE_STATUSES: ReadonlySet<AgentStatus> = new Set<AgentStatus>([
  'AVAILABLE',
  'BUSY',
  'BREAK',
  'AFTER_CONTACT',
]);

/**
 * Dead-link detector (web FE-164): while the app is in the foreground the status is re-read this
 * often, so a half-open socket cannot hide a change for long.
 */
export const STATUS_RESYNC_INTERVAL_MS = 60_000;

/**
 * After the network returns the live link reconnects and re-reads the status itself (onConnect).
 * The store's own re-read waits this long and is dropped when that happens, so a network return
 * costs one GET; without a reconnect (e.g. the server refuses the link) it still runs.
 */
export const NETWORK_RESYNC_GRACE_MS = 3_000;

/** Why the "status changed to Offline" notice shows (web `AutoOfflineCause`). */
export type AutoOfflineCause = 'PRESENCE_TIMEOUT' | 'UNKNOWN';

export interface AgentStatusSnapshot {
  /** Null until the first answer of the server. */
  status: AgentStatus | null;
  /** Epoch ms of the start of the status (server value, else the device clock at the change). */
  statusSince: number | null;
  /** The first read is running. */
  loading: boolean;
  /** The first read failed and no status is known. */
  loadFailed: boolean;
  /** The status being set (PATCH in flight), else null. */
  changing: AgentStatus | null;
  /** The last change failed (cleared by the next change or a new status). */
  changeFailed: boolean;
  /** ...because the server refused it (a 4xx answer), not for the network. */
  changeRefused: boolean;
  /** The server switched the agent to OFFLINE (presence lost) and the agent has not left it. */
  autoOffline: boolean;
  autoOfflineCause: AutoOfflineCause;
}

const INITIAL: AgentStatusSnapshot = {
  status: null,
  statusSince: null,
  loading: false,
  loadFailed: false,
  changing: null,
  changeFailed: false,
  changeRefused: false,
  autoOffline: false,
  autoOfflineCause: 'PRESENCE_TIMEOUT',
};

type SyncMode = 'initial' | 'reconnect' | 'poll';

export interface AgentStatusStoreOptions {
  /** The signed-in HTTP client (read at call time: tests swap the session). */
  http: () => HttpClient;
  session: { getState(): SessionState; subscribe(listener: () => void): () => void };
  realtime: {
    onConnect(listener: () => void): () => void;
    onEvent(listener: (event: WsEvent) => void): () => void;
  };
  appState: AppStateSource;
  /** Network back = re-read at once (events of the gap are lost). */
  network?: NetworkSource;
  now?: () => number;
}

/**
 * The agent's own status (MOB-007), the mobile port of the web `AgentStatusService`. The server is
 * the source of truth: read on start, on every (re)connect of the live link, on every return to
 * the foreground and every minute while in the foreground; `AGENT_STATUS_CHANGED` events (also
 * from the web app or a supervisor) are applied as they come. Older answers and events never roll
 * the status back (`statusSince`). A change is shown only after the server accepted it (no
 * optimistic state, as in the web app).
 *
 * Unlike the web app, opening the app never sets AVAILABLE by itself: before MOB-010 the phone
 * cannot take calls, so an agent who only looks something up must not start receiving contacts.
 */
export class AgentStatusStore {
  private snapshot: AgentStatusSnapshot = INITIAL;
  private readonly listeners = new Set<() => void>();
  private readonly options: AgentStatusStoreOptions;
  private readonly now: () => number;
  private unsubscribers: (() => void)[] = [];
  private started = false;
  private userId: string | null = null;
  /** Moves with every new user / reset: answers of an older one are dropped. */
  private generation = 0;
  /** The origin of `statusSince` was the server (not the device clock). */
  private sinceFromServer = false;
  /** Moves with every change learned from a newer source than a GET in flight (PATCH, event). */
  private statusSeq = 0;
  private syncInFlight = false;
  /** A reconnect re-read came while another read ran: it runs once that one is done. */
  private resyncPending = false;
  private resyncTimer: ReturnType<typeof setInterval> | null = null;
  private networkResyncTimer: ReturnType<typeof setTimeout> | null = null;
  private foreground = true;
  private online = true;

  constructor(options: AgentStatusStoreOptions) {
    this.options = options;
    this.now = options.now ?? Date.now;
  }

  getSnapshot = (): AgentStatusSnapshot => this.snapshot;

  subscribe = (listener: () => void): (() => void) => {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  };

  start(): void {
    if (this.started) return;
    this.started = true;
    this.foreground = this.options.appState.current() !== 'background';
    this.online = this.options.network?.isOnline() ?? true;
    this.unsubscribers = [
      this.options.session.subscribe(() => this.evaluate()),
      this.options.realtime.onConnect(() => {
        this.cancelNetworkResync();
        this.sync('reconnect');
      }),
      this.options.realtime.onEvent((event) => this.applyEvent(event)),
      this.options.appState.subscribe((state) => {
        const wasForeground = this.foreground;
        this.foreground = state !== 'background';
        if (this.foreground && !wasForeground) {
          // Back from the background: the status may have changed meanwhile (e.g. presence lost).
          this.sync('poll');
        }
        this.updateTimer();
      }),
      ...(this.options.network
        ? [
            this.options.network.subscribe((online) => {
              const wasOnline = this.online;
              this.online = online;
              if (online && !wasOnline) this.scheduleNetworkResync();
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

  /** Forgets everything (session end, another user): nothing of the last agent stays. */
  reset(): void {
    this.generation++;
    this.userId = null;
    this.sinceFromServer = false;
    this.statusSeq = 0;
    this.syncInFlight = false;
    this.resyncPending = false;
    this.cancelNetworkResync();
    this.updateTimer();
    this.set(INITIAL);
  }

  private scheduleNetworkResync(): void {
    if (this.userId === null || this.networkResyncTimer !== null) return;
    this.networkResyncTimer = setTimeout(() => {
      this.networkResyncTimer = null;
      this.sync('reconnect');
    }, NETWORK_RESYNC_GRACE_MS);
  }

  private cancelNetworkResync(): void {
    if (this.networkResyncTimer === null) return;
    clearTimeout(this.networkResyncTimer);
    this.networkResyncTimer = null;
  }

  /** "Try again" after a failed first read. */
  reload(): void {
    if (this.userId !== null) this.sync('initial');
  }

  /**
   * Asks the server for `status`; applied when the server accepts. Ignored while another change
   * runs, when it is the current status or a status only the system sets.
   */
  async change(status: AgentStatus): Promise<void> {
    if (this.userId === null || this.snapshot.changing !== null) return;
    if (status === this.snapshot.status || isSystemStatus(status)) return;
    const generation = this.generation;
    this.set({ ...this.snapshot, changing: status, changeFailed: false, changeRefused: false });
    try {
      const response = await this.options
        .http()
        .request<UserStatusResponse | null>('PATCH', '/api/users/me/status', { body: { status } });
      if (generation !== this.generation) return;
      this.statusSeq++;
      this.set({ ...this.snapshot, changing: null });
      // Accepted by the server: shown even if its start looks older than the one on screen.
      this.applyStatus(
        status,
        sameStatus(response, status) ? response?.statusSince : undefined,
        true,
      );
    } catch (error) {
      if (generation !== this.generation) return;
      const refused = error instanceof HttpError && !isTransientError(error);
      this.set({ ...this.snapshot, changing: null, changeFailed: true, changeRefused: refused });
    }
  }

  /** The agent's conscious way back from an automatic OFFLINE. */
  resumeAvailable(): Promise<void> {
    return this.change('AVAILABLE');
  }

  // ---------------------------------------------------------------------------------------------

  private evaluate(): void {
    const state = this.options.session.getState();
    const userId = state.kind === 'signedIn' ? state.user.userId : null;
    if (userId === this.userId) return;
    this.reset();
    if (userId === null) return;
    this.userId = userId;
    this.updateTimer();
    this.sync('initial');
  }

  private updateTimer(): void {
    const wanted = this.userId !== null && this.foreground;
    if (wanted && this.resyncTimer === null) {
      this.resyncTimer = setInterval(() => this.sync('poll'), STATUS_RESYNC_INTERVAL_MS);
    } else if (!wanted && this.resyncTimer !== null) {
      clearInterval(this.resyncTimer);
      this.resyncTimer = null;
    }
  }

  private applyEvent(event: WsEvent): void {
    if (event.eventType !== 'AGENT_STATUS_CHANGED' || this.userId === null) return;
    const payload = event.payload as Partial<AgentStatusChangedPayload> | null;
    if (!payload || payload.agentId !== this.userId || !isAgentStatus(payload.status)) return;
    this.statusSeq++;
    this.applyStatus(payload.status, payload.statusSince);
    if (
      payload.status === 'OFFLINE' &&
      payload.reason === 'PRESENCE_TIMEOUT' &&
      this.snapshot.status === 'OFFLINE'
    ) {
      this.set({ ...this.snapshot, autoOffline: true, autoOfflineCause: 'PRESENCE_TIMEOUT' });
    }
  }

  private sync(mode: SyncMode): void {
    if (this.userId === null) return;
    // Re-syncs never overlap; a slow answer is not stacked under the next tick. A reconnect's
    // re-read is not dropped, though: the read in flight may predate the gap, so it runs after.
    if (mode !== 'initial' && this.syncInFlight) {
      if (mode === 'reconnect') this.resyncPending = true;
      return;
    }
    this.syncInFlight = true;
    const generation = this.generation;
    const requestSeq = this.statusSeq;
    if (mode === 'initial') this.set({ ...this.snapshot, loading: true, loadFailed: false });
    this.options
      .http()
      .get<UserStatusResponse>('/api/users/me')
      .then(
        (user) => {
          if (generation !== this.generation) return;
          this.syncInFlight = false;
          this.runPendingResync();
          if (mode === 'initial') this.set({ ...this.snapshot, loading: false });
          // A newer change or event overtook this request: its answer is stale.
          if (requestSeq !== this.statusSeq) return;
          const status = user?.status;
          if (!isAgentStatus(status)) {
            // An answer without a known status: nothing to show, so say so instead of waiting.
            if (mode === 'initial' && this.snapshot.status === null) {
              this.set({ ...this.snapshot, loadFailed: true });
            }
            return;
          }
          const wasActive =
            this.snapshot.status !== null && ACTIVE_STATUSES.has(this.snapshot.status);
          this.applyStatus(status, user.statusSince);
          // A drop to OFFLINE found by a re-sync has no reason (another device, a supervisor).
          if (mode !== 'initial' && status === 'OFFLINE' && wasActive) {
            this.set({ ...this.snapshot, autoOffline: true, autoOfflineCause: 'UNKNOWN' });
          }
        },
        () => {
          if (generation !== this.generation) return;
          this.syncInFlight = false;
          this.runPendingResync();
          if (mode === 'initial') {
            this.set({
              ...this.snapshot,
              loading: false,
              loadFailed: this.snapshot.status === null,
            });
          }
          // Re-syncs fail quietly: the connection state already tells the agent.
        },
      );
  }

  /** Starts the re-read a reconnect asked for while another one ran (its answer comes later). */
  private runPendingResync(): void {
    if (!this.resyncPending) return;
    this.resyncPending = false;
    this.sync('reconnect');
  }

  /**
   * Port of the web `applyStatus`: a different status starts a new episode (start = server value,
   * else the device clock); for the same status only a different server value matters. With two
   * server values the older one is stale and ignored, unless the server just `accepted` this
   * status (the answer of the agent's own change).
   */
  private applyStatus(
    status: AgentStatus,
    serverSince?: ServerInstant | null,
    accepted = false,
  ): void {
    const parsed = parseServerInstant(serverSince);
    const current = this.snapshot.statusSince;
    const stale = this.sinceFromServer && parsed !== null && current !== null && parsed < current;
    if (stale && !accepted) return;
    if (status !== this.snapshot.status || current === null) {
      this.sinceFromServer = parsed !== null;
      this.set({
        ...this.snapshot,
        status,
        statusSince: parsed ?? this.now(),
        loadFailed: false,
        changeFailed: false,
        changeRefused: false,
        autoOffline: status === 'OFFLINE' ? this.snapshot.autoOffline : false,
      });
      return;
    }
    if (parsed === null || parsed === current) return;
    this.sinceFromServer = true;
    this.set({ ...this.snapshot, statusSince: parsed });
  }

  private set(next: AgentStatusSnapshot): void {
    this.snapshot = next;
    for (const listener of [...this.listeners]) listener();
  }
}

function isAgentStatus(value: unknown): value is AgentStatus {
  return typeof value === 'string' && (ALL_AGENT_STATUSES as readonly string[]).includes(value);
}

function sameStatus(response: UserStatusResponse | null | undefined, status: AgentStatus): boolean {
  return response?.status === status;
}
