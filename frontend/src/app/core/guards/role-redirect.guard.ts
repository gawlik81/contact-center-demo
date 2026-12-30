import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { map } from 'rxjs';
import { AuthService } from '../services/auth.service';
import { TokenService } from '../services/token.service';
import { restoreSession } from './restore-session';

/**
 * Guard for the root route `/`.
 * Redirects authenticated users to their role-based default route.
 * Unauthenticated users are redirected to /login.
 *
 * Also covers unknown URLs (the `**` route redirects here). After a hard reload the session is
 * restored from the refresh token before the role is read (FE-222).
 */
export const roleRedirectGuard: CanActivateFn = (_route, _state) => {
  const authService = inject(AuthService);
  const tokenService = inject(TokenService);
  const router = inject(Router);

  const redirectByRole = () => {
    const role = authService.getUserRole();
    return router.createUrlTree([role ? authService.getRoleDefaultRoute(role) : '/forbidden']);
  };

  if (authService.isAuthenticated()) {
    return redirectByRole();
  }

  if (tokenService.getRefreshToken()) {
    return restoreSession(authService, router).pipe(
      map((restored) => (restored === true ? redirectByRole() : restored)),
    );
  }

  return router.createUrlTree(['/auth/login']);
};
