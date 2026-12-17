import { Injectable, computed, inject, signal } from '@angular/core';
import { Subject, Subscription, take } from 'rxjs';
import { HttpClient } from '@angular/common/http';
import { Client, IMessage, StompConfig, StompSubscription, TickerStrategy } from '@stomp/stompjs';
import { environment } from '../../../environments/environment';
import { AuthService, isRefreshTransient } from './auth.service';
import { ServerInstant, parseServerInstant } from '../utils/server-instant';
import { WsEvent } from '../../features/agent/models/ws-event.model';

/**
 * Presence ping (BE-210): `SEND /app/ping` right after every connect and then at this interval.
 * The backend marks an agent OFFLINE after 90 s without one, so this leaves room for two lost
 * pings. STOMP heartbeats (FE-155) are a separate, transport-level setting and stay untouched.
 */
export const PRESENCE_PING_INTERVAL_MS = 30000;
export const PRESENCE_PING_DESTINATION = '/app/ping';
/**
 * Browsers throttle timers of background tabs (Chrome: once a minute, frozen tabs not at all),
 * which can eat the backend grace period. When the tab becomes visible, the network returns or
 * the window gets focus, a ping goes out at once (after this short debounce, so the three events
 * that usually arrive together cost one ping).
 */
export const WAKE_DEBOUNCE_MS = 500;

/** Reconnect backoff (FE-155/FE-169): 1 s, 2 s, 4 s ... capped at 30 s, with equal jitter. */
export const RECONNECT_BASE_DELAY_MS = 1000;
export const RECONNECT_MAX_DELAY_MS = 30000;

/**
 * Delay before reconnect attempt number `attempt` (0-based). Exponential, capped, "equal jitter":
 * half of the ceiling is fixed and the other half random, so a fleet of clients dropped by the same
 * server restart does not come back in lockstep. `random` returns [0, 1) and is injectable.
 */
export function computeReconnectDelay(attempt: number, random: () => number = Math.random): number {
  const ceiling = Math.min(RECONNECT_MAX_DELAY_MS, RECONNECT_BASE_DELAY_MS * 2 ** attempt);
  return Math.round(ceiling / 2 + random() * (ceiling / 2));
}

/**
 * STOMP heartbeats (FE-155; server side BE-274, documentation/tech/04-backend.md). The server
 * answers CONNECTED with `heart-beat:10000,30000`: it sends every 10 s (sx) and expects the client
 * every 30 s (sy), closing the session after 3 x max(cx, sy) = 90 s of silence (ERROR WS_INTERNAL +
 * close 1002: plain reconnect with backoff). STOMP negotiates per direction: the client PINGs every
 * max(HEARTBEAT_OUTGOING_MS, sy) and checks server frames every max(HEARTBEAT_INCOMING_MS, sx).
 * HEARTBEAT_OUTGOING_MS equals sy: a lower value would be raised to 30 s anyway, and 30 s leaves
 * room for Chrome's intensive timer throttling of background tabs (~1 timer/min). A server that
 * sends no heartbeat (sx = 0, e.g. an old backend) leaves the dead-link check off: no disconnect
 * loop. No server frame for max(...) * HEARTBEAT_TOLERANCE_MULTIPLIER (30 s) makes stompjs close
 * the socket, which takes the normal reconnect path (backoff with jitter, no extra timers).
 * Change the values here if BE-274 changes.
 */
export const HEARTBEAT_OUTGOING_MS = 30000;
export const HEARTBEAT_INCOMING_MS = 10000;
export const HEARTBEAT_TOLERANCE_MULTIPLIER = 3;

/**
 * A short drop must not flash the "connection lost / reconnecting" notice (FE-155). UI state
 * (`displayState`) keeps showing CONNECTED for this long after the link went down; terminal states
 * and an already visible notice are never delayed. `connectionState` itself is not debounced.
 */
export const RECONNECT_NOTICE_DELAY_MS = 1500;

/**
 * Client-side dedupe of events that carry a stable key (FE-155): after a reconnect or on two
 * overlapping topics the same event can arrive twice. Bounded: at most DEDUPE_MAX_ENTRIES keys,
 * each remembered for DEDUPE_WINDOW_MS.
 */
export const DEDUPE_MAX_ENTRIES = 500;
export const DEDUPE_WINDOW_MS = 5 * 60 * 1000;

