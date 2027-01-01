import { HttpErrorResponse } from '@angular/common/http';
import { usableServerText } from '../../core/interceptors/error-handler.interceptor';
import { isIncompleteAuthError } from '../../core/services/auth-incomplete';

const DEFAULT_RETRY_AFTER_S = 2;
const MAX_RETRY_AFTER_S = 30;

/**
 * Retry-After in integer seconds. Missing, HTTP-date or otherwise invalid values fall back to the
 * default; the result is clamped to a sane maximum.
 */
export function parseRetryAfterSeconds(header: string | null | undefined): number {
  const value = header?.trim() ?? '';
  if (!/^\d+$/.test(value)) return DEFAULT_RETRY_AFTER_S;
  const seconds = parseInt(value, 10);
  if (seconds < 1) return DEFAULT_RETRY_AFTER_S;
  return Math.min(seconds, MAX_RETRY_AFTER_S);
}

export type ManualCallErrorKind =
  | 'SYSTEM_BUSY'
  | 'AGENT_BUSY'
  | 'AGENT_LEG_FAILED'
  | 'NO_DIAL_TARGET'
  | 'RECORD_UNAVAILABLE'
  | 'CONFLICT'
  | 'NOT_FOUND'
  | 'NETWORK'
  | 'FORBIDDEN'
  | 'UNAUTHORIZED'
  | 'OUTCOME_UNKNOWN'
  | 'GENERIC';

export interface ManualCallErrorOutcome {
  kind: ManualCallErrorKind;
  /** i18n key of the single message to show; null = show nothing (401 is handled by auth). */
  messageKey: string | null;
  /** Server-provided text (generic 409 only); takes precedence over `messageKey`. */
  text: string | null;
  level: 'warning' | 'error';
  /** Seconds to pause dialing (SYSTEM_BUSY only). */
  retryAfterSeconds: number | null;
  /** Whether the record list is stale and should be reloaded. */
  refreshRecords: boolean;
}

const NS = 'agent.manualCampaign.';

function outcome(
  kind: ManualCallErrorKind,
  messageKey: string | null,
  level: 'warning' | 'error' = 'error',
  extra: Partial<ManualCallErrorOutcome> = {},
): ManualCallErrorOutcome {
  return {
    kind,
    messageKey,
    text: null,
    level,
    retryAfterSeconds: null,
    refreshRecords: false,
    ...extra,
  };
}

/**
 * Maps a failed POST /api/dialer/manual/call to exactly one user-facing message (the request skips
 * the global error toast). 409/503 variants are selected by the problem+json `error` or `code` field
 * (telephony handlers use `code`), never by message text. Any other 5xx is "outcome unknown": the Twilio call may already be placed, so
 * the copy must not invite an immediate retry.
 */
export function mapManualCallError(err: unknown): ManualCallErrorOutcome {
  if (!(err instanceof HttpErrorResponse)) return outcome('GENERIC', NS + 'callError');

  const body = (err.error && typeof err.error === 'object' ? err.error : {}) as Record<
    string,
    unknown
  >;
  const codes = [body['code'], body['error']];
  const has = (code: string): boolean => codes.includes(code);

  switch (err.status) {
    case 0:
      return outcome('NETWORK', 'common.errorNetwork');
    case 401:
      return outcome('UNAUTHORIZED', null);
    case 403:
      // Incomplete MFA / password change ends the session with its own notice.
      return outcome('FORBIDDEN', isIncompleteAuthError(err) ? null : 'common.errorForbidden');
    case 404:
      return outcome('NOT_FOUND', NS + 'callRecordNotFound');
    case 409:
      if (has('AGENT_BUSY')) return outcome('AGENT_BUSY', NS + 'callAgentBusy', 'warning');
      if (has('AGENT_LEG_FAILED')) {
        // The customer's call was placed and given up, so the record has moved on.
        return outcome('AGENT_LEG_FAILED', NS + 'callAgentLegFailed', 'error', {
          refreshRecords: true,
        });
      }
      if (has('NO_DIAL_TARGET')) {
        return outcome('NO_DIAL_TARGET', 'agent.softphone.errors.answer.noDialTarget', 'warning');
      }
      if (has('RECORD_UNAVAILABLE')) {
        return outcome('RECORD_UNAVAILABLE', NS + 'callRecordUnavailable', 'warning', {
          refreshRecords: true,
        });
      }
      return outcome('CONFLICT', NS + 'callError', 'error', {
        text: usableServerText(body['message']) ?? usableServerText(body['detail']),
      });
    case 503:
      if (has('AGENT_LOCK_TIMEOUT')) {
        return outcome('SYSTEM_BUSY', NS + 'callSystemBusy', 'warning', {
          retryAfterSeconds: parseRetryAfterSeconds(err.headers?.get('Retry-After')),
        });
      }
      return outcome('OUTCOME_UNKNOWN', NS + 'callOutcomeUnknown', 'error', {
        refreshRecords: true,
      });
    default:
      if (err.status >= 500) {
        return outcome('OUTCOME_UNKNOWN', NS + 'callOutcomeUnknown', 'error', {
          refreshRecords: true,
        });
      }
      return outcome('GENERIC', NS + 'callError');
  }
}

const AD_HOC_KEYS: Partial<Record<ManualCallErrorKind, string>> = {
  NOT_FOUND: 'agent.customers.callCustomerNotFound',
  CONFLICT: 'agent.customers.callError',
  OUTCOME_UNKNOWN: 'agent.customers.callOutcomeUnknown',
  // A lost connection says nothing about whether the call was placed.
  NETWORK: 'agent.customers.callOutcomeUnknown',
  GENERIC: 'agent.customers.callError',
};

/**
 * The same mapping for POST /api/telephony/calls/outbound (a call from a customer card): there is no
 * campaign record, so the copy that mentions one is replaced.
 */
export function mapAdHocCallError(err: unknown): ManualCallErrorOutcome {
  const result = mapManualCallError(err);
  const messageKey = AD_HOC_KEYS[result.kind] ?? result.messageKey;
  // The server's 409 text is Polish only.
  return { ...result, messageKey, text: null, refreshRecords: false };
}
