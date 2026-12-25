import { Client, type IMessage, type IStompSocket, type StompSubscription } from '@stomp/stompjs';

import type { SessionState } from '@/services/auth/session-manager';
import { isTransientError } from '@/services/api';
import type { WsEvent } from '@/shared/models';

import { installTextCodecIfMissing } from './text-codec';
import {
  EventDeduper,
  HEARTBEAT_INCOMING_MS,
  HEARTBEAT_OUTGOING_MS,
  HEARTBEAT_TOLERANCE_MULTIPLIER,
  MAX_RENEWAL_ATTEMPTS,
  PRESENCE_PING_DESTINATION,
  PRESENCE_PING_INTERVAL_MS,
  RECONNECT_NOTICE_DELAY_MS,
  STABLE_CONNECTION_MS,
  classifyCloseReason,
  classifyStompError,
  computeReconnectDelay,
  computeTokenReconnectDelay,
  parseWsEvent,
  userEventsTopic,
  wsEventDedupeKey,
  type WsErrorKind,
} from './ws-protocol';

installTextCodecIfMissing();

/**
 * - `idle`: not wanted (signed out, unfinished login or the app in the background).
 * - `connecting`: first attempt after the app came to the foreground / signed in.
 * - `connected`: live; events arrive and presence pings go out.
 * - `reconnecting`: the link dropped (or a token renewal runs); retried with backoff.
 * - `forbidden`: the server refused the session for good (`WS_FORBIDDEN`, `AUTH_INCOMPLETE`).
 * - `offline`: the device has no network; nothing is tried until it is back (then at once).
 * - `forbidden`: the server refused the session for good (`WS_FORBIDDEN`, `AUTH_INCOMPLETE`).
 * - `sessionExpired`: the token was refused again right after a renewal, the renewal kept
 *   failing, or no token could be had. Retried only on `retry()` or the next foreground.
 */
export type RealtimeState =
  'idle' | 'connecting' | 'connected' | 'reconnecting' | 'offline' | 'forbidden' | 'sessionExpired';

/** The part of SessionManager the client needs (the app's session, or a fake in tests). */
export interface RealtimeSession {
  getState(): SessionState;
  subscribe(listener: () => void): () => void;
  /** A full access token; throws for a pending login or no session. */
  getAccessToken(): Promise<string>;
  /** Forces a refresh (single flight). A refused refresh ends the session itself (MOB-006). */
  refreshSession(): Promise<string>;
  onTokenRefreshed(listener: () => void): () => void;
}

/** `AppState` of React Native, injectable for tests. */
export interface AppStateSource {
  current(): string | null;
  subscribe(listener: (state: string) => void): () => void;
}

/**
 * The device network (NetInfo in the app). Only "is there a network at all" counts: whether the
 * server is reachable is learned by connecting (no reachability probes to third parties).
 */
export interface NetworkSource {
  isOnline(): boolean;
  subscribe(listener: (online: boolean) => void): () => void;
}

/** No network signal (tests, platforms without NetInfo): always online, the backoff decides. */
export const alwaysOnline: NetworkSource = {
  isOnline: () => true,
  subscribe: () => () => undefined,
};

export interface RealtimeClientOptions {
  url: string;
  session: RealtimeSession;
  appState: AppStateSource;
  network?: NetworkSource;
  webSocketFactory?: (url: string) => IStompSocket;
  random?: () => number;
  now?: () => number;
  /** A handshake that does not finish in this time is dropped and retried (mobile networks). */
  connectionTimeoutMs?: number;
}

/** STOMP sub-protocols, as stompjs offers them by default. */
const STOMP_PROTOCOLS = ['v12.stomp', 'v11.stomp', 'v10.stomp'];

const defaultSocket = (url: string): IStompSocket =>
  new WebSocket(url, STOMP_PROTOCOLS) as unknown as IStompSocket;

/**
 * STOMP over `/ws-native` for the signed-in agent (MOB-007), the mobile counterpart of the web
 * `WebSocketService`: the same heartbeats, presence ping, backoff, error codes and dedupe.
 *
 * - Connects only while the session is signed in (a full token, never a pending one: the server
 *   would answer `AUTH_INCOMPLETE`) AND the app is in the foreground. Background, sign-out and the
 *   end of the session close the socket; the foreground opens a new one.
 * - Subscribes only to `/topic/user/{id}/events` and pings `/app/ping` every 30 s.
 * - A token error (`WS_TOKEN_*`) gets one refresh through the session manager, then a reconnect;
 *   a refused refresh ends the session there (the MOB-006 path), never here.
 * - A refreshed access token (e.g. by a REST call before the old one expires) reconnects the
 *   live socket at once, so the server never has to close it for an expired token.
 * - Every socket belongs to one generation; callbacks of an older one (late frames after a
 *   sign-out, a close of a replaced socket) change nothing.
 */