/**
 * Stable key of an event, or null when the event has none (then consumers must be idempotent).
 *  - CONTACT_MESSAGE_RECEIVED: `messageId`.
 *  - AGENT_STATUS_CHANGED: agentId + status + `statusSince` (normalised to epoch ms, from a number
 *    or ISO) + `reason` (empty when absent). Without
 *    `statusSince` (old backend) there is no key.
 */
export function wsEventDedupeKey(event: WsEvent): string | null {
  const p = event.payload as Record<string, unknown> | null | undefined;
  if (!p || typeof p !== 'object') return null;
  if (event.eventType === 'CONTACT_MESSAGE_RECEIVED') {
    return typeof p['messageId'] === 'string' && p['messageId'] ? `cmr:${p['messageId']}` : null;
  }
  if (event.eventType === 'AGENT_STATUS_CHANGED') {
    const { agentId, status, statusSince } = p;
    const reason = typeof p['reason'] === 'string' ? p['reason'] : '';
    // Normalised to epoch ms: the same moment as epoch seconds (STOMP today) and as an ISO string
    // (after the Jackson 3 upgrade) yields the same key, also during the transition (FE-187).
    const sinceMs = parseServerInstant(statusSince as ServerInstant | null | undefined);
    return typeof agentId === 'string' && typeof status === 'string' && sinceMs !== null
      ? `asc:${agentId}:${status}:${sinceMs}:${reason}`
      : null;
  }
  return null;
}

/** Remembers recently seen keys (Map keeps insertion order, so the oldest is evicted first). */
export class EventDeduper {
  private readonly seen = new Map<string, number>();

  /** True when `key` was seen within the window; otherwise records it and returns false. */
  isDuplicate(key: string, now: number = Date.now()): boolean {
    const at = this.seen.get(key);
    if (at !== undefined && now - at < DEDUPE_WINDOW_MS) return true;
    this.seen.delete(key);
    this.seen.set(key, now);
    for (const [k, t] of this.seen) {
      if (this.seen.size <= DEDUPE_MAX_ENTRIES && now - t < DEDUPE_WINDOW_MS) break;
      this.seen.delete(k);
    }
    return false;
  }

  clear(): void {
    this.seen.clear();
  }
}

/**
 * After a server-side session close with a token code the client refreshes and reconnects. The
 * reconnect is spread over [0, TOKEN_RECONNECT_JITTER_MS) so that a mass close (tenant deactivated,
 * deploy, a fleet of tokens expiring together) does not become a reconnect storm (FE-173).
 */
export const TOKEN_RECONNECT_JITTER_MS = 3000;

export function computeTokenReconnectDelay(random: () => number = Math.random): number {
  return Math.round(random() * TOKEN_RECONNECT_JITTER_MS);
}

/**
 * Loop guard (FE-173): a connection must have lived this long for the next token ERROR to earn a
 * new refresh. A close right after a refresh+reconnect (server keeps rejecting the session, e.g. the
 * 12 h hard limit) ends in SESSION_EXPIRED instead of an endless refresh cycle.
 */
export const STABLE_CONNECTION_MS = 30000;

/**
 * Hard cap on consecutive failed session renewals (the refresh itself kept failing transiently:
 * network, timeout, 408/429/5xx). After this many the client gives up with SESSION_EXPIRED (banner)
 * instead of cycling forever; a reconnect is never attempted with a token known to be expired.
 */
export const MAX_RENEWAL_ATTEMPTS = 5;

/**
 * Terminal STOMP ERROR classes (BE-229 / BE-236, WebSocketAuthInterceptor). The backend sends ERROR
 * with a stable native `code` header and closes the session. The `code` decides the class; the
 * `message` text never overrides it.
 *  - WS_FORBIDDEN: SUBSCRIBE/SEND rejected, a retry would be rejected again: reconnecting stops.
 *  - WS_TOKEN_EXPIRED / WS_TOKEN_INVALID / WS_TOKEN_MISSING: one refresh-and-retry.
 *  - AUTH_INCOMPLETE: the token belongs to a session that has not finished MFA / the forced
 *    password change. No refresh and no reconnect: the session is ended (notice, login page).
 *  - WS_NO_SESSION: the server got SUBSCRIBE/SEND before a successful CONNECT. A protocol-order
 *    problem, not a token one (the token is fine), so no refresh: plain reconnect, which
 *    authenticates the new session.
 *  - WS_INTERNAL and any unknown code: transient, plain reconnect with backoff (no loop risk).
 */
export type WsErrorKind = 'FORBIDDEN' | 'TOKEN' | 'INCOMPLETE' | 'OTHER';

