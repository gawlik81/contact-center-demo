// Copied from frontend/src/app/core/models/contact.model.ts, features/agent/models/active-contact.model.ts
// and features/agent/models/contact-tab.model.ts (types used by agent flows only).

export type ContactType = 'PHONE' | 'EMAIL' | 'SOCIAL';
export type CallDirection = 'INBOUND' | 'OUTBOUND';

export interface ContactResponse {
  contactId: string;
  tenantId: string;
  customerId: string | null;
  agentId: string;
  agentName: string | null;
  queueId?: string;
  campaignId?: string;
  channel: 'PHONE' | 'EMAIL' | 'SOCIAL';
  status:
    | 'IVR'
    | 'QUEUED'
    | 'ACTIVE'
    | 'ON_HOLD'
    | 'COMPLETED'
    | 'ABANDONED'
    | 'FAILED'
    | 'TRANSFERRED'
    | (string & {});
  direction: 'INBOUND' | 'OUTBOUND' | (string & {});
  remoteAddress?: string;
  startedAt: string;
  answeredAt?: string;
  endedAt: string | null;
  durationSeconds?: number;
  dispositionCode: string | null;
  dispositionLabel: string | null;
  notes?: string | null;
  recordingUrl?: string | null;
  callbackId?: string | null;
}

export interface SetDispositionRequest {
  dispositionCode: string;
  notes: string;
}

/** Derived by the backend (BE-157): where in its life the contact is for this agent. */
export type ContactPhase = 'RINGING' | 'IN_PROGRESS' | 'WRAP_UP';

/** Element of `GET /api/agent/me/active-contacts` (instants are ISO-8601 strings). */
export interface ActiveContactResponse {
  contactId: string;
  /** PHONE / EMAIL / SOCIAL (SOCIAL_* family collapsed by the backend). */
  channel: string;
  direction?: string | null;
  /** Raw status: ASSIGNED / ACTIVE / ON_HOLD / COMPLETED. */
  status: string;
  phase: ContactPhase;
  assignedAt?: string | null;
  startedAt?: string | null;
  endedAt?: string | null;
  /** Only for WRAP_UP: the moment ACW began (equals endedAt). */
  wrapUpStartedAt?: string | null;
  customerId?: string | null;
  customerIdentifier: string;
  customerName?: string | null;
  queueId?: string | null;
  queueName?: string | null;
  subject?: string | null;
  /** True only when this agent has confirmed an answer of this voice contact. */
  answeredByAgent?: boolean;
}