export class RealtimeClient {
  private readonly url: string;
  private readonly session: RealtimeSession;
  private readonly appState: AppStateSource;
  private readonly network: NetworkSource;
  private readonly createSocket: (url: string) => IStompSocket;
  private readonly random: () => number;
  private readonly now: () => number;
  private readonly connectionTimeoutMs: number;

  private state: RealtimeState = 'idle';
  private displayState: RealtimeState = 'idle';
  private displayTimer: ReturnType<typeof setTimeout> | null = null;
  private readonly stateListeners = new Set<() => void>();
  private readonly eventListeners = new Set<(event: WsEvent) => void>();
  private readonly connectListeners = new Set<() => void>();
  private readonly deduper = new EventDeduper();

  private unsubscribers: (() => void)[] = [];
  private started = false;
  /** Moves on every open / close: async work of an older generation is dropped. */
  private generation = 0;
  /** User of the current generation; null while idle. */
  private userId: string | null = null;
  private client: Client | null = null;
  private subscription: StompSubscription | null = null;
  private pingTimer: ReturnType<typeof setInterval> | null = null;
  private reconnectTimer: ReturnType<typeof setTimeout> | null = null;
  private renewTimer: ReturnType<typeof setTimeout> | null = null;
  private reconnectAttempt = 0;
  /** Set by a terminal error or a running renewal: the close that follows schedules nothing. */
  private halted = false;
  /** An ERROR frame (or a close reason) of the current connection was already handled. */
  private errorHandled = false;
  /** One token refresh per outage; re-armed by a connection that stayed up (loop guard). */
  private tokenRefreshTried = false;
  private connectedAt: number | null = null;
  /** The access token of the current / last socket (a renewal compares it with the session's). */
  private socketToken: string | null = null;
  /** A token renewal waits for the network to come back. */
  private renewalAwaitsNetwork = false;
  private foreground: boolean;
  private online: boolean;

  constructor(options: RealtimeClientOptions) {
    this.url = options.url;
    this.session = options.session;
    this.appState = options.appState;
    this.network = options.network ?? alwaysOnline;
    this.createSocket = options.webSocketFactory ?? defaultSocket;
    this.random = options.random ?? Math.random;
    this.now = options.now ?? Date.now;
    this.connectionTimeoutMs = options.connectionTimeoutMs ?? 15_000;
    this.foreground = isForeground(this.appState.current());
    this.online = this.network.isOnline();
  }

  // ---------------------------------------------------------------------------------------------
  // Public API
  // ---------------------------------------------------------------------------------------------

  /** Follows the session and the app state from now on (idempotent). */
  start(): void {
    if (this.started) return;
    this.started = true;
    this.foreground = isForeground(this.appState.current());
    this.online = this.network.isOnline();
    this.unsubscribers = [
      this.session.subscribe(() => this.evaluate()),
      this.appState.subscribe((next) => {
        this.foreground = isForeground(next);
        this.evaluate();
      }),
      this.session.onTokenRefreshed(() => this.onTokenRefreshed()),
      this.network.subscribe((online) => this.networkChanged(online)),
    ];
    this.evaluate();
  }

  /** Closes the socket and stops following the session (app teardown, tests). */
  stop(): void {
    if (!this.started) return;
    this.started = false;
    for (const unsubscribe of this.unsubscribers) unsubscribe();
    this.unsubscribers = [];
    this.close();
  }

  /** The state for the screen: a drop shows as `reconnecting` only after 1.5 s (FE-155). */
  getDisplayState = (): RealtimeState => this.displayState;

  /** The undelayed state (logic, tests). */
  getState(): RealtimeState {
    return this.state;
  }

  subscribe = (listener: () => void): (() => void) => {
    this.stateListeners.add(listener);
    return () => {
      this.stateListeners.delete(listener);
    };
  };

  /** Events of `/topic/user/{id}/events`, deduplicated; unknown types are passed on too. */
  onEvent(listener: (event: WsEvent) => void): () => void {
    this.eventListeners.add(listener);
    return () => {
      this.eventListeners.delete(listener);
    };
  }