const WS_ERROR_CODE_KIND: Readonly<Record<string, WsErrorKind>> = {
  WS_FORBIDDEN: 'FORBIDDEN',
  WS_TOKEN_EXPIRED: 'TOKEN',
  WS_TOKEN_INVALID: 'TOKEN',
  WS_TOKEN_MISSING: 'TOKEN',
  // The token is pending (MFA / forced password change): refreshing cannot fix it.
  AUTH_INCOMPLETE: 'INCOMPLETE',
  WS_NO_SESSION: 'OTHER',
  WS_INTERNAL: 'OTHER',
};

const MAX_WARNED_UNKNOWN_CODES = 32; // bounds the set against a flood of distinct codes
const warnedUnknownCodes = new Set<string>();

/**
 * Exact, case-sensitive match: the backend always sends the enum name verbatim. Shared by the ERROR
 * frame and the close-reason paths, so both classify identically. Null for an unknown code.
 */
function kindOfCode(code: string): WsErrorKind | null {
  return Object.hasOwn(WS_ERROR_CODE_KIND, code) ? WS_ERROR_CODE_KIND[code] : null;
}

export function classifyStompError(frame: { headers?: Record<string, string> }): WsErrorKind {
  // Only the `code` header decides. The `message` text is never read (BE-236 N1: it is a constant,
  // non-revealing text). A frame without `code` is a plain transient drop: reconnect with backoff.
  const code = frame.headers?.['code'];
  if (!code) return 'OTHER';
  const known = kindOfCode(code);
  if (known) return known;
  // A future terminal code would loop on backoff until the client learns it: make it visible.
  if (warnedUnknownCodes.size < MAX_WARNED_UNKNOWN_CODES && !warnedUnknownCodes.has(code)) {
    warnedUnknownCodes.add(code);
    console.warn('[WS] unknown STOMP error code, treating as transient:', code);
  }
  return 'OTHER';
}

/**
 * FE-182 (BE-268): when the ERROR frame is lost the server still puts the same code, as a bare
 * string, into the close frame's `reason`. Returns the kind only for an exact (trimmed) known code;
 * an empty or unknown reason (proxy text, normal close) yields null and keeps the plain-drop path.
 */
export function classifyCloseReason(reason: string | null | undefined): WsErrorKind | null {
  const code = reason?.trim();
  return code ? kindOfCode(code) : null;
}

/**
 * CONNECTING/CONNECTED/DISCONNECTED/ERROR: transport states (the client keeps retrying).
 * FORBIDDEN and SESSION_EXPIRED are terminal: automatic reconnect is off until connect() is
 * called again (new login / role change).
 */
export type WsConnectionState =
  | 'CONNECTING'
  | 'CONNECTED'
  | 'DISCONNECTED'
  | 'ERROR'
  | 'FORBIDDEN'
  | 'SESSION_EXPIRED';

@Injectable({ providedIn: 'root' })
export class WebSocketService {
  private readonly auth = inject(AuthService);
  private readonly http = inject(HttpClient);

  readonly connectionState = signal<WsConnectionState>('DISCONNECTED');

  /**
   * `connectionState` for the UI notice (FE-155): a drop is shown only after
   * RECONNECT_NOTICE_DELAY_MS, so a sub-second blip does not flash a banner. Terminal states, the
   * return to CONNECTED and an already visible notice are applied at once. Logic (polling
   * fallback, isDown) keeps using the undelayed `connectionState`. Note: it may show CONNECTING
   * without a DISCONNECTED before it (first connect, or a connect() while no notice is visible).
   */
  private readonly _displayState = signal<WsConnectionState>('DISCONNECTED');
  readonly displayState = this._displayState.asReadonly();
  private displayTimer: ReturnType<typeof setTimeout> | null = null;

  /** True while resumeAfterRejection() waits for the profile; the banner disables its button. */
  readonly resuming = signal(false);

  /**
   * True while the client silently renews the session after a token close (refresh + reconnect).
   * The link is down meanwhile (connectionState DISCONNECTED, consumers poll), but the UI must not
   * show a "disconnected" banner for what is a routine, seconds-long handover (every ~15 min).
   */
  readonly renewingSession = signal(false);

  /** Terminal rejection: automatic reconnect is off until connect() is called again. */
  readonly isTerminal = computed(() => {
    const state = this.connectionState();
    return state === 'FORBIDDEN' || state === 'SESSION_EXPIRED';
  });

