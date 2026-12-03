/**
 * Closed set of callback statuses written by the backend (V154/DB-105 CHECK constraint).
 * `FAILED` is set by the reaper/executor (BE-237). The set is not exhaustive on the wire:
 * use {@link isCallbackStatus} before treating an arbitrary string as a known status.
 */
export const CALLBACK_STATUSES = [
  'PENDING',
  'PROCESSING',
  'COMPLETED',
  'CANCELLED',
  'FAILED',
] as const;

export type CallbackStatus = (typeof CALLBACK_STATUSES)[number];

/**
 * Status as received from the API: a known {@link CallbackStatus} or any other string the
 * backend may start sending. `(string & {})` keeps autocomplete for the known literals.
 */
export type CallbackStatusWire = CallbackStatus | (string & {});

export function isCallbackStatus(value: unknown): value is CallbackStatus {
  return typeof value === 'string' && (CALLBACK_STATUSES as readonly string[]).includes(value);
}

export type CallbackBadgeClass =
  | 'badge--blue'
  | 'badge--orange'
  | 'badge--green'
  | 'badge--grey'
  | 'badge--red';

const CALLBACK_STATUS_BADGE_CLASS: Record<CallbackStatus, CallbackBadgeClass> = {
  PENDING: 'badge--blue',
  PROCESSING: 'badge--orange',
  COMPLETED: 'badge--green',
  CANCELLED: 'badge--grey',
  FAILED: 'badge--red',
};

/** The only status that accepts edit/cancel/reschedule (backend answers 409 otherwise). */
const EDITABLE_CALLBACK_STATUS: CallbackStatus = 'PENDING';

export function isCallbackEditable(status: CallbackStatusWire): boolean {
  return status === EDITABLE_CALLBACK_STATUS;
}

/**
 * Human-readable status: the translated label for a known status, the raw value otherwise.
 * Labels live under the shared `common.callbackStatus.*` i18n namespace.
 */
export function callbackStatusLabel(
  status: CallbackStatusWire,
  translate: (key: string) => string,
): string {
  return isCallbackStatus(status) ? translate(`common.callbackStatus.${status}`) : status;
}

/** Badge modifier for a status; unknown values fall back to the neutral grey badge. */
export function callbackStatusBadgeClass(status: CallbackStatusWire): CallbackBadgeClass {
  return isCallbackStatus(status) ? CALLBACK_STATUS_BADGE_CLASS[status] : 'badge--grey';
}

export interface RescheduleCallbackRequest {
  scheduledAt: string; // ISO 8601
  notes?: string;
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

export interface CallbackListParams {
  status?: CallbackStatus | null;
  sortDir?: 'ASC' | 'DESC';
  page?: number;
  size?: number;
  agentId?: string | null;
}

export interface UpdateCallbackRequest {
  phone?: string;
  firstName?: string;
  lastName?: string;
  scheduledAt?: string;
  notes?: string;
  agentId?: string | null;
}

export interface CreateInboundCallbackRequest {
  phone: string;
  firstName?: string;
  lastName?: string;
  scheduledAt: string; // ISO 8601
  notes?: string;
}

export interface ScheduledCallbackDto {
  callbackId: string;
  phone: string;
  firstName?: string;
  lastName?: string;
  scheduledAt: string;
  notes?: string;
  status: CallbackStatusWire;
  sourceType: 'CAMPAIGN_CALLBACK' | 'INBOUND_CALLBACK' | 'OUTBOUND_CALLBACK';
  agentId?: string;
}
