import { HttpError, InvalidResponseError, type HttpClient } from '@/services/api';
import { parseServerInstant } from '@/shared/time/server-instant';

import type {
  CallbackRequest,
  DispositionOption,
  DispositionRequest,
  DispositionTone,
  PendingAcw,
  ScheduledCallback,
} from './contact-types';

/**
 * Contact calls of the after-contact work (MOB-009), always through the signed-in client
 * (`session.client`: token, refresh on 401, the session's error handling). Paths carry only the
 * contact UUID; notes and phone numbers travel in the body, which the HTTP client never puts into
 * its errors, and nothing here is logged.
 */

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** Contact ids are UUIDs; anything else is never put into a path. */
export function isContactId(value: string): boolean {
  return UUID.test(value);
}

/** BE-374: `error` code of the 409 returned when notes are written to an anonymised contact. */
export const CONTACT_ANONYMIZED = 'CONTACT_ANONYMIZED';

/**
 * The GDPR 409 (not a race): the customer was anonymised, so the backend refuses non-empty notes;
 * a disposition without notes is accepted. The code is the `error` property of the problem body
 * (`InvalidOperationException` mapping), not `code`.
 */
export function isContactAnonymized(error: unknown): boolean {
  return (
    error instanceof HttpError &&
    error.status === 409 &&
    (error.problem?.error === CONTACT_ANONYMIZED || error.problem?.code === CONTACT_ANONYMIZED)
  );
}

/**
 * `GET /api/agent/me/active-contacts`: the phone contacts waiting for their disposition (phase
 * WRAP_UP), in the backend's order. The other phases (ringing, in progress) belong to MOB-011.
 * The backend lists ACW only inside its wrap-up window (default 12 h).
 */
export async function getPendingAcw(client: HttpClient, signal?: AbortSignal) {
  const body = await client.get<unknown>('/api/agent/me/active-contacts', { signal });
  const list = parsePendingAcwList(body);
  if (list === null) {
    throw new InvalidResponseError('GET', '/api/agent/me/active-contacts', 200);
  }
  return list;
}

/** `GET /api/contacts/{id}/available-dispositions`: campaign set, else queue set, else system. */
export async function getAvailableDispositions(
  client: HttpClient,
  contactId: string,
  signal?: AbortSignal,
): Promise<DispositionOption[]> {
  const path = `/api/contacts/${contactPath(contactId)}/available-dispositions`;
  const options = parseDispositionOptions(await client.get<unknown>(path, { signal }));
  // The backend never answers an empty list (it falls back to the system defaults).
  if (options === null || options.length === 0) throw new InvalidResponseError('GET', path, 200);
  return options;
}

/** `PATCH /api/contacts/{id}/disposition`. 409: active, foreign or anonymised (notes) contact. */
export async function setDisposition(
  client: HttpClient,
  contactId: string,
  request: DispositionRequest,
): Promise<void> {
  await client.request<unknown>('PATCH', `/api/contacts/${contactPath(contactId)}/disposition`, {
    body: request,
  });
}

/**
 * `POST /api/contacts/{id}/callback` (BE-040): a callback tied to the contact, for this agent. 422
 * when `scheduledAt` is not in the future, 403 for another agent's call, 404 for no such contact.
 */
export async function scheduleCallback(
  client: HttpClient,
  contactId: string,
  request: CallbackRequest,
): Promise<ScheduledCallback> {
  const path = `/api/contacts/${contactPath(contactId)}/callback`;
  const callback = parseScheduledCallback(await client.post<unknown>(path, request));
  if (callback === null) throw new InvalidResponseError('POST', path, 201);
  return callback;
}

/** Callback statuses (backend `ScheduledCallback`, V154) after which the customer is not called. */
const ENDED_UNCALLED: ReadonlySet<string> = new Set(['CANCELLED', 'FAILED']);

/**
 * `GET /api/contacts/{id}/related`: the callback already scheduled FROM this contact (item type
 * CALLBACK, relation CHILD, newest first), or null. `POST .../callback` has no idempotency, so
 * the ACW save asks this before every POST: an earlier attempt whose answer was lost (timeout,
 * network, 5xx) or one made before the app was killed must not end in a second callback.
 * CANCELLED and FAILED callbacks will never call the customer, so they do not count and the agent
 * may plan a new one (owner decision 2026-12-26). Any other status, also one this app does not
 * know yet, counts as already scheduled (in doubt, no second callback). The backend
 * answers an agent's foreign contact with an empty list (BE-315).
 */