  /** No live link: consumers fall back to polling and show a notice (transient or terminal). */
  readonly isDown = computed(() => {
    const state = this.connectionState();
    return state === 'DISCONNECTED' || state === 'ERROR' || this.isTerminal();
  });

  private readonly _events$ = new Subject<WsEvent>();
  private readonly deduper = new EventDeduper();
  /**
   * Subscriptions of the CURRENT STOMP session by destination: each destination is subscribed
   * exactly once per session. Never unsubscribed across sessions (STOMP ids restart at sub-0 on
   * every connection, so an old handle would cancel a new subscription).
   */
  private readonly subscriptions = new Map<string, StompSubscription>();
  /** The user and tenant destinations of the current login; protected from unregisterTopic(). */
  private readonly coreTopics = new Set<string>();
  /** Stream of all incoming WebSocket events */
  readonly events$ = this._events$.asObservable();

  private client: Client | null = null;
  private pingTimer: ReturnType<typeof setInterval> | null = null;
  private wakeTimer: ReturnType<typeof setTimeout> | null = null;
  private removeWakeListeners: (() => void) | null = null;
  private readonly _onWakeCallbacks = new Set<() => void>();
  /** Failed attempts since the last successful connect; drives the backoff. */
  private reconnectAttempt = 0;
  private reconnectTimer: ReturnType<typeof setTimeout> | null = null;
  /** Set by a terminal ERROR: the close that follows must not schedule a reconnect. */
  private halted = false;
  /** An ERROR frame or a close reason of the current connection was already classified (FE-182). */
  private errorHandled = false;
  /** One token refresh per outage; re-armed only by a connection that stayed up (loop guard). */
  private tokenRefreshTried = false;
  /** When the current connection came up; null while there is none. */
  private connectedAt: number | null = null;
  /** In-flight token refresh of a TOKEN error; cancelled by connect()/disconnect(). */
  private refreshSub: Subscription | null = null;
  /** Jitter/backoff wait before the (next) renewal refresh; cancelled with refreshSub. */
  private renewTimer: ReturnType<typeof setTimeout> | null = null;
  /** The wake that arrived is a network/visibility one (not a bare focus): retry a pending backoff. */
  private wakeRetries = false;

  /**
   * Callbacks invoked on every successful STOMP connect (including reconnects).
   * Consumers register via onConnect() and receive an unregister function.
   */
  private readonly _onConnectCallbacks = new Set<() => void>();

  /** Callbacks fired only on a RE-connect (FE-152): a connect after an earlier one was lost. */
  private readonly _onReconnectCallbacks = new Set<() => void>();
  /** True once this session had a successful connect; reset by disconnect() (logout). */
  private hasConnectedOnce = false;

  /**
   * Registers a callback that will be called on every successful STOMP connect,
   * including reconnects. Returns an unregister function that removes the callback.
   *
   * Usage:
   *   const unregister = this.ws.onConnect(() => this.doRecovery());
   *   destroyRef.onDestroy(() => unregister());
   */
  onConnect(callback: () => void): () => void {
    this._onConnectCallbacks.add(callback);
    return () => this._onConnectCallbacks.delete(callback);
  }

  /**
   * Registers a callback fired on a real RE-connect only: the link was up before in this session,
   * dropped, and is up again (transport drop, STOMP error, silent token renewal). Not fired on the
   * first connect. Events sent during the gap are not replayed, so consumers use this to resync.
   * Contract with FE-152 (card resync): fires once per recovered link, after subscriptions are
   * restored and after onConnect callbacks; FE-155 adds no second signal, so a resync never runs
   * twice for one reconnect.
   * Returns an unregister function.
   */
  onReconnect(callback: () => void): () => void {
    this._onReconnectCallbacks.add(callback);
    return () => this._onReconnectCallbacks.delete(callback);
  }

  /**
   * Registers a callback fired (debounced) when the tab becomes visible, the browser goes back
   * online or the window regains focus. Returns an unregister function.
   */
  onWake(callback: () => void): () => void {
    this._onWakeCallbacks.add(callback);
    return () => this._onWakeCallbacks.delete(callback);
  }

  /**
   * Extra STOMP destinations registered by feature modules (e.g. supervisor topic).
   * These are re-subscribed automatically on every reconnect.
   */
  private readonly _extraTopics = new Set<string>();