  /** Every successful connect, also reconnects: events of the gap are lost, so resync. */
  onConnect(listener: () => void): () => void {
    this.connectListeners.add(listener);
    return () => {
      this.connectListeners.delete(listener);
    };
  }

  /** "Try again" from the screen: a fresh connection now, also after a terminal state. */
  retry(): void {
    if (!this.wanted()) return;
    this.open();
  }

  // ---------------------------------------------------------------------------------------------
  // Open / close
  // ---------------------------------------------------------------------------------------------

  private wanted(): boolean {
    return this.started && this.foreground && this.session.getState().kind === 'signedIn';
  }

  private evaluate(): void {
    const session = this.session.getState();
    if (!this.wanted() || session.kind !== 'signedIn') {
      if (this.userId !== null) this.close();
      return;
    }
    // A new sign-in (also another user) or the first foreground: a fresh generation.
    if (this.userId !== session.user.userId) this.open();
  }

  private open(): void {
    const session = this.session.getState();
    if (session.kind !== 'signedIn') return;
    this.teardown();
    this.generation++;
    this.userId = session.user.userId;
    this.reconnectAttempt = 0;
    this.halted = false;
    this.tokenRefreshTried = false;
    this.renewalAwaitsNetwork = false;
    this.connectedAt = null;
    this.socketToken = null;
    this.setState('connecting', true);
    void this.attempt(this.generation);
  }

  private close(): void {
    this.teardown();
    this.generation++;
    this.userId = null;
    this.halted = false;
    this.renewalAwaitsNetwork = false;
    this.socketToken = null;
    this.deduper.clear();
    this.setState('idle', true);
  }

  /** Stops every timer and the socket of the current generation. */
  private teardown(): void {
    this.clearTimer('reconnectTimer');
    this.clearTimer('renewTimer');
    this.stopPing();
    this.dropClient();
  }

  private dropClient(): void {
    const client = this.client;
    this.client = null;
    this.subscription = null;
    // Discarded at once (no DISCONNECT receipt to wait for): in the background the JS thread may
    // be paused before a receipt arrives, and the server ends the session on the close as well.
    if (client) void client.deactivate({ force: true }).catch(() => undefined);
  }

  /** One connection attempt with the current full access token. */
  private async attempt(generation: number): Promise<void> {
    if (!this.online) {
      this.setState('offline');
      return;
    }
    let token: string;
    try {
      token = await this.session.getAccessToken();
    } catch (error) {
      if (generation !== this.generation) return;
      // No session / a pending login: the session listener closes this generation.
      if (this.session.getState().kind !== 'signedIn') return;
      if (isTransientError(error)) {
        // A network failure of the refresh behind the token: try again later.
        this.setState('reconnecting');
        this.scheduleReconnect();
      } else {
        // Anything else would fail the same way again: stop and offer the retry.
        this.halt('sessionExpired');
      }
      return;
    }
    if (generation !== this.generation || !this.wanted()) return;

    // Two attempts can overlap (a token rotation during a reconnect): only the last one lives.
    this.dropClient();
    this.errorHandled = false;
    this.socketToken = token;
    const client: Client = new Client({
      webSocketFactory: () => this.createSocket(this.url),
      connectHeaders: { Authorization: `Bearer ${token}` },
      heartbeatOutgoing: HEARTBEAT_OUTGOING_MS,
      heartbeatIncoming: HEARTBEAT_INCOMING_MS,
      heartbeatToleranceMultiplier: HEARTBEAT_TOLERANCE_MULTIPLIER,
      connectionTimeout: this.connectionTimeoutMs,
      // Reconnects are scheduled here (backoff with jitter); stompjs' own loop has none.
      reconnectDelay: 0,
      // React Native WebSocket: frames go out as binary and a lost trailing NULL of an incoming
      // frame is restored (stompjs guidance for React Native).
      forceBinaryWSFrames: true,
      appendMissingNULLonIncoming: true,
      // Never log: frames carry the token (CONNECT) and personal data (MESSAGE).
      debug: () => undefined,
      onConnect: () => {
        if (this.client === client) this.connected(client);
      },
      onStompError: (frame) => {
        if (this.client !== client) return;
        this.stopPing();
        this.errorHandled = true; // the close that follows carries the same code
        this.handleError(classifyStompError(frame));
      },
      onWebSocketClose: (event: { reason?: string } | undefined) => {
        if (this.client !== client) return;
        this.socketClosed(event?.reason);
      },
      onWebSocketError: () => {
        // The close event follows and takes the reconnect path.
      },
    });
    this.client = client;
    client.activate();
  }

