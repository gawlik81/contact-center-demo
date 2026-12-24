import type { ServerInstant } from '@/shared/models';

import type {
  ContactChannel,
  ContactDirection,
  ContactHistoryEntry,
  ContactHistoryPage,
  ContactStatus,
  Customer,
} from './customer-types';

/**
 * Runtime-tolerant parsing of the customer endpoints (MOB-008). The server is trusted for the
 * meaning, not for the shape: a field with a wrong type becomes null (or is left out of a list),
 * an unknown enum value becomes `OTHER`, an element without an id is skipped. Only a body that is
 * not the expected object at all returns null (the caller turns it into an InvalidResponseError).
 * Personal data is copied field by field: nothing else of the body is kept.
 */

/** A customer, or null when the value has no usable `customerId`. */
export function parseCustomer(value: unknown): Customer | null {
  const raw = record(value);
  const customerId = raw ? text(raw.customerId) : null;
  if (!raw || customerId === null) return null;
  return {
    customerId,
    firstName: text(raw.firstName),
    lastName: text(raw.lastName),
    externalId: text(raw.externalId),
    phones: texts(raw.phone),
    emails: texts(raw.email),
    lastContactAt: instant(raw.lastContactAt),
  };
}

/** Customers of a `PagedResponse` body, or null when the body has no `content` list. */
export function parseCustomerList(body: unknown): Customer[] | null {
  const content = record(body)?.content;
  if (!Array.isArray(content)) return null;
  return uniqueBy(
    content.map(parseCustomer).filter((c): c is Customer => c !== null),
    (c) => c.customerId,
  );
}

const CHANNELS: ReadonlySet<string> = new Set<ContactChannel>([
  'PHONE',
  'EMAIL',
  'CHAT',
  'SOCIAL_FACEBOOK',
  'SOCIAL_INSTAGRAM',
  'SOCIAL_WHATSAPP',
]);

const STATUSES: ReadonlySet<string> = new Set<ContactStatus>([
  'IVR',
  'QUEUED',
  'ASSIGNED',
  'ACTIVE',
  'ON_HOLD',
  'COMPLETED',
  'ABANDONED',
  'ERROR',
  'NOT_REACHED',
  'TRANSFERRED',
]);

export function parseContactChannel(value: unknown): ContactChannel {
  const raw = text(value)?.toUpperCase() ?? null;
  if (raw === null) return 'OTHER';
  if (CHANNELS.has(raw)) return raw as ContactChannel;
  return raw === 'SOCIAL' || raw.startsWith('SOCIAL_') ? 'SOCIAL' : 'OTHER';
}

export function parseContactStatus(value: unknown): ContactStatus {
  const raw = text(value)?.toUpperCase() ?? null;
  return raw !== null && STATUSES.has(raw) ? (raw as ContactStatus) : 'OTHER';
}

function parseDirection(value: unknown): ContactDirection | null {
  const raw = text(value)?.toUpperCase() ?? null;
  return raw === 'INBOUND' || raw === 'OUTBOUND' ? raw : null;
}

/** A history entry, or null when the value has no usable `contactId`. */
export function parseContactHistoryEntry(value: unknown): ContactHistoryEntry | null {
  const raw = record(value);
  const contactId = raw ? text(raw.contactId) : null;
  if (!raw || contactId === null) return null;
  const duration = raw.durationSeconds;
  return {
    contactId,
    channel: parseContactChannel(raw.channel),
    direction: parseDirection(raw.direction),
    status: parseContactStatus(raw.status),
    startedAt: instant(raw.startedAt),
    endedAt: instant(raw.endedAt),
    durationSeconds:
      typeof duration === 'number' && Number.isFinite(duration) && duration >= 0 ? duration : null,
    agentName: text(raw.agentName),
    dispositionCode: text(raw.dispositionCode),
    dispositionLabel: text(raw.dispositionLabel),
    notes: text(raw.notes),
  };
}

/**
 * A page of the contact history, or null when the body has no `content` list. `last` comes from
 * the body; when it is missing or not a boolean, a page shorter than `requestedSize` (or empty) is
 * the last one.
 */
export function parseContactHistoryPage(
  body: unknown,
  requestedSize: number,
): ContactHistoryPage | null {
  const raw = record(body);
  const content = raw?.content;
  if (!raw || !Array.isArray(content)) return null;
  const items = content
    .map(parseContactHistoryEntry)
    .filter((entry): entry is ContactHistoryEntry => entry !== null);
  const last =
    content.length === 0 ||
    (typeof raw.last === 'boolean' ? raw.last : content.length < requestedSize);
  const total = raw.totalElements;
  return {
    items,
    last,
    totalElements:
      typeof total === 'number' && Number.isInteger(total) && total >= 0 ? total : null,
  };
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

function texts(value: unknown): string[] {
  if (!Array.isArray(value)) return [];
  return [...new Set(value.map(text).filter((v): v is string => v !== null))];
}

/**
 * A server instant as sent (ISO-8601 string, or a legacy epoch-seconds number), else null. Not
 * converted here: screens format it with the ServerInstant helpers, never with `new Date(x)`.
 */
function instant(value: unknown): ServerInstant | null {
  if (typeof value === 'number') return Number.isFinite(value) ? value : null;
  return text(value);
}

function uniqueBy<T>(items: T[], key: (item: T) => string): T[] {
  const seen = new Set<string>();
  return items.filter((item) => {
    const k = key(item);
    if (seen.has(k)) return false;
    seen.add(k);
    return true;
  });
}
