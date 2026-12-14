/**
 * Date values copied from the backend golden files (source of truth for the WS wire format):
 * backend/app/src/test/resources/golden/websocket/*.json. Spec-only; keep in sync by hand when
 * the golden files change. Seconds are JSON numbers with 9 decimals on the wire.
 */
export const GOLDEN = {
  /** Every event's `timestamp`. */
  timestamp: 1793787330.123456,
  /** agent-status-changed-reason.json `statusSince`. */
  statusSinceReason: 1793787330.123456,
  /** agent-status-changed-after-contact.json `statusSince`. */
  statusSinceAfterContact: 1793787330.5,
  /** contact-message-received.json `receivedAt`. */
  receivedAt: 1793787329.000123,
  /** queue-agent-update.json `waitingSince` (first / second item). */
  waitingSince: 1793787240.25,
  waitingSinceEmail: 1793787000,
  /** call-incoming-known-customer.json `lastContacts[].startedAt`. */
  lastContactStartedAt: [1793692800.25, 1793363445],
} as const;

/** The same instants in epoch milliseconds (truncated). */
export const GOLDEN_MS = {
  timestamp: 1793787330123,
  statusSinceReason: 1793787330123,
  statusSinceAfterContact: 1793787330500,
  receivedAt: 1793787329000,
  waitingSince: 1793787240250,
} as const;
