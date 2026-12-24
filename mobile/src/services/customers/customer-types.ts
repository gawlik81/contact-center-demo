import type { ServerInstant } from '@/shared/models';

/**
 * What the app keeps of a customer (MOB-008). Personal data: memory only (R36-05), never logged,
 * persisted or put into a route URL. Built by `customer-parsing.ts` from:
 * - `GET /api/customers?q=` (`PagedResponse<CustomerResponse>`; the app drops the administrative
 *   fields the agent list still sends: tenantId, customFields, gdprConsent, source, deleted,
 *   createdAt, updatedAt),
 * - `GET /api/customers/{id}` (`AgentCustomerResponse` for AGENT, BE-363; customFields dropped).
 *
 * The backend omits null fields (`default-property-inclusion: non_null`), so every optional field
 * here is null when the server did not send it.
 */
export interface Customer {
  customerId: string;
  /** Null for customers created from an unknown caller or an e-mail sender. */
  firstName: string | null;
  lastName: string | null;
  externalId: string | null;
  /** E.164 as stored by the backend; empty when there are none. */
  phones: readonly string[];
  emails: readonly string[];
  /** Last finished contact; null when the customer has none. */
  lastContactAt: ServerInstant | null;
}

/**
 * Channels of `contact.channel`: the V025 CHECK (PHONE, EMAIL, SOCIAL_*), plus CHAT, which backend
 * queries already expect (V148).
 */
export type ContactChannel =
  | 'PHONE'
  | 'EMAIL'
  | 'CHAT'
  | 'SOCIAL_FACEBOOK'
  | 'SOCIAL_INSTAGRAM'
  | 'SOCIAL_WHATSAPP'
  /** Another `SOCIAL_*` network than the ones above. */
  | 'SOCIAL'
  /** A channel this app version does not know. */
  | 'OTHER';

export type ContactDirection = 'INBOUND' | 'OUTBOUND';

/** Values of `contact.status` (V073 CHECK); `OTHER` for one this app version does not know. */
export type ContactStatus =
  | 'IVR'
  | 'QUEUED'
  | 'ASSIGNED'
  | 'ACTIVE'
  | 'ON_HOLD'
  | 'COMPLETED'
  | 'ABANDONED'
  | 'ERROR'
  | 'NOT_REACHED'
  | 'TRANSFERRED'
  | 'OTHER';

/**
 * One contact of `GET /api/contacts/customer/{customerId}` (`ContactResponse`). Kept: what the
 * customer card shows. Dropped: ids of tenant / agent / queue / campaign / callback,
 * `remoteAddress`, `recordingUrl` (recordings are out of scope), `channelMetadata`, queue times.
 */
export interface ContactHistoryEntry {
  contactId: string;
  channel: ContactChannel;
  /** Null when missing or unknown. */
  direction: ContactDirection | null;
  status: ContactStatus;
  /** Sort key of the history (newest first). */
  startedAt: ServerInstant | null;
  /** Null while the contact is still open. */
  endedAt: ServerInstant | null;
  durationSeconds: number | null;
  agentName: string | null;
  dispositionCode: string | null;
  /** Readable label of the code (campaign or tenant dispositions); null when none resolves. */
  dispositionLabel: string | null;
  notes: string | null;
}

/** One page of the contact history. */
export interface ContactHistoryPage {
  items: readonly ContactHistoryEntry[];
  /** No page after this one. */
  last: boolean;
  totalElements: number | null;
}
