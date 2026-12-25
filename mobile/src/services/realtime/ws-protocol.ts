// The STOMP contract of `/ws-native` as the web client uses it
// (frontend/src/app/core/services/websocket.service.ts): the same timings, error codes and event
// dedupe, so the server sees the same client behaviour from both apps.

import type { WsEvent } from '@/shared/models';
import { parseServerInstant, type ServerInstant } from '@/shared/time/server-instant';

/** The plain WebSocket + STOMP endpoint (no SockJS); same as the web app. */
export const WS_PATH = '/ws-native';

/**
 * Presence ping (BE-210): `SEND /app/ping` right after every connect and then at this interval,
 * while the app is in the foreground. The backend marks an agent OFFLINE after 90 s without one.
 */
export const PRESENCE_PING_INTERVAL_MS = 30_000;
export const PRESENCE_PING_DESTINATION = '/app/ping';

/** Reconnect backoff (FE-155/FE-169): 1 s, 2 s, 4 s … capped at 30 s, with equal jitter. */
export const RECONNECT_BASE_DELAY_MS = 1_000;
export const RECONNECT_MAX_DELAY_MS = 30_000;

/** Delay before reconnect attempt `attempt` (0-based): exponential, capped, "equal jitter". */
export function computeReconnectDelay(attempt: number, random: () => number = Math.random): number {
  const ceiling = Math.min(RECONNECT_MAX_DELAY_MS, RECONNECT_BASE_DELAY_MS * 2 ** attempt);
  return Math.round(ceiling / 2 + random() * (ceiling / 2));
}

/**
 * STOMP heartbeats (FE-155, BE-274): the server answers `heart-beat:10000,30000` and closes a
 * session after 90 s of silence. The client pings every 30 s and drops a link without server
 * frames for 3 x 10 s (then the normal reconnect path runs).
 */
export const HEARTBEAT_OUTGOING_MS = 30_000;
export const HEARTBEAT_INCOMING_MS = 10_000;
export const HEARTBEAT_TOLERANCE_MULTIPLIER = 3;

/** A short drop does not flash the "reconnecting" state on screen (FE-155). */
export const RECONNECT_NOTICE_DELAY_MS = 1_500;

/** After a token close the reconnect is spread over [0, 3 s): no storm after a mass close. */
export const TOKEN_RECONNECT_JITTER_MS = 3_000;

export function computeTokenReconnectDelay(random: () => number = Math.random): number {
  return Math.round(random() * TOKEN_RECONNECT_JITTER_MS);
}

/** A connection must have lived this long for the next token ERROR to earn a new refresh. */
export const STABLE_CONNECTION_MS = 30_000;

/** Consecutive transient failures of the session renewal before giving up (SESSION_EXPIRED). */
export const MAX_RENEWAL_ATTEMPTS = 5;

/**
 * Terminal STOMP ERROR classes (BE-229 / BE-236): only the native `code` header decides.
 *  - FORBIDDEN (`WS_FORBIDDEN`): a retry would be rejected again; reconnecting stops.
 *  - TOKEN (`WS_TOKEN_EXPIRED|INVALID|MISSING`): one refresh through the session, then reconnect.
 *  - INCOMPLETE (`AUTH_INCOMPLETE`): a pending token; refreshing cannot fix it, no reconnect.
 *  - OTHER (`WS_NO_SESSION`, `WS_INTERNAL`, unknown, none): plain reconnect with backoff.
 */
export type WsErrorKind = 'FORBIDDEN' | 'TOKEN' | 'INCOMPLETE' | 'OTHER';

const WS_ERROR_CODE_KIND: Readonly<Record<string, WsErrorKind>> = {
  WS_FORBIDDEN: 'FORBIDDEN',
  WS_TOKEN_EXPIRED: 'TOKEN',
  WS_TOKEN_INVALID: 'TOKEN',
  WS_TOKEN_MISSING: 'TOKEN',
  AUTH_INCOMPLETE: 'INCOMPLETE',
  WS_NO_SESSION: 'OTHER',
  WS_INTERNAL: 'OTHER',
};

function kindOfCode(code: string): WsErrorKind | null {
  return Object.hasOwn(WS_ERROR_CODE_KIND, code) ? WS_ERROR_CODE_KIND[code]! : null;
}

/** Class of an ERROR frame; the `message` text is never read. Unknown codes are transient. */
export function classifyStompError(frame: { headers?: Record<string, string> }): WsErrorKind {
  const code = frame.headers?.code;
  return (code && kindOfCode(code)) || 'OTHER';
}

/**
 * FE-182 (BE-268): when the ERROR frame is lost the close `reason` carries the same code. Only an
 * exact known code counts; anything else keeps the plain-drop path.
 */
export function classifyCloseReason(reason: string | null | undefined): WsErrorKind | null {
  const code = reason?.trim();
  return code ? kindOfCode(code) : null;
}

/** Dedupe of events with a stable key (a reconnect can deliver the same event twice). */
export const DEDUPE_MAX_ENTRIES = 500;
export const DEDUPE_WINDOW_MS = 5 * 60 * 1000;

/**
 * Stable key of an event, or null (consumers are idempotent then). AGENT_STATUS_CHANGED: agent +
 * status + `statusSince` (epoch ms) + `reason`; CONTACT_MESSAGE_RECEIVED: `messageId`.
 */
export function wsEventDedupeKey(event: WsEvent): string | null {
  const p = event.payload as Record<string, unknown> | null | undefined;
  if (!p || typeof p !== 'object') return null;
  if (event.eventType === 'CONTACT_MESSAGE_RECEIVED') {
    return typeof p.messageId === 'string' && p.messageId ? `cmr:${p.messageId}` : null;
  }
  if (event.eventType === 'AGENT_STATUS_CHANGED') {
    const { agentId, status, statusSince } = p;
    const reason = typeof p.reason === 'string' ? p.reason : '';
    const sinceMs = parseServerInstant(statusSince as ServerInstant | null | undefined);
    return typeof agentId === 'string' && typeof status === 'string' && sinceMs !== null
      ? `asc:${agentId}:${status}:${sinceMs}:${reason}`
      : null;
  }
  return null;
}

/** Remembers recently seen keys (insertion order: the oldest is evicted first). */
export class EventDeduper {
  private readonly seen = new Map<string, number>();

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
 * A STOMP MESSAGE body as an event, or null when it is not one (unparseable JSON, no `eventType`).
 * Unknown event types and extra fields pass through: consumers pick what they know.
 */
export function parseWsEvent(body: string): WsEvent | null {
  let value: unknown;
  try {
    value = JSON.parse(body);
  } catch {
    return null;
  }
  if (typeof value !== 'object' || value === null) return null;
  const eventType = (value as { eventType?: unknown }).eventType;
  return typeof eventType === 'string' && eventType !== '' ? (value as WsEvent) : null;
}

/** `ws(s)://<api origin>/ws-native` from the API origin (`http` -> `ws`, `https` -> `wss`). */
export function wsUrlOf(apiBaseUrl: string): string {
  const url = apiBaseUrl.replace(/\/+$/, '');
  if (url.startsWith('https://')) return `wss://${url.slice('https://'.length)}${WS_PATH}`;
  if (url.startsWith('http://')) return `ws://${url.slice('http://'.length)}${WS_PATH}`;
  throw new Error('The API address must start with http:// or https://');
}

/** The only topic an AGENT subscribes to (`/agents` and `/supervisor` are rejected, BE-235). */
export function userEventsTopic(userId: string): string {
  return `/topic/user/${userId}/events`;
}
