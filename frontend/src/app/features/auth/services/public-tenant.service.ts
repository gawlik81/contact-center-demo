import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext, HttpErrorResponse } from '@angular/common/http';
import { Observable, catchError, of, throwError } from 'rxjs';
import { TranslocoService } from '@jsverse/transloco';
import { environment } from '../../../../environments/environment';
import {
  SKIP_ERROR_TOAST,
  notifyHttpError,
} from '../../../core/interceptors/error-handler.interceptor';
import { NotificationService } from '../../../core/services/notification.service';

export interface PublicTenant {
  id: string;
  name: string;
}

/** Organization in the tenants-by-email response; mobileAppEnabled is not used by the web app. */
export interface TenantByEmail extends PublicTenant {
  mobileAppEnabled?: boolean;
}

export interface TenantsByEmailResponse {
  tenants: TenantByEmail[];
  superAdminAccount: boolean;
}

/**
 * The organization lookup failed in a way the login must not hide behind an empty list:
 * - `rate-limited` (429, from nginx or the backend): `retryAfterSeconds` is the wait when the
 *   server named it (Retry-After header, else the `retryAfterSeconds` body field), otherwise null;
 * - `unavailable` (5xx or no connection): the lookup can simply be retried.
 * The error never carries anything derived from the e-mail.
 */
export class TenantLookupError extends Error {
  constructor(
    readonly kind: 'rate-limited' | 'unavailable',
    readonly retryAfterSeconds: number | null = null,
  ) {
    super(`Tenant lookup failed: ${kind}`);
    this.name = 'TenantLookupError';
  }
}

@Injectable({ providedIn: 'root' })
export class PublicTenantService {
  private readonly http = inject(HttpClient);
  private readonly notifications = inject(NotificationService);
  private readonly transloco = inject(TranslocoService);
  private readonly baseUrl = `${environment.apiUrl}/public`;

  /** @deprecated Use getTenantsByEmail() – kept for backward compatibility. */
  getTenants(): Observable<PublicTenant[]> {
    return this.http
      .get<PublicTenant[]>(`${this.baseUrl}/tenants`)
      .pipe(catchError(() => of<PublicTenant[]>([])));
  }

  /**
   * Returns tenants associated with the given email address, plus a flag
   * indicating whether the email belongs to a global SUPER_ADMIN account
   * (which has no tenant).
   * Calls POST /api/public/tenants-by-email.
   * Errors:
   * - 429 and 5xx / network failure: fails with a {@link TenantLookupError}; the login screen shows
   *   its own message, so the global toast is suppressed for them.
   * - any other error (422, other 4xx): falls back to an empty list and superAdminAccount: false
   *   (global toast kept) – the login flow continues and the backend will return 401 if the
   *   credentials are invalid.
   */
  getTenantsByEmail(email: string): Observable<TenantsByEmailResponse> {
    return this.http
      .post<TenantsByEmailResponse>(
        `${this.baseUrl}/tenants-by-email`,
        { email },
        { context: new HttpContext().set(SKIP_ERROR_TOAST, true) },
      )
      .pipe(
        catchError((err: unknown) => {
          if (!(err instanceof HttpErrorResponse)) {
            return throwError(() => new TenantLookupError('unavailable'));
          }
          if (err.status === 429) {
            return throwError(() => new TenantLookupError('rate-limited', retryAfterSeconds(err)));
          }
          // status < 400 here means a 2xx that is not JSON (proxy / WAF / SPA fallback answering HTML).
          if (err.status === 0 || err.status >= 500 || err.status < 400) {
            return throwError(() => new TenantLookupError('unavailable'));
          }
          notifyHttpError(err, this.notifications, this.transloco);
          return of<TenantsByEmailResponse>({ tenants: [], superAdminAccount: false });
        }),
      );
  }
}

/** A wait above a day is not credible: treated as missing (generic text). */
const MAX_RETRY_AFTER_SECONDS = 86_400;

/** Wait in seconds: Retry-After header (delta-seconds), else the body field, else null. */
function retryAfterSeconds(err: HttpErrorResponse): number | null {
  const positive = (n: number) =>
    Number.isFinite(n) && n > 0 && n <= MAX_RETRY_AFTER_SECONDS ? Math.ceil(n) : null;
  const header = err.headers?.get('Retry-After');
  if (header && /^\d+$/.test(header.trim())) {
    const fromHeader = positive(Number(header));
    if (fromHeader !== null) return fromHeader;
  }
  const body: unknown = err.error;
  if (body !== null && typeof body === 'object' && 'retryAfterSeconds' in body) {
    const value = (body as { retryAfterSeconds: unknown }).retryAfterSeconds;
    if (typeof value === 'number') return positive(value);
  }
  return null;
}
