import type { HttpClient } from '@/services/api';
import type {
  ChangePasswordRequest,
  LoginRequest,
  LoginResponse,
  MfaVerifyResponse,
  RefreshResponse,
  TenantsByEmailResponse,
} from '@/shared/models';

/**
 * Raw calls of the sign-in contract (EPIC-36-PLAN §2.1, backend AuthController and
 * PublicController). All go out with `auth: false`: the token they need is passed explicitly, so a
 * 401 of these endpoints never reaches the refresh logic of the session.
 */

const bearer = (accessToken: string) => ({ Authorization: `Bearer ${accessToken}` });

/** `POST /api/public/tenants-by-email`: always 200; an empty list does not say the e-mail is unknown. */
export function findTenantsByEmail(client: HttpClient, email: string, signal?: AbortSignal) {
  return client.post<TenantsByEmailResponse>(
    '/api/public/tenants-by-email',
    { email },
    { auth: false, signal },
  );
}

/** `POST /api/auth/login`: 401 bad credentials, 403 account-disabled, 429 + Retry-After. */
export function login(client: HttpClient, request: LoginRequest) {
  return client.post<LoginResponse>('/api/auth/login', request, { auth: false });
}

/** `POST /api/auth/refresh` (rotation: the presented token dies on success). */
export function refresh(client: HttpClient, refreshToken: string, timeoutMs: number) {
  return client.post<RefreshResponse>(
    '/api/auth/refresh',
    { refreshToken },
    { auth: false, timeoutMs },
  );
}

/** `POST /api/auth/mfa/verify` with the pending token: 401 wrong code, 409, 429 + Retry-After. */
export function verifyMfa(client: HttpClient, pendingAccessToken: string, code: string) {
  return client.post<MfaVerifyResponse>(
    '/api/auth/mfa/verify',
    { code },
    { auth: false, headers: bearer(pendingAccessToken) },
  );
}

/** `POST /api/auth/change-password` with the pending token: 401 wrong current password, 422. */
export function changePassword(
  client: HttpClient,
  pendingAccessToken: string,
  request: ChangePasswordRequest,
) {
  return client.post<LoginResponse>('/api/auth/change-password', request, {
    auth: false,
    headers: bearer(pendingAccessToken),
  });
}

/** `POST /api/auth/logout`: needs a VALID access token (a pending one is allowed); 204. */
export function logout(
  client: HttpClient,
  accessToken: string,
  refreshToken: string,
  timeoutMs: number,
) {
  return client.post<void>(
    '/api/auth/logout',
    { refreshToken },
    { auth: false, headers: bearer(accessToken), timeoutMs },
  );
}
