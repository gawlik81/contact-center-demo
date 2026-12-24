// Copied from frontend/src/app/features/agent/models/callback.model.ts (types and status guard;
// the web badge classes are not used on mobile).

/** Closed set of callback statuses written by the backend (V154/DB-105 CHECK constraint). */
export const CALLBACK_STATUSES = [
  'PENDING',
  'PROCESSING',
  'COMPLETED',
  'CANCELLED',
  'FAILED',
] as const;

export type CallbackStatus = (typeof CALLBACK_STATUSES)[number];

/** Status as received from the API: a known {@link CallbackStatus} or any newer string. */
export type CallbackStatusWire = CallbackStatus | (string & {});

export function isCallbackStatus(value: unknown): value is CallbackStatus {
  return typeof value === 'string' && (CALLBACK_STATUSES as readonly string[]).includes(value);
}

/** The only status that accepts edit/cancel/reschedule (backend answers 409 otherwise). */
export function isCallbackEditable(status: CallbackStatusWire): boolean {
  return status === 'PENDING';
}

export interface CallbackListItem {
  callbackId: string;
  phone: string;
  firstName?: string;
  lastName?: string;
  scheduledAt: string; // ISO 8601
  notes?: string;
  status: CallbackStatusWire;
  agentId?: string;
  agentName?: string;
}

export interface RescheduleCallbackRequest {
  scheduledAt: string; // ISO 8601
  notes?: string;
}

export interface CreateInboundCallbackRequest {
  phone: string;
  firstName?: string;
  lastName?: string;
  scheduledAt: string; // ISO 8601
  notes?: string;
}