  connect(): void {
    if (this.client?.active) return;
    // A previous client may sit in backoff (deactivated, timer pending) or in a terminal state.
    this.clearReconnectTimer();
    this.cancelRefresh();

    const wsUrl = environment.wsUrl;

    this.setState('CONNECTING', true);
    this.reconnectAttempt = 0;
    this.halted = false;
    this.errorHandled = false;
    this.tokenRefreshTried = false;
    this.connectedAt = null;
    this.renewingSession.set(false);

    const config: StompConfig = {
      brokerURL: wsUrl,
      connectHeaders: {},
      heartbeatOutgoing: HEARTBEAT_OUTGOING_MS,
      heartbeatIncoming: HEARTBEAT_INCOMING_MS,
      heartbeatToleranceMultiplier: HEARTBEAT_TOLERANCE_MULTIPLIER,
      // Outgoing PINGs from a Web Worker: a hidden tab throttles setInterval to ~1/min, which would
      // eat the server's 90 s silence limit. stompjs falls back to setInterval by itself when
      // `Worker` does not exist (jsdom/tests). If a CSP is ever introduced it needs
      // `worker-src blob:` (the worker is created from a Blob URL).
      heartbeatStrategy: TickerStrategy.Worker,
      // stompjs' own loop is off: it has no jitter. Reconnects are scheduled in scheduleReconnect().
      reconnectDelay: 0,
      beforeConnect: (client: Client) => {
        this.errorHandled = false; // a new connection attempt starts with a clean slate
        if (this.connectionState() !== 'CONNECTING') this.setState('CONNECTING');
        // Always read the current token so reconnects use the refreshed one
        client.connectHeaders = {
          Authorization: `Bearer ${this.auth.getAccessToken() ?? ''}`,
        };
      },
      onConnect: () => {
        if (this.client !== client) return;
        this.reconnectAttempt = 0;
        // Same session (no end noted since the last onConnect): drop our own handles first.
        // A new session starts empty, the old subscriptions died with the old socket.
        this.resetSubscriptions(this.connectedAt !== null);
        this.connectedAt = Date.now();
        this.renewingSession.set(false);
        this.setState('CONNECTED');
        this.subscribeToUserEvents();
        this.resubscribeExtraTopics();
        this.startPresencePing();
        this._onConnectCallbacks.forEach((cb) => cb());
        const isReconnect = this.hasConnectedOnce;
        this.hasConnectedOnce = true;
        if (isReconnect) {
          // Each consumer on its own: one throwing callback must not starve the others.
          this._onReconnectCallbacks.forEach((cb) => {
            try {
              cb();
            } catch (err) {
              console.error('[WS] onReconnect callback failed:', err);
            }
          });
        }
      },
      onDisconnect: () => {
        if (this.client !== client) return;
        this.noteConnectionEnded();
        this.stopPresencePing();
        this.setState('DISCONNECTED');
      },
      onStompError: (frame) => {
        if (this.client !== client) return;
        console.error(
          '[WS] STOMP error:',
          frame.headers?.['code'] ?? '(no code)',
          frame.headers?.['message'] ?? frame,
        );
        this.stopPresencePing();
        this.errorHandled = true; // the close that follows carries the same code: ignore it
        this.handleStompError(classifyStompError(frame));
      },
      onWebSocketError: (event) => {
        if (this.client !== client) return;
        console.error('[WS] WebSocket error:', event);
        this.noteConnectionEnded();
        this.stopPresencePing();
        this.setState('ERROR');
      },
      onWebSocketClose: (event) => {
        // A late close of a replaced client (logout -> login) must not touch the new one.
        if (this.client !== client) return;
        // A late close of a superseded socket (same client, new attempt already created its
        // socket) must not be applied to the new attempt: neither its reason nor its reconnect.
        const closed = (event as { target?: unknown } | undefined)?.target;
        if (closed && client.webSocket && closed !== client.webSocket) return;
        // FE-182: the ERROR frame was lost, the close reason carries the code. Handled once per
        // connection: an ERROR frame that arrived first already took this path.
        const reasonKind = this.errorHandled ? null : classifyCloseReason(event?.reason);
        if (reasonKind) {
          this.errorHandled = true;
          this.stopPresencePing();
          // OTHER surfaces as ERROR (not DISCONNECTED): the server named a failure, so the banner
          // treats it as an error state, same as the equivalent ERROR frame.
          // TOKEN ends the connection itself (it must see connectedAt for the loop guard).
          if (reasonKind !== 'TOKEN') this.noteConnectionEnded();
          this.handleStompError(reasonKind);
          return;
        }
        this.noteConnectionEnded();
        this.stopPresencePing();
        if (this.halted) return;
        const state = this.connectionState();
        if (state !== 'DISCONNECTED' && state !== 'ERROR') {
          this.setState('DISCONNECTED');
        }
        this.scheduleReconnect();
      },
    };

    const client: Client = new Client(config);
    this.client = client;
    client.activate();
    this.listenForWake();
  }

