import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthService } from '../services/auth.service';
import { TokenService } from '../services/token.service';
import { restoreSession } from './restore-session';

export const authGuard: CanActivateFn = (_route, _state) => {
  const authService = inject(AuthService);
  const tokenService = inject(TokenService);
  const router = inject(Router);

  const token = tokenService.getAccessToken();

  // Access token is present and valid in memory — allow navigation
  if (token && !tokenService.isTokenExpired(token) && authService.isAuthenticated()) {
    return true;
  }

  // No in-memory token (page reload) but refresh token may exist in sessionStorage.
  // Attempt silent refresh before redirecting to login.
  if (tokenService.getRefreshToken()) {
    return restoreSession(authService, router);
  }

  // No tokens at all — redirect to login
  tokenService.clearAll();
  return router.createUrlTree(['/auth/login']);
};
