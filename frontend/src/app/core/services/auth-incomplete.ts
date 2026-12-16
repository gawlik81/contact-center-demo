import { HttpErrorResponse } from '@angular/common/http';

/** 403 problem+json codes of a session that has not finished MFA or the forced password change. */
export const INCOMPLETE_AUTH_CODES: readonly string[] = [
  'MFA_REQUIRED',
  'PASSWORD_CHANGE_REQUIRED',
];

export function isIncompleteAuthError(err: unknown): boolean {
  if (!(err instanceof HttpErrorResponse) || err.status !== 403) return false;
  const body = err.error as { code?: unknown } | null;
  return (
    typeof body === 'object' &&
    body !== null &&
    typeof body.code === 'string' &&
    INCOMPLETE_AUTH_CODES.includes(body.code)
  );
}
