import { Injectable, signal, computed, inject, Injector } from '@angular/core';
import { HttpClient, HttpContext, HttpErrorResponse } from '@angular/common/http';
import { Router } from '@angular/router';
import { TranslocoService } from '@jsverse/transloco';
import {
  Observable,
  tap,
  mergeMap,
  map,
  of,
  catchError,
  throwError,
  defer,
  shareReplay,
  retry,
  timeout,
  timer,
  TimeoutError,
  defaultIfEmpty,
} from 'rxjs';
import { SKIP_ERROR_TOAST } from '../interceptors/error-handler.interceptor';
import { NotificationService } from './notification.service';
import { TokenService } from './token.service';
import { JwtPayload, UserRole } from '../models/jwt-payload.model';
import { environment } from '../../../environments/environment';

/** Transient refresh failures are retried this many times (backoff below) before giving up. */
export const REFRESH_MAX_RETRIES = 2;
export const REFRESH_RETRY_BASE_DELAY_MS = 1000;
/** A hung /auth/refresh is a transient failure, not a reason to wait (or to log out) forever. */
export const REFRESH_TIMEOUT_MS = 10000;

/** A refresh answered after the user had logged out: the result is discarded (not a denial). */
export class SessionEndedError extends Error {
  constructor() {
    super('Session ended while refreshing');
    this.name = 'SessionEndedError';
  }
}

/** Thrown by refresh() when there is no refresh token to present (nothing to retry). */
export class NoRefreshTokenError extends Error {
  constructor() {
    super('No refresh token available');
    this.name = 'NoRefreshTokenError';
  }
}

/**
 * Network error (status 0), timeout, 408, 429 or 5xx: the session may still be valid, so it is kept
 * and retried. Everything else that is a verdict is a denial.
 */
export function isRefreshTransient(err: unknown): boolean {
  if (err instanceof HttpErrorResponse) {
    return err.status === 0 || err.status === 408 || err.status === 429 || err.status >= 500;
  }
  return err instanceof TimeoutError;
}

/**
 * Irrevocable refusal: 401/403 (logout, deactivation, role change, password reset, inactive tenant,
 * revoked token), any other 4xx (400, 404 ...: the server will not accept this token) or no refresh
 * token at all. Ends the session: one notice, then logout().
 */
export function isRefreshDenied(err: unknown): boolean {
  if (err instanceof NoRefreshTokenError) return true;
  return err instanceof HttpErrorResponse && !isRefreshTransient(err) && err.status >= 400;
}

export interface LoginRequest {
  tenantId: string;
  email: string;
  password: string;
}

/**
 * Body of POST /auth/login, /auth/refresh and /auth/change-password. When `mfaRequired` or
 * `passwordResetRequired` is set the tokens are PENDING: they are only good for finishing the login
 * (mfa/verify, change-password, logout) and must never be stored as a working session.
 */
export interface LoginResponse {
  accessToken: string;
  refreshToken?: string;
  tokenType?: string;
  expiresIn?: number;
  mfaRequired?: boolean;
  passwordResetRequired?: boolean;
}

export type RefreshResponse = LoginResponse;

export interface AuthTokens {
  accessToken: string;
  refreshToken: string;
}

/** Body of POST /auth/mfa/verify (no refresh token: the one from login stays valid). */
export interface MfaVerifyResponse {
  accessToken: string;
  tokenType?: string;
  /** Only when an admin forced a password reset after the login started: the token is pending. */
  passwordResetRequired?: boolean;
}

export interface MfaVerifyRequest {
  code: string;
}

/** What the login response means for the caller. */
export type LoginOutcome = 'authenticated' | 'mfa' | 'passwordChange';

/** verifyMfa() was called with no pending login (e.g. the user left the step). */
export class NoPendingMfaError extends Error {
  constructor() {
    super('No pending MFA login');
    this.name = 'NoPendingMfaError';
  }
}

/** A refresh answered with a pending (MFA / password change) session: it was not stored. */
export class IncompleteSessionError extends Error {
  constructor() {
    super('Session is not fully authenticated');
    this.name = 'IncompleteSessionError';
  }
}