  disconnect(): void {
    this.clearReconnectTimer();
    this.cancelRefresh();
    this.halted = false;
    this.renewingSession.set(false);
    this.stopPresencePing();
    this.stopListeningForWake();
    if (this.client) {
      this.client.deactivate();
      this.client = null;
    }
    this._extraTopics.clear();
    this.subscriptions.clear();
    this.deduper.clear();
    this.hasConnectedOnce = false;
    this.setState('DISCONNECTED', true);
  }

  /**
   * "Try again" after a terminal rejection: re-reads the profile (role/permissions may have changed;
   * the HTTP layer handles an expired session) and opens a fresh connection. Registered topics are
   * kept.
   */
  resumeAfterRejection(): void {
    if (this.resuming()) return;
    this.resuming.set(true);
    this.http
      .get(`${environment.apiUrl}/users/me`)
      .pipe(take(1))
      .subscribe({
        next: () => {
          this.resuming.set(false);
          this.connect();
        },
        error: () => {
          this.resuming.set(false);
          // A 401 makes the HTTP layer log the user out: do not open a socket for a dead session.
          if (this.auth.isAuthenticated()) this.connect();
        },
      });
  }

  publish(destination: string, body: unknown): void {
    if (!this.client?.connected) return;
    this.client.publish({
      destination,
      body: JSON.stringify(body),
    });
  }

  /**
   * Registers an additional STOMP topic that funnels messages into the shared
   * events$ stream. The topic is stored and automatically re-subscribed after
   * every reconnect, so callers do not need to re-register on reconnect.
   *
   * Call this before or after connect() – if the client is already connected
   * the subscription is activated immediately; otherwise it will be activated
   * on the next onConnect callback.
   *
   * To clean up, call unregisterTopic() when the consuming component is destroyed.
   */
  registerTopic(destination: string): void {
    this._extraTopics.add(destination);
    if (this.client?.connected) {
      this.subscribeOneTopic(destination);
    }
  }

  /**
   * Removes a previously registered extra topic: the STOMP subscription of the current session is
   * cancelled and the topic is not re-subscribed after a reconnect. The core user/tenant
   * subscriptions cannot be removed this way (the call is ignored with a warning).
   */
  unregisterTopic(destination: string): void {
    if (this.coreTopics.has(destination)) {
      console.warn('[WS] unregisterTopic ignored for a core subscription:', destination);
      return;
    }
    this._extraTopics.delete(destination);
    const sub = this.subscriptions.get(destination);
    this.subscriptions.delete(destination);
    try {
      sub?.unsubscribe();
    } catch {
      // the socket is already gone: nothing to cancel
    }
  }

  /**
   * Terminal errors stop the reconnect loop (the server rejected the session for a reason a retry
   * cannot fix); a token error gets one silent renewal (refresh, then reconnect); anything else is a plain drop.
   */
  private handleStompError(kind: WsErrorKind): void {
    if (kind === 'FORBIDDEN') {
      this.halt('FORBIDDEN');
      return;
    }
    if (kind === 'INCOMPLETE') {
      this.noteConnectionEnded();
      this.halt('FORBIDDEN');
      this.auth.endIncompleteSession();
      return;
    }
    if (kind === 'TOKEN') {
      this.noteConnectionEnded();
      if (this.tokenRefreshTried) {
        this.halt('SESSION_EXPIRED');
        return;
      }
      this.tokenRefreshTried = true;
      this.halted = true; // the close that follows must not schedule a plain retry
      this.renewingSession.set(true);
      this.setState('DISCONNECTED'); // the link is dead while the refresh runs
      this.cancelRefresh();
      this.renewSession(0);
      return;
    }
    this.setState('ERROR');
    // The server usually closes the session after ERROR, but nothing guarantees it: do not wait.
    this.scheduleReconnect();
  }

