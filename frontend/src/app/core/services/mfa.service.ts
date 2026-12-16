import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext, HttpErrorResponse } from '@angular/common/http';
import { Observable, map } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SKIP_ERROR_TOAST } from '../interceptors/error-handler.interceptor';

/** Body of GET /auth/mfa/setup. `qrCodeUri` is a data URI with the QR image. */
export interface MfaSetupResponse {
  secret: string;
  qrCodeUri: string;
}

/** What a failed POST /auth/mfa/reset/{userId} means for the UI (translation key under mfaReset). */
export type MfaResetFailure = 'notEnabled' | 'self' | 'forbidden' | 'notFound' | 'error';

export function classifyMfaResetFailure(err: unknown): MfaResetFailure {
  if (!(err instanceof HttpErrorResponse)) return 'error';
  if (err.status === 409) {
    const code = (err.error as { code?: unknown } | null)?.code;
    if (code === 'MFA_NOT_ENABLED') return 'notEnabled';
    if (code === 'MFA_RESET_SELF') return 'self';
    return 'error';
  }
  if (err.status === 403) return 'forbidden';
  // The backend answers 422 for an unknown user (as force-reset does); 404 is kept for safety.
  if (err.status === 404 || err.status === 422) return 'notFound';
  return 'error';
}

/**
 * Whether the signed-in administrator may be offered "Reset MFA" for `target`: the user has MFA,
 * is not the signed-in account, and an ADMIN never resets a SUPER_ADMIN (the server enforces it too).
 */
export function canResetMfa(
  target: { id: string; role: string; mfaEnabled: boolean },
  currentUserId: string | null,
  currentRole: string | null,
): boolean {
  if (!target.mfaEnabled || target.id === currentUserId) return false;
  if (currentRole === 'SUPER_ADMIN') return true;
  return currentRole === 'ADMIN' && target.role !== 'SUPER_ADMIN';
}

/**
 * MFA calls other than the login steps (those live in AuthService):
 * self-service setup (FE-204), reading one's own MFA state and the administrator's reset (FE-205).
 * Callers handle the errors themselves (409 / 429 have their own meaning), so the global error toast
 * is skipped. Nothing here is cached or logged: the setup response carries the TOTP secret.
 */
@Injectable({ providedIn: 'root' })
export class MfaService {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = `${environment.apiUrl}/auth/mfa`;

  /** `mfaEnabled` of the signed-in user (GET /users/me, available for every role). */
  getMyMfaEnabled(): Observable<boolean> {
    return this.http
      .get<{ mfaEnabled: boolean }>(`${environment.apiUrl}/users/me`, {
        context: new HttpContext().set(SKIP_ERROR_TOAST, true),
      })
      .pipe(map((me) => me.mfaEnabled === true));
  }

  /** Starts the setup: new secret and QR. 409 when MFA is already active. */
  setup(): Observable<MfaSetupResponse> {
    return this.http.get<MfaSetupResponse>(`${this.baseUrl}/setup`, {
      context: new HttpContext().set(SKIP_ERROR_TOAST, true),
    });
  }

  /**
   * ADMIN / SUPER_ADMIN: switches off the MFA of another user (204). 409 MFA_NOT_ENABLED when there
   * is nothing to reset, 409 MFA_RESET_SELF for one's own account, 403 / 404 otherwise.
   */
  resetUserMfa(userId: string): Observable<void> {
    return this.http.post<void>(
      `${this.baseUrl}/reset/${encodeURIComponent(userId)}`,
      {},
      { context: new HttpContext().set(SKIP_ERROR_TOAST, true) },
    );
  }
}
