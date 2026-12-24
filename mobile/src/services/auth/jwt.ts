import type { UserRole } from '@/shared/models';

/**
 * Claims of an access token that the app reads (backend JwtService). The signature is NOT checked
 * here: the server checks it on every request; the app only needs the role, the expiry and who is
 * signed in. The token itself is never logged or persisted.
 */
export interface AccessClaims {
  userId: string;
  email: string;
  role: UserRole | (string & {});
  tenantId: string | null;
  tenantName: string | null;
  /** Expiry, epoch seconds (server clock). */
  exp: number;
  /** Issue time, epoch seconds (server clock); with `exp` it gives the lifetime. */
  iat: number | null;
  /** Step of an unfinished login (`MFA`, `PASSWORD_CHANGE`), null on a full token (BE-347). */
  pending: string | null;
}

/** Claims of a well-formed access token, or null (not a JWT, unreadable, missing claims). */
export function readAccessClaims(token: string): AccessClaims | null {
  const payload = decodeJwtPayload(token);
  if (!payload) return null;
  const { user_id: userId, email, role, exp } = payload;
  if (typeof userId !== 'string' || typeof role !== 'string' || typeof exp !== 'number') {
    return null;
  }
  return {
    userId,
    email: typeof email === 'string' ? email : (stringOrNull(payload.sub) ?? ''),
    role,
    tenantId: stringOrNull(payload.tenant_id),
    tenantName: stringOrNull(payload.tenant_name),
    exp,
    iat: typeof payload.iat === 'number' ? payload.iat : null,
    pending: stringOrNull(payload.pending),
  };
}

/**
 * True when the token expires within `skewMs` (default 30 s) or cannot be read, against the clock
 * given. The session itself uses the receipt time + lifetime (device clock independent).
 */
export function isExpiring(token: string, now: number, skewMs = 30_000): boolean {
  const claims = readAccessClaims(token);
  return claims === null || claims.exp * 1000 - skewMs <= now;
}

/** JSON payload of a JWT, or null. Base64url and UTF-8 decoded by hand (no atob on every engine). */
export function decodeJwtPayload(token: string): Record<string, unknown> | null {
  const parts = token.split('.');
  if (parts.length !== 3 || !parts[1]) return null;
  try {
    const json = utf8Decode(base64UrlToBytes(parts[1]));
    const value: unknown = JSON.parse(json);
    return typeof value === 'object' && value !== null && !Array.isArray(value)
      ? (value as Record<string, unknown>)
      : null;
  } catch {
    return null;
  }
}

const ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_';

function base64UrlToBytes(input: string): number[] {
  const clean = input.replace(/=+$/, '');
  const bytes: number[] = [];
  let buffer = 0;
  let bits = 0;
  for (const char of clean) {
    const value = ALPHABET.indexOf(char);
    if (value < 0) throw new Error('Invalid base64url');
    buffer = ((buffer << 6) | value) & 0xffff;
    bits += 6;
    if (bits >= 8) {
      bits -= 8;
      bytes.push((buffer >> bits) & 0xff);
    }
  }
  return bytes;
}

/** UTF-8 bytes to a string; throws (URIError) on malformed input. */
function utf8Decode(bytes: number[]): string {
  return decodeURIComponent(bytes.map((b) => `%${b.toString(16).padStart(2, '0')}`).join(''));
}

function stringOrNull(value: unknown): string | null {
  return typeof value === 'string' && value.length > 0 ? value : null;
}
