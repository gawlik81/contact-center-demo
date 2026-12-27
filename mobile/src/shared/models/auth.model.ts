// Copied from the web app (frontend/src/app/core/services/auth.service.ts,
// core/models/jwt-payload.model.ts, features/auth/services/public-tenant.service.ts) and the backend
// DTOs in api/auth/dto. Keep in sync by hand; the backend is the source of truth.

export type UserRole = 'SUPER_ADMIN' | 'ADMIN' | 'SUPERVISOR' | 'AGENT';

export interface JwtPayload {
  sub: string;
  iss: string;
  iat: number;
  exp: number;
  tenant_id?: string;
  tenant_name?: string;
  user_id: string;
  role: UserRole;
  email: string;
  mfaVerified: boolean;
}

/** `POST /api/public/tenants-by-email` */
export interface TenantsByEmailRequest {
  email: string;
}

export interface PublicTenant {
  id: string;
  name: string;
  /**
   * The tenant's mobile app switch (BE-407). Only `false` blocks the sign-in before the password;
   * a missing value (older server) lets it go on, the device registration then says 403.
   */
  mobileAppEnabled?: boolean;
}

export interface TenantsByEmailResponse {
  tenants: PublicTenant[];
  superAdminAccount: boolean;
}

/** `POST /api/auth/login` */
export interface LoginRequest {
  tenantId: string;
  email: string;
  password: string;
}

/**
 * Body of `POST /api/auth/login`, `/api/auth/refresh` and `/api/auth/change-password`. When
 * `mfaRequired` or `passwordResetRequired` is set the tokens are PENDING: they are only good for
 * finishing the login (mfa/verify, change-password, logout) and must never be stored as a session.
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

/** `POST /api/auth/refresh` */
export interface RefreshRequest {
  refreshToken: string;
}

/** `POST /api/auth/logout` */
export interface LogoutRequest {
  refreshToken: string;
}

/** `POST /api/auth/mfa/verify` */
export interface MfaVerifyRequest {
  code: string;
}

/** Body of `POST /api/auth/mfa/verify` (no refresh token: the one from login stays valid). */
export interface MfaVerifyResponse {
  accessToken: string;
  tokenType?: string;
  /** Only when an admin forced a password reset after the login started: the token is pending. */
  passwordResetRequired?: boolean;
}

/** `POST /api/auth/change-password` */
export interface ChangePasswordRequest {
  currentPassword: string;
  newPassword: string;
}