  /**
   * Silent session renewal: wait (jitter first, so a mass close does not become a refresh storm;
   * backoff on later attempts), refresh, then reconnect. The reconnect happens only after a
   * successful refresh. Shared single-flight refresh (AuthService): no second POST /auth/refresh next
   * to the HTTP interceptor's. Cancelled by connect()/disconnect(), so a late answer never touches a
   * new session.
   */
  private renewSession(attempt: number): void {
    const delay = attempt === 0 ? computeTokenReconnectDelay() : computeReconnectDelay(attempt - 1);
    this.renewTimer = setTimeout(() => {
      this.renewTimer = null;
      this.refreshSub = this.auth
        .refresh()
        .pipe(take(1))
        .subscribe({
          next: () => {
            this.refreshSub = null;
            this.halted = false;
            this.scheduleReconnect(0);
          },
          error: (err: unknown) => {
            this.refreshSub = null;
            if (isRefreshTransient(err) && attempt + 1 < MAX_RENEWAL_ATTEMPTS) {
              // The server gave no verdict (network/timeout/408/429/5xx) and AuthService kept the
              // session: show the offline banner, back off and refresh again.
              this.renewingSession.set(false);
              this.setState('ERROR');
              this.renewSession(attempt + 1);
              return;
            }
            // Out of attempts, or a denial: for a denial AuthService has already shown the notice
            // and logged out (isRefreshDenied); after exhausting retries the SESSION_EXPIRED banner
            // is the message and the session is left as it is.
            this.halt('SESSION_EXPIRED');
          },
        });
    }, delay);
  }

  /**
   * Called whenever a connection ends. A connection that lived at least STABLE_CONNECTION_MS earns a
   * fresh refresh budget; the loop guard therefore only ever measures the CURRENT connection.
   */
  private noteConnectionEnded(): void {
    if (this.connectedAt !== null && Date.now() - this.connectedAt >= STABLE_CONNECTION_MS) {
      this.tokenRefreshTried = false;
    }
    this.connectedAt = null;
  }

  private halt(state: 'FORBIDDEN' | 'SESSION_EXPIRED'): void {
    this.halted = true;
    this.renewingSession.set(false);
    this.clearReconnectTimer();
    this.setState(state);
    void this.client?.deactivate();
  }

  /**
   * One timer, one delay function: deactivate the dead client (stompjs would otherwise sit active
   * without a loop) and activate it again after backoff with jitter. `delayOverride` replaces the
   * backoff delay (0 = at once, or the short token-reconnect jitter).
   */
  private scheduleReconnect(delayOverride?: number): void {
    const client = this.client;
    if (!client || this.reconnectTimer !== null) return;
    const delay = delayOverride ?? computeReconnectDelay(this.reconnectAttempt);
    this.reconnectAttempt++;
    const deactivated = client.deactivate();
    this.reconnectTimer = setTimeout(() => {
      this.reconnectTimer = null;
      if (this.client !== client || this.halted) return;
      void deactivated.then(() => {
        if (this.client === client && !this.halted) client.activate();
      });
    }, delay);
  }

  private cancelRefresh(): void {
    this.refreshSub?.unsubscribe();
    this.refreshSub = null;
    if (this.renewTimer !== null) {
      clearTimeout(this.renewTimer);
      this.renewTimer = null;
    }
  }

  private clearReconnectTimer(): void {
    if (this.reconnectTimer !== null) {
      clearTimeout(this.reconnectTimer);
      this.reconnectTimer = null;
    }
  }

  /** Pings now and then every interval; a restart never leaves two timers running. */
  private startPresencePing(): void {
    this.stopPresencePing();
    this.publish(PRESENCE_PING_DESTINATION, {});
    this.pingTimer = setInterval(
      () => this.publish(PRESENCE_PING_DESTINATION, {}),
      PRESENCE_PING_INTERVAL_MS,
    );
  }

  private listenForWake(): void {
    this.stopListeningForWake();
    const onWake = (retry = false) => {
      this.wakeRetries ||= retry;
      if (this.wakeTimer !== null) return;
      this.wakeTimer = setTimeout(() => {
        this.wakeTimer = null;
        const retryNow = this.wakeRetries;
        this.wakeRetries = false;
        // Network back / tab visible during a backoff wait: do not make the agent wait up to 30 s.
        // Terminal states are never retried from here.
        if (retryNow && this.reconnectTimer !== null && !this.halted && !this.isTerminal()) {
          this.clearReconnectTimer();
          this.reconnectAttempt = 0;
          this.scheduleReconnect(0);
        }
        this.publish(PRESENCE_PING_DESTINATION, {});
        this._onWakeCallbacks.forEach((cb) => cb());
      }, WAKE_DEBOUNCE_MS);
    };
    const onVisibility = () => {
      if (document.visibilityState === 'visible') onWake(true);
    };
    const onOnline = () => onWake(true);
    const onFocus = () => onWake();
    document.addEventListener('visibilitychange', onVisibility);
    window.addEventListener('online', onOnline);
    window.addEventListener('focus', onFocus);
    this.removeWakeListeners = () => {
      document.removeEventListener('visibilitychange', onVisibility);
      window.removeEventListener('online', onOnline);
      window.removeEventListener('focus', onFocus);
    };
  }