export interface ChangePasswordRequest {
  currentPassword: string;
  newPassword: string;
}

@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly tokenService = inject(TokenService);
  private readonly http = inject(HttpClient);
  private readonly router = inject(Router);
  private readonly notifications = inject(NotificationService);
  // Resolved lazily: only a refused refresh needs the translator (keeps AuthService light to build).
  private readonly injector = inject(Injector);

  private readonly _currentPayload = signal<JwtPayload | null>(this.loadPayloadFromStorage());

  readonly currentPayload = this._currentPayload.asReadonly();
  readonly isAuthenticated = computed(() => {
    const payload = this._currentPayload();
    if (!payload) return false;
    return payload.exp * 1000 > Date.now();
  });
  readonly currentRole = computed(() => this._currentPayload()?.role ?? null);
  readonly currentTenantId = computed(() => this._currentPayload()?.tenant_id ?? null);
  readonly currentTenantName = computed(() => this._currentPayload()?.tenant_name ?? null);
  readonly currentUserId = computed(() => this._currentPayload()?.user_id ?? null);

  private loadPayloadFromStorage(): JwtPayload | null {
    // Access token is no longer stored in localStorage (XSS mitigation).
    // On page reload the in-memory token is gone; AuthGuard will trigger a
    // silent refresh via refresh() if a refresh token exists in sessionStorage.
    return null;
  }

  /**
   * Step 1: Login with email/password.
   * Response may require MFA verification or password reset.
   */
  login(request: LoginRequest): Observable<LoginResponse> {
    return this.http
      .post<LoginResponse>(`${environment.apiUrl}/auth/login`, request)
      .pipe(catchError((err) => throwError(() => err)));
  }

  /**
   * Interprets a login response. A pending MFA session is kept ONLY in memory of this service
   * (never in TokenService / sessionStorage): the user is not authenticated until the code is
   * accepted. A forced password change keeps today's behaviour (access token in memory so the
   * change-password route can be opened; no refresh token yet).
   */
  processLoginResponse(response: LoginResponse): LoginOutcome {
    if (response.passwordResetRequired) {
      this.handleTokens({ accessToken: response.accessToken, refreshToken: '' });
      return 'passwordChange';
    }
    if (response.mfaRequired) {
      this.beginMfa({
        accessToken: response.accessToken,
        refreshToken: response.refreshToken ?? '',
      });
      return 'mfa';
    }
    this.handleTokens({
      accessToken: response.accessToken,
      refreshToken: response.refreshToken ?? '',
    });
    return 'authenticated';
  }

  /** In-memory pending login (access + refresh token issued before the TOTP code). */
  private pendingMfa: AuthTokens | null = null;
  private readonly _mfaPending = signal(false);
  readonly mfaPending = this._mfaPending.asReadonly();

  private beginMfa(tokens: AuthTokens): void {
    this.pendingMfa = tokens;
    this._mfaPending.set(true);
  }

  /** True when the pending token is past its exp: the code can no longer be accepted. */
  isPendingMfaExpired(): boolean {
    return !!this.pendingMfa && this.tokenService.isTokenExpired(this.pendingMfa.accessToken);
  }

  /** Drops the pending login and revokes it server-side (best effort). Leaving the MFA step. */
  discardPendingMfa(): void {
    const pending = this.pendingMfa;
    this.pendingMfa = null;
    this._mfaPending.set(false);
    if (pending) this.revokeOnServer(pending.accessToken, pending.refreshToken);
  }

  /**
   * Step 2 (MFA): verify the TOTP code. The pending access token goes as an explicit Bearer header
   * (the interceptor skips auth endpoints). On success the returned access token is stored together
   * with the refresh token kept from login / change-password. If the returned token is still
   * pending a forced password change it is NOT a session: it is handled like a login with
   * passwordResetRequired and the caller goes to the password change step.
   */
  verifyMfa(code: string): Observable<LoginOutcome> {
    const pending = this.pendingMfa;
    if (!pending) return throwError(() => new NoPendingMfaError());
    const body: MfaVerifyRequest = { code };
    return this.http
      .post<MfaVerifyResponse>(`${environment.apiUrl}/auth/mfa/verify`, body, {
        headers: { Authorization: `Bearer ${pending.accessToken}` },
        context: new HttpContext().set(SKIP_ERROR_TOAST, true),
      })
      .pipe(
        map((res): LoginOutcome => {
          // Another verify (or a discard) may have completed meanwhile: only the owner stores.
          if (this.pendingMfa !== pending) return 'authenticated';
          this.pendingMfa = null;
          this._mfaPending.set(false);
          if (res.passwordResetRequired) {
            this.handleTokens({ accessToken: res.accessToken, refreshToken: '' });
            return 'passwordChange';
          }
          this.handleTokens({ accessToken: res.accessToken, refreshToken: pending.refreshToken });
          return 'authenticated';
        }),
      );
  }

  /**
   * Self-service MFA activation (FE-204): the user is already fully logged in, so the current access
   * token goes as an explicit Bearer (the interceptor skips mfa/verify, so a wrong code (401) never
   * triggers a refresh or a logout). The reply carries a new access token (`mfaVerified=true` for
   * the same session family) that replaces the stored one; the refresh token stays. A token still
   * pending a forced password change is handled like a login with passwordResetRequired.
   * An access token that expired while the user was typing is refreshed first.
   */
  completeMfaSetup(code: string): Observable<LoginOutcome> {
    const body: MfaVerifyRequest = { code };
    const generation = this.sessionGeneration;
    // The token used by the last attempt: tells a refresh that happened meanwhile.
    let usedToken = '';
    const current$ = defer(() => {
      const token = this.tokenService.getAccessToken();
      // A token that expires within the skew would be rejected by the time the request arrives.
      if (token && !this.isExpiringSoon(token)) return of(token);
      return this.refresh().pipe(map((tokens) => tokens.accessToken));
    });
    const post$ = current$.pipe(
      mergeMap((accessToken) => {
        usedToken = accessToken;
        return this.http.post<MfaVerifyResponse>(`${environment.apiUrl}/auth/mfa/verify`, body, {
          headers: { Authorization: `Bearer ${accessToken}` },
          context: new HttpContext().set(SKIP_ERROR_TOAST, true),
        });
      }),
    );
    return post$.pipe(
      // mfa/verify is skipped by the interceptor, so a 401 is either a wrong code or a dead
      // session. One GET /users/me (which goes through the interceptor: refresh, or end the
      // session) tells which. A token refreshed meanwhile means the code was never judged: retry.
      catchError((err: unknown) => {
        if (!(err instanceof HttpErrorResponse) || err.status !== 401) return throwError(() => err);
        const session$ = this.http
          .get(`${environment.apiUrl}/users/me`, {
            context: new HttpContext().set(SKIP_ERROR_TOAST, true),
          })
          .pipe(
            map(() => 'alive' as const),
            catchError((e: unknown) =>
              of(
                e instanceof HttpErrorResponse && (e.status === 401 || e.status === 403)
                  ? ('gone' as const)
                  : ('alive' as const),
              ),
            ),
            // Empty: the interceptor already ended the session.
            defaultIfEmpty('gone' as const),
          );
        return session$.pipe(
          mergeMap((state) => {
            if (state === 'gone') return throwError(() => new SessionEndedError());
            if (this.tokenService.getAccessToken() !== usedToken) return post$;
            return throwError(() => err);
          }),
        );
      }),
      map((res): LoginOutcome => {
        // Logged out while the code was being checked: never resurrect the ended session.
        if (generation !== this.sessionGeneration) throw new SessionEndedError();
        const refreshToken = this.tokenService.getRefreshToken() ?? '';
        // A forced password change keeps the refresh token too: the server moves the session family
        // on change-password, and dropping it here would orphan it (and block logout revocation).
        this.handleTokens({ accessToken: res.accessToken, refreshToken });
        return res.passwordResetRequired ? 'passwordChange' : 'authenticated';
      }),
    );
  }

  /** True when the token is expired or will be within 30 s. */
  private isExpiringSoon(token: string): boolean {
    const payload = this.tokenService.decodePayload(token);
    return !payload || payload.exp * 1000 - 30_000 < Date.now();
  }

  /**
   * Change password (forced change after login). Without MFA the new tokens become the session.
   * With `mfaRequired` they are pending: nothing is stored, the caller goes to the code step.
   */
  changePassword(currentPassword: string, newPassword: string): Observable<LoginResponse> {
    const body: ChangePasswordRequest = { currentPassword, newPassword };
    return this.http.post<LoginResponse>(`${environment.apiUrl}/auth/change-password`, body).pipe(
      tap((res) => {
        if (res.mfaRequired) {
          // The password-change token is replaced by the pending MFA one; no session yet.
          this.tokenService.clearAll();
          this._currentPayload.set(null);
          this.beginMfa({ accessToken: res.accessToken, refreshToken: res.refreshToken ?? '' });
        } else {
          this.handleTokens({
            accessToken: res.accessToken,
            refreshToken: res.refreshToken ?? '',
          });
        }
      }),
    );
  }

  private refreshInFlight$: Observable<AuthTokens> | null = null;
  /** Bumped by logout(): a refresh answer that belongs to an earlier session is ignored. */
  private sessionGeneration = 0;

  /**
   * Single-flight: concurrent callers (HTTP interceptor on 401, WebSocket on a token ERROR) share one
   * POST /auth/refresh, so a rotated refresh token is never presented twice.
   *
   * Failure policy (FE-173): a denial (see isRefreshDenied: 401/403, other 4xx, no refresh token)
   * ends the session (one notice, then logout). A network error, timeout, 408, 429 or 5xx is retried
   * with backoff and, if it persists, surfaces to the caller WITHOUT a logout: a short outage at the
   * moment the access token expires must not throw the user out. The request skips the global error
   * toast; the session notice replaces it. If the user logs out while the request is in flight, a
   * late answer (success or failure) is discarded: tokens are never stored after a logout.
   */
  refresh(): Observable<AuthTokens> {
    // Lazy: the token is read and the shared request is created at SUBSCRIBE time, so a caller that
    // never subscribes leaves nothing behind. The slot is cleared as soon as the request settles,
    // before the result reaches subscribers, so a call right after completion starts a new POST.
    return defer(() => {
      if (!this.refreshInFlight$) {
        const generation = this.sessionGeneration;
        // Only the stream that still owns the slot may clear it: after logout() the slot may already
        // belong to a newer session's refresh.
        const releaseSlot = () => {
          if (this.refreshInFlight$ === stream$) this.refreshInFlight$ = null;
        };
        const stream$: Observable<AuthTokens> = defer(() => {
          const refreshToken = this.tokenService.getRefreshToken();
          if (!refreshToken) return throwError(() => new NoRefreshTokenError());
          return this.http.post<RefreshResponse>(
            `${environment.apiUrl}/auth/refresh`,
            { refreshToken },
            { context: new HttpContext().set(SKIP_ERROR_TOAST, true) },
          );
        }).pipe(
          timeout(REFRESH_TIMEOUT_MS),
          retry({
            count: REFRESH_MAX_RETRIES,
            delay: (err, attempt) =>
              isRefreshTransient(err)
                ? timer(REFRESH_RETRY_BASE_DELAY_MS * 2 ** (attempt - 1) * (1 + Math.random()))
                : throwError(() => err),
          }),
          mergeMap((tokens) => {
            releaseSlot();
            // Logged out meanwhile: storing these tokens would resurrect the ended session.
            if (generation !== this.sessionGeneration) {
              return throwError(() => new SessionEndedError());
            }
            if (tokens.mfaRequired || tokens.passwordResetRequired) {
              // Pending session (e.g. an MFA account whose session was never verified): not a working
              // session. Revoke the pending tokens, end the session with one notice.
              this.endIncompleteSession({
                accessToken: tokens.accessToken,
                refreshToken: tokens.refreshToken ?? '',
              });
              return throwError(() => new IncompleteSessionError());
            }
            const stored: AuthTokens = {
              accessToken: tokens.accessToken,
              refreshToken: tokens.refreshToken ?? '',
            };
            this.handleTokens(stored);
            return of(stored);
          }),
          catchError((err) => {
            releaseSlot();
            // The user may have logged out while the request was in flight (a late 401 then): the
            // session is already over, so no notice and no second logout.
            if (isRefreshDenied(err) && generation === this.sessionGeneration) {
              this.notifications.warning(
                this.injector.get(TranslocoService).translate('auth.sessionEnded'),
              );
              this.logout();
            }
            return throwError(() => err);
          }),
          shareReplay({ bufferSize: 1, refCount: false }),
        );
        this.refreshInFlight$ = stream$;
      }
      return this.refreshInFlight$;
    });
  }

  logout(): void {
    this.sessionGeneration++;
    // A refresh of the ended session must not be joined by the next session's first refresh().
    this.refreshInFlight$ = null;
    const accessToken = this.tokenService.getAccessToken();
    const refreshToken = this.tokenService.getRefreshToken();
    if (accessToken && refreshToken) this.revokeOnServer(accessToken, refreshToken);
    this.clearLocalSession();
    this.router.navigate(['/auth/login']);
  }

  /**
   * Ends a session that never finished MFA / the forced password change (refresh answered with a
   * pending session, 403 MFA_REQUIRED / PASSWORD_CHANGE_REQUIRED). One notice, then the login page.
   * Idempotent: parallel failing requests find nothing left to end, so there is no toast storm.
   * `pending` are the tokens to revoke instead of the stored ones (a refresh answer).
   */
  endIncompleteSession(pending?: AuthTokens): void {
    const hadSession =
      !!pending ||
      !!this.tokenService.getAccessToken() ||
      !!this.tokenService.getRefreshToken() ||
      !!this._currentPayload();
    if (!hadSession) return;
    this.sessionGeneration++;
    this.refreshInFlight$ = null;
    const accessToken = pending?.accessToken ?? this.tokenService.getAccessToken();
    const refreshToken = pending?.refreshToken ?? this.tokenService.getRefreshToken();
    if (accessToken && refreshToken) this.revokeOnServer(accessToken, refreshToken);
    this.clearLocalSession();
    this.notifications.warning(
      this.injector.get(TranslocoService).translate('auth.sessionIncomplete'),
    );
    this.router.navigate(['/auth/login']);
  }

  private clearLocalSession(): void {
    this.tokenService.clearAll();
    this._currentPayload.set(null);
    this.pendingMfa = null;
    this._mfaPending.set(false);
  }

  /**
   * Best-effort server-side blacklisting: fire and forget, the local state is cleared regardless.
   * The Authorization header must be set explicitly because the auth interceptor skips
   * /auth/logout to avoid 401-retry loops. Without it the backend receives no JWT, TenantContext is
   * never populated and the agent status is not set offline on logout.
   */
  private revokeOnServer(accessToken: string, refreshToken: string): void {
    this.http
      .post(
        `${environment.apiUrl}/auth/logout`,
        { refreshToken },
        {
          headers: { Authorization: `Bearer ${accessToken}` },
          // Best-effort: a 401/0/5xx here must not surface as an extra error toast.
          context: new HttpContext().set(SKIP_ERROR_TOAST, true),
        },
      )
      .pipe(catchError(() => []))
      .subscribe();
  }

  getAccessToken(): string | null {
    return this.tokenService.getAccessToken();
  }

  getUserRole(): UserRole | null {
    return this.currentRole();
  }

  getRoleDefaultRoute(role: UserRole): string {
    switch (role) {
      case 'SUPER_ADMIN':
        return '/admin';
      case 'ADMIN':
        return '/supervisor';
      case 'SUPERVISOR':
        return '/supervisor';
      case 'AGENT':
        return '/agent';
    }
  }

  private handleTokens(tokens: AuthTokens): void {
    this.tokenService.setAccessToken(tokens.accessToken);
    this.tokenService.setRefreshToken(tokens.refreshToken);
    const payload = this.tokenService.decodePayload(tokens.accessToken);
    this._currentPayload.set(payload);
  }
}
