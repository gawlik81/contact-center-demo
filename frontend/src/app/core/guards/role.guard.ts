import { inject } from '@angular/core';
import { CanActivateFn, Router, ActivatedRouteSnapshot } from '@angular/router';
import { map } from 'rxjs';
import { AuthService } from '../services/auth.service';
import { TokenService } from '../services/token.service';
import { UserRole } from '../models/jwt-payload.model';
import { restoreSession } from './restore-session';

/**
 * Functional guard that checks the user's role against the allowed roles
 * defined in the route's `data.roles` array.
 *
 * Usage in route config:
 *   data: { roles: ['ADMIN'] as UserRole[] }
 *   canActivate: [authGuard, roleGuard]
 *
 * The two run concurrently: after a hard reload the role is unknown until the silent refresh ends, so
 * this guard waits for it instead of answering /forbidden (FE-222). A known role is checked at once.
 */
export const roleGuard: CanActivateFn = (route: ActivatedRouteSnapshot, _state) => {
  const authService = inject(AuthService);
  const tokenService = inject(TokenService);
  const router = inject(Router);

  const allowedRoles = (route.data?.['roles'] as UserRole[] | undefined) ?? [];

  const checkRole = () => {
    const userRole = authService.getUserRole();
    return userRole && allowedRoles.includes(userRole)
      ? true
      : router.createUrlTree(['/forbidden']);
  };

  if (!authService.getUserRole() && tokenService.getRefreshToken()) {
    return restoreSession(authService, router).pipe(
      map((restored) => (restored === true ? checkRole() : restored)),
    );
  }

  return checkRole();
};