  private connected(client: Client): void {
    const userId = this.userId;
    if (!userId) return;
    this.reconnectAttempt = 0;
    this.connectedAt = this.now();
    this.setState('connected');
    this.subscription = client.subscribe(userEventsTopic(userId), (message) =>
      this.handleMessage(message),
    );
    this.startPing(client);
    for (const listener of [...this.connectListeners]) {
      try {
        listener();
      } catch {
        // One failing consumer must not starve the others.
      }
    }
  }

  private socketClosed(reason: string | undefined): void {
    this.stopPing();
    this.subscription = null;
    // FE-182: the ERROR frame was lost, the close reason carries the code (once per connection).
    const kind = this.errorHandled ? null : classifyCloseReason(reason);
    if (kind) {
      this.errorHandled = true;
      this.handleError(kind);
      return;
    }
    this.noteConnectionEnded();
    if (this.halted) return;
    this.setState('reconnecting');
    this.scheduleReconnect();
  }

  private handleError(kind: WsErrorKind): void {
    this.noteConnectionEnded();
    if (kind === 'FORBIDDEN' || kind === 'INCOMPLETE') {
      // INCOMPLETE cannot happen with a token from getAccessToken() (it refuses pending ones);
      // if it does, only this socket stops: the session manager owns the session.
      this.halt('forbidden');
      return;
    }
    if (kind === 'TOKEN') {
      if (this.tokenRefreshTried) {
        this.halt('sessionExpired');
        return;
      }
      this.tokenRefreshTried = true;
      this.halted = true; // the close that follows must not schedule a plain retry
      this.setState('reconnecting');
      this.dropClient();
      this.renewSession(this.generation, 0);
      return;
    }
    this.setState('reconnecting');
    this.scheduleReconnect();
  }

  /**
   * Jitter, then ONE refresh through the session manager, then a reconnect with its token. When
   * the session already has another token than the refused one (a REST call or the proactive
   * refresh rotated it meanwhile), that one is used: no second rotation of the refresh token.
   */
  private renewSession(generation: number, attempt: number): void {
    const delay =
      attempt === 0
        ? computeTokenReconnectDelay(this.random)
        : computeReconnectDelay(attempt - 1, this.random);
    const refused = this.socketToken;
    this.renewTimer = setTimeout(() => {
      this.renewTimer = null;
      this.renewedToken(refused).then(
        () => {
          if (generation !== this.generation) return;
          this.halted = false;
          void this.attempt(generation);
        },
        (error: unknown) => {
          if (generation !== this.generation) return;
          // A refused refresh ended the session: its listener closes this generation.
          if (this.session.getState().kind !== 'signedIn') return;
          if (isTransientError(error) && !this.online) {
            // No network: wait for it instead of using up the attempts.
            this.renewalAwaitsNetwork = true;
            this.setState('offline');
            return;
          }
          if (isTransientError(error) && attempt + 1 < MAX_RENEWAL_ATTEMPTS) {
            this.renewSession(generation, attempt + 1);
            return;
          }
          this.halt('sessionExpired');
        },
      );
    }, delay);
  }

  /** A token other than `refused`: the session's current one if it changed, else a refresh. */
  private async renewedToken(refused: string | null): Promise<string> {
    const current = await this.session.getAccessToken();
    return current !== refused ? current : this.session.refreshSession();
  }

  /**
   * The session got a new access token: replace the live socket with one that uses it. The state
   * says `connecting` until the new socket is up; the screen keeps "connected" for the 1.5 s
   * notice delay, so a quick swap shows nothing.
   */
  private onTokenRefreshed(): void {
    if (this.state !== 'connected' || !this.wanted()) return;
    const generation = this.generation;
    this.stopPing();
    this.dropClient();
    // A refresh the session accepted proves it alive: the next token error earns a refresh again.
    this.tokenRefreshTried = false;
    this.connectedAt = null;
    this.setState('connecting');
    void this.attempt(generation);
  }

