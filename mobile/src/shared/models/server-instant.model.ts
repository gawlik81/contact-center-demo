// Copied from frontend/src/app/core/utils/server-instant.ts (type only; parsing helpers follow with
// the first screen that shows a server date).

/**
 * A server `Instant`: an ISO-8601 string in REST and STOMP frames; a numeric epoch-SECONDS value is
 * still tolerated for older payloads. Never pass it to `new Date(x)` directly.
 */
export type ServerInstant = string | number;
