import { Router, UrlTree } from '@angular/router';
import { Observable, catchError, map, of } from 'rxjs';
import { AuthService } from '../services/auth.service';

/**
 * Restores the session after a hard reload (the access token lives in memory only) and maps the
 * result for a guard: `true`, or the login page when the refresh fails.
 *
 * Angular runs the guards of one route concurrently, so every guard that needs the restored session
 * calls this; AuthService.refresh() is single-flight and they all share one POST /auth/refresh.
 *
 * A transient failure (network/5xx) lands on the login page too: tokens are kept (no logout) and the
 * next guarded navigation retries the refresh (FE-173, R3).
 */
export function restoreSession(
  authService: AuthService,
  router: Router,
): Observable<true | UrlTree> {
  return authService.refresh().pipe(
    map(() => true as const),
    catchError(() => of(router.createUrlTree(['/auth/login']))),
  );
}
