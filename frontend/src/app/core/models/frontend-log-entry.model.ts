export type LogLevel = 'ERROR' | 'WARN' | 'INFO' | 'DEBUG';

export interface FrontendLogEntry {
  level: LogLevel;
  message: string;
  logger: string;
  stackTrace?: string;
  tenantId?: string;
  userId?: string;
  timestamp: number;
}

/** Limits of the backend contract (FrontendLogRequest) - POST /api/logs rejects the WHOLE batch on breach. */
export const LOG_LIMITS = {
  message: 2000,
  logger: 255,
  stackTrace: 5000,
  /** FrontendLogController processes at most this many entries per request. */
  batchSize: 20,
} as const;

const LOG_LEVELS: readonly LogLevel[] = ['ERROR', 'WARN', 'INFO', 'DEBUG'];
const DEFAULT_LOGGER = 'app';
const DEFAULT_MESSAGE = 'Unknown error';

/** Cuts to `max` UTF-16 units (same unit as Java String.length) without leaving a lone high surrogate. */
export function truncateText(value: string, max: number): string {
  if (value.length <= max) return value;
  const end = value.charCodeAt(max - 1);
  return value.slice(0, end >= 0xd800 && end <= 0xdbff ? max - 1 : max);
}

function stringify(value: unknown): string {
  if (typeof value === 'string') return value;
  if (value === null || value === undefined) return '';
  if (value instanceof Error) return value.message;
  try {
    return JSON.stringify(value) ?? String(value);
  } catch {
    return String(value);
  }
}

/**
 * Builds an entry that satisfies the backend contract for ANY input: non-string messages are
 * stringified, blank message/logger get defaults, level is normalised, message/logger/stack are
 * truncated to the backend limits (one oversized entry would otherwise 400 the whole batch).
 */
export function sanitizeLogEntry(input: {
  level: unknown;
  message: unknown;
  logger: unknown;
  stackTrace?: unknown;
  tenantId?: string | null;
  userId?: string | null;
  timestamp?: number;
}): FrontendLogEntry {
  const level = stringify(input.level).trim().toUpperCase() as LogLevel;
  const message = stringify(input.message);
  const logger = stringify(input.logger);
  const stack = stringify(input.stackTrace);
  const timestamp = Number.isFinite(input.timestamp) ? (input.timestamp as number) : Date.now();
  return {
    level: LOG_LEVELS.includes(level) ? level : 'INFO',
    message: truncateText(message.trim() ? message : DEFAULT_MESSAGE, LOG_LIMITS.message),
    logger: truncateText(logger.trim() ? logger : DEFAULT_LOGGER, LOG_LIMITS.logger),
    stackTrace: stack ? truncateText(stack, LOG_LIMITS.stackTrace) : undefined,
    tenantId: input.tenantId ?? undefined,
    userId: input.userId ?? undefined,
    timestamp: Math.trunc(timestamp),
  };
}
