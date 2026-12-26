/**
 * Shapes of the after-contact work (ACW, MOB-009) as the app keeps them, parsed from:
 * - `GET /api/agent/me/active-contacts` (backend `ActiveContactResponse`, BE-157),
 * - `GET /api/contacts/{id}/available-dispositions` (`AvailableDispositionDto`, BE-094),
 * - `POST /api/contacts/{id}/callback` (`ScheduledCallbackResponse`, BE-040),
 * - `GET /api/contacts/{id}/related` (`RelatedItem`, CALLBACK / CHILD only).
 * Instants are kept as epoch ms (parsed with the ServerInstant helpers), never as `new Date(x)`.
 */

/** A phone contact of the agent that ended without a disposition (`phase` WRAP_UP). */
export interface PendingAcw {
  contactId: string;
  /** Customer name, else the remote number (backend fallback); null when neither is known. */
  customerName: string | null;
  /** Remote party (`remote_address`), the phone number of a PHONE contact. */
  customerIdentifier: string | null;
  /** Queue name; null when unknown (the backend sends ""). */
  queueName: string | null;
  direction: 'INBOUND' | 'OUTBOUND' | null;
  /** Epoch ms when the call ended (ACW began); null when not sent. */
  wrapUpStartedAt: number | null;
}

/** Colour family of a disposition (web `DispositionToneApi`); unknown values become `neutral`. */
export type DispositionTone = 'positive' | 'negative' | 'warning' | 'neutral';

/** One code the agent may choose for a contact (campaign set, queue set or system defaults). */
export interface DispositionOption {
  code: string;
  /** Label as configured by the supervisor (shown as is, like in the web app). */
  label: string;
  tone: DispositionTone;
}

/** `PATCH /api/contacts/{id}/disposition` body (backend `DispositionRequest`). */
export interface DispositionRequest {
  /** Required, at most 50 characters (backend validation). */
  dispositionCode: string;
  /** Optional, the backend allows 5000; the app (like the web form) at most 1000. */
  notes: string;
}

/** `POST /api/contacts/{id}/callback` body (backend `CreateInboundCallbackRequest`). */
export interface CallbackRequest {
  phone: string;
  /** ISO-8601 instant in UTC; must be in the future (`@Future`, else 422). */
  scheduledAt: string;
}

/** A callback on the server (created by this save or found scheduled from the contact). */
export interface ScheduledCallback {
  callbackId: string;
  /** Epoch ms of the planned call. */
  scheduledAt: number;
  /** The number it calls, as stored (null when the answer has none). */
  phone: string | null;
}