export async function findScheduledCallback(
  client: HttpClient,
  contactId: string,
  signal?: AbortSignal,
): Promise<ScheduledCallback | null> {
  const path = `/api/contacts/${contactPath(contactId)}/related`;
  const body = await client.get<unknown>(path, { signal });
  if (!Array.isArray(body)) throw new InvalidResponseError('GET', path, 200);
  for (const value of body) {
    const raw = record(value);
    if (!raw || raw.itemType !== 'CALLBACK' || raw.relationType !== 'CHILD') continue;
    if (typeof raw.callbackStatus === 'string' && ENDED_UNCALLED.has(raw.callbackStatus)) continue;
    const callback = parseScheduledCallback(raw);
    if (callback !== null) return callback;
  }
  return null;
}

function contactPath(contactId: string): string {
  if (!isContactId(contactId)) throw new TypeError('Contact id must be a UUID');
  return contactId;
}

// --- Parsing (the server is trusted for the meaning, not for the shape) ------------------------

/** WRAP_UP phone contacts of the list, or null when the body is not a list. */
export function parsePendingAcwList(body: unknown): PendingAcw[] | null {
  if (!Array.isArray(body)) return null;
  const seen = new Set<string>();
  const result: PendingAcw[] = [];
  for (const value of body) {
    const acw = parsePendingAcw(value);
    if (acw === null || seen.has(acw.contactId)) continue;
    seen.add(acw.contactId);
    result.push(acw);
  }
  return result;
}

function parsePendingAcw(value: unknown): PendingAcw | null {
  const raw = record(value);
  if (!raw || raw.phase !== 'WRAP_UP') return null;
  const contactId = text(raw.contactId);
  // ACW is listed for phone contacts only (BE-157); anything else is not a call to wrap up here.
  if (contactId === null || !isContactId(contactId) || raw.channel !== 'PHONE') return null;
  const direction =
    raw.direction === 'INBOUND' || raw.direction === 'OUTBOUND' ? raw.direction : null;
  return {
    contactId,
    customerName: text(raw.customerName),
    customerIdentifier: text(raw.customerIdentifier),
    queueName: text(raw.queueName),
    direction,
    wrapUpStartedAt: instantMs(raw.wrapUpStartedAt) ?? instantMs(raw.endedAt),
  };
}

const TONES: ReadonlySet<string> = new Set<DispositionTone>([
  'positive',
  'negative',
  'warning',
  'neutral',
]);

/** Options of the list (duplicates and entries without a code dropped), or null for a non-list. */
export function parseDispositionOptions(body: unknown): DispositionOption[] | null {
  if (!Array.isArray(body)) return null;
  const seen = new Set<string>();
  const result: DispositionOption[] = [];
  for (const value of body) {
    const raw = record(value);
    const code = raw ? text(raw.dispositionCode) : null;
    if (!raw || code === null || seen.has(code)) continue;
    seen.add(code);
    const tone = typeof raw.tone === 'string' && TONES.has(raw.tone) ? raw.tone : 'neutral';
    result.push({ code, label: text(raw.label) ?? code, tone: tone as DispositionTone });
  }
  return result;
}

function parseScheduledCallback(body: unknown): ScheduledCallback | null {
  const raw = record(body);
  const callbackId = raw ? text(raw.callbackId) : null;
  const scheduledAt = raw ? instantMs(raw.scheduledAt) : null;
  if (callbackId === null || scheduledAt === null) return null;
  return { callbackId, scheduledAt, phone: text(raw?.phone) };
}

function record(value: unknown): Record<string, unknown> | null {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : null;
}

/** A non-blank string, trimmed; else null. */
function text(value: unknown): string | null {
  if (typeof value !== 'string') return null;
  const trimmed = value.trim();
  return trimmed === '' ? null : trimmed;
}

function instantMs(value: unknown): number | null {
  return typeof value === 'string' || typeof value === 'number' ? parseServerInstant(value) : null;
}