  /** NetInfo: lost = wait quietly (no retries into nothing); back = reconnect now. */
  private networkChanged(online: boolean): void {
    const was = this.online;
    this.online = online;
    if (was === online || this.userId === null || !this.wanted()) return;
    if (!online) {
      // A live socket may survive a short drop; the heartbeat or its close decides.
      if (this.state === 'connected' || this.isTerminal()) return;
      this.clearTimer('reconnectTimer');
      this.setState('offline', true);
      return;
    }
    if (this.state === 'connected' || this.isTerminal()) return;
    this.reconnectAttempt = 0;
    this.clearTimer('reconnectTimer');
    if (this.renewalAwaitsNetwork) {
      this.renewalAwaitsNetwork = false;
      this.setState('reconnecting', true);
      this.renewSession(this.generation, 0);
      return;
    }
    // A renewal is waiting or its refresh is in flight (`halted` until it settles): it reconnects
    // by itself with the new token; a connect now would reuse the refused one.
    if (this.renewTimer !== null || this.halted) return;
    this.setState('connecting', true);
    void this.attempt(this.generation);
  }

  private isTerminal(): boolean {
    return this.state === 'forbidden' || this.state === 'sessionExpired';
  }

  private noteConnectionEnded(): void {
    if (this.connectedAt !== null && this.now() - this.connectedAt >= STABLE_CONNECTION_MS) {
      this.tokenRefreshTried = false;
    }
    this.connectedAt = null;
  }

  private halt(state: 'forbidden' | 'sessionExpired'): void {
    this.halted = true;
    this.clearTimer('reconnectTimer');
    this.clearTimer('renewTimer');
    this.stopPing();
    this.dropClient();
    this.setState(state, true);
  }

  private scheduleReconnect(): void {
    if (this.reconnectTimer !== null || this.userId === null) return;
    if (!this.online) {
      // Back on the network the reconnect comes at once (networkChanged); no timer meanwhile.
      this.dropClient();
      this.setState('offline');
      return;
    }
    const generation = this.generation;
    const delay = computeReconnectDelay(this.reconnectAttempt, this.random);
    this.reconnectAttempt++;
    this.dropClient();
    this.reconnectTimer = setTimeout(() => {
      this.reconnectTimer = null;
      if (generation !== this.generation || this.halted) return;
      void this.attempt(generation);
    }, delay);
  }

  // ---------------------------------------------------------------------------------------------
  // Messages and presence
  // ---------------------------------------------------------------------------------------------

  private handleMessage(message: IMessage): void {
    const event = parseWsEvent(message.body);
    if (!event) return;
    const key = wsEventDedupeKey(event);
    if (key !== null && this.deduper.isDuplicate(key, this.now())) return;
    for (const listener of [...this.eventListeners]) {
      try {
        listener(event);
      } catch {
        // One failing consumer must not starve the others.
      }
    }
  }

  /** Pings now and then every 30 s; a restart never leaves two timers. */
  private startPing(client: Client): void {
    this.stopPing();
    const ping = () => {
      if (this.client === client && client.connected) {
        client.publish({ destination: PRESENCE_PING_DESTINATION, body: '{}' });
      }
    };
    ping();
    this.pingTimer = setInterval(ping, PRESENCE_PING_INTERVAL_MS);
  }

  private stopPing(): void {
    if (this.pingTimer !== null) {
      clearInterval(this.pingTimer);
      this.pingTimer = null;
    }
  }

  private clearTimer(name: 'reconnectTimer' | 'renewTimer'): void {
    const timer = this[name];
    if (timer !== null) clearTimeout(timer);
    this[name] = null;
  }

  // ---------------------------------------------------------------------------------------------
  // State
  // ---------------------------------------------------------------------------------------------

  /** Single writer of the state; keeps the delayed display state in step (FE-155). */
  private setState(next: RealtimeState, immediate = false): void {
    const changed = next !== this.state;
    this.state = next;
    const transient = next === 'reconnecting' || next === 'connecting';
    if (!immediate && transient && this.displayState === 'connected') {
      this.displayTimer ??= setTimeout(() => {
        this.displayTimer = null;
        this.applyDisplay(this.state);
      }, RECONNECT_NOTICE_DELAY_MS);
      if (changed) this.notify();
      return;
    }
    if (this.displayTimer !== null) {
      clearTimeout(this.displayTimer);
      this.displayTimer = null;
    }
    this.applyDisplay(next, changed);
  }

  private applyDisplay(next: RealtimeState, force = false): void {
    if (next === this.displayState && !force) return;
    this.displayState = next;
    this.notify();
  }

  private notify(): void {
    for (const listener of [...this.stateListeners]) listener();
  }
}

/** Only the background stops the socket; `inactive` (a system dialog over the app) keeps it. */
function isForeground(state: string | null): boolean {
  return state !== 'background';
}
