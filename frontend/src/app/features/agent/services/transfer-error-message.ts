import { HttpErrorResponse } from '@angular/common/http';
import { usableServerText } from '../../../core/interceptors/error-handler.interceptor';
import { isIncompleteAuthError } from '../../../core/services/auth-incomplete';
import { TransferTargetType } from '../models/call-session.model';

/** What to tell the agent about a failed transfer: a translation key or the server's own text. */
export type TransferErrorMessage =
  | { severity: 'error' | 'warning'; key: string }
  | { severity: 'warning'; text: string };

const KEY = 'agent.softphone.errors.transfer.';

/** 409 codes; on a transfer they describe the target agent, not the agent transferring. */
const CODE_KEYS: Record<string, string> = {
  NO_DIAL_TARGET: 'targetNoDevice',
  TRANSFER_TO_MOBILE_UNSUPPORTED: 'targetOnMobile',
  TARGET_UNAVAILABLE: 'targetUnavailable',
};

/** A 404 `detail` is internal telephony text (ids, provider errors), so it is not shown. */
const NOT_FOUND_KEYS: Record<TransferTargetType, string> = {
  PHONE: 'phoneFailed',
  AGENT: 'agentUnavailable',
  QUEUE: 'queueUnavailable',
};

const TRAILING_ID = /:\s*[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\b\.?/gi;

/** `null` when something else already handles it (401 and incomplete MFA / password change). */
export function transferErrorMessage(
  targetType: TransferTargetType,
  error: HttpErrorResponse,
): TransferErrorMessage | null {
  if (error.status === 401 || isIncompleteAuthError(error)) return null;
  if (error.status === 0) return { severity: 'error', key: `${KEY}network` };
  if (error.status >= 500) return { severity: 'error', key: `${KEY}server` };

  const body = (error.error ?? {}) as {
    code?: unknown;
    error?: unknown;
    detail?: unknown;
    message?: unknown;
    errors?: { phoneNumber?: unknown };
  };
  // Bean validation (E.164): `detail` is generic, the field is named in `errors`.
  if (error.status === 422 && targetType === 'PHONE' && body.errors?.phoneNumber) {
    return { severity: 'warning', key: `${KEY}invalidPhone` };
  }
  // Telephony handlers put the code in `code`, domain refusals (InvalidOperation) in `error`.
  const code = body.code ?? body.error;
  const codeKey = typeof code === 'string' ? CODE_KEYS[code] : undefined;
  if (codeKey) return { severity: 'warning', key: KEY + codeKey };
  if (error.status === 404) return { severity: 'warning', key: KEY + NOT_FOUND_KEYS[targetType] };

  const text = usableServerText(body.detail) ?? usableServerText(body.message);
  return text === null
    ? { severity: 'warning', key: `${KEY}generic` }
    : { severity: 'warning', text: text.replace(TRAILING_ID, '') };
}