  private stopListeningForWake(): void {
    this.removeWakeListeners?.();
    this.removeWakeListeners = null;
    if (this.wakeTimer !== null) {
      clearTimeout(this.wakeTimer);
      this.wakeTimer = null;
    }
  }

  private stopPresencePing(): void {
    if (this.pingTimer !== null) {
      clearInterval(this.pingTimer);
      this.pingTimer = null;
    }
  }

  /**
   * ORDER MATTERS: call this BEFORE subscribing in onConnect. STOMP subscription ids restart at
   * `sub-0` on every session, so a handle from the previous session must never be unsubscribed
   * after the new session already subscribed (it would cancel the new one). `unsubscribe` is true
   * only for a second onConnect inside the same session.
   */
  private resetSubscriptions(unsubscribe: boolean): void {
    if (unsubscribe) {
      for (const sub of this.subscriptions.values()) {
        try {
          sub.unsubscribe();
        } catch {
          // the socket is already gone: nothing to cancel
        }
      }
    }
    this.subscriptions.clear();
  }

  /** Subscribes once per destination and session; a repeated call is a no-op. */
  private subscribeOnce(destination: string): void {
    if (!this.client?.connected || this.subscriptions.has(destination)) return;
    this.subscriptions.set(
      destination,
      this.client.subscribe(destination, (message) => this.handleMessage(message)),
    );
  }

  private handleMessage(message: IMessage): void {
    let event: WsEvent;
    try {
      event = JSON.parse(message.body) as WsEvent;
    } catch {
      return; // ignore unparseable frames
    }
    const key = wsEventDedupeKey(event);
    if (key !== null && this.deduper.isDuplicate(key)) return;
    this._events$.next(event);
  }

  private subscribeOneTopic(destination: string): void {
    this.subscribeOnce(destination);
  }

  private resubscribeExtraTopics(): void {
    for (const dest of this._extraTopics) {
      this.subscribeOnce(dest);
    }
  }

  private subscribeToUserEvents(): void {
    // Unicast: events targeted at this specific user
    const userId = this.auth.currentUserId();
    this.coreTopics.clear();
    if (userId) {
      this.subscribeCore(`/topic/user/${userId}/events`);
    }

    const tenantId = this.auth.currentTenantId();
    if (!tenantId) return;

    // Waiting-contacts snapshot of the tenant (QUEUE_UPDATE), for every role (BE-235).
    this.subscribeCore(`/topic/tenant/${tenantId}/queue`);

    // SUPERVISOR/ADMIN only (BE-235): the server rejects an AGENT's SUBSCRIBE with WS_FORBIDDEN,
    // which would end the whole session. An unknown role does not subscribe.
    const role = this.auth.currentRole();
    if (role === 'SUPERVISOR' || role === 'ADMIN') {
      this.subscribeCore(`/topic/tenant/${tenantId}/agents`);
    }
  }

  private subscribeCore(destination: string): void {
    this.coreTopics.add(destination);
    this.subscribeOnce(destination);
  }

  /**
   * Single writer of `connectionState`; keeps the debounced `displayState` (see
   * RECONNECT_NOTICE_DELAY_MS) in step. `immediate` skips the debounce (logout, new connect()).
   */
  private setState(state: WsConnectionState, immediate = false): void {
    this.connectionState.set(state);
    const transient = state === 'DISCONNECTED' || state === 'ERROR' || state === 'CONNECTING';
    if (!immediate && transient && this._displayState() === 'CONNECTED') {
      this.displayTimer ??= setTimeout(() => {
        this.displayTimer = null;
        this._displayState.set(this.connectionState());
      }, RECONNECT_NOTICE_DELAY_MS);
      return;
    }
    if (this.displayTimer !== null) {
      clearTimeout(this.displayTimer);
      this.displayTimer = null;
    }
    this._displayState.set(state);
  }
}
