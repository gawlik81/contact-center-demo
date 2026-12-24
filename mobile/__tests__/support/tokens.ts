const ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_';

/** Base64url of the UTF-8 bytes of `text`, no padding. */
function base64Url(text: string): string {
  const bytes = unescape(encodeURIComponent(text))
    .split('')
    .map((c) => c.charCodeAt(0));
  let out = '';
  for (let i = 0; i < bytes.length; i += 3) {
    const [a = 0, b = 0, c = 0] = bytes.slice(i, i + 3);
    const n = (a << 16) | (b << 8) | c;
    const chars = [18, 12, 6, 0].map((shift) => ALPHABET[(n >> shift) & 63]);
    out += chars.slice(0, Math.min(4, bytes.length - i + 1)).join('');
  }
  return out;
}

/** Unsigned JWTs with the claims the app reads (the app never checks signatures). */
export function fakeJwt(claims: Record<string, unknown>): string {
  const encode = (value: unknown) => base64Url(JSON.stringify(value));
  return `${encode({ alg: 'RS256', typ: 'JWT' })}.${encode(claims)}.c2lnbmF0dXJl`;
}

let counter = 0;

export interface AccessTokenOptions {
  role?: string;
  /** BE-347 values; any other string tests the unknown-step path. */
  pending?: 'MFA' | 'PASSWORD_CHANGE' | (string & {});
  /** Seconds from now (default 900, the backend access TTL). */
  expiresIn?: number;
  now?: number;
  email?: string;
  tenantName?: string;
}

/** A distinct access token each call (a `jti` counter), like the backend issues. */
export function accessToken(options: AccessTokenOptions = {}): string {
  const now = options.now ?? Date.now();
  counter++;
  return fakeJwt({
    sub: options.email ?? 'anna.agent@example.com',
    iss: 'contact-center',
    iat: Math.floor(now / 1000),
    exp: Math.floor(now / 1000) + (options.expiresIn ?? 900),
    jti: `jti-${counter}`,
    user_id: '7d3f4a2e-0000-4000-8000-000000000001',
    role: options.role ?? 'AGENT',
    email: options.email ?? 'anna.agent@example.com',
    tenant_id: '11111111-2222-4333-8444-555555555555',
    tenant_name: options.tenantName ?? 'Żółta Łódź sp. z o.o.',
    mfaVerified: options.pending !== 'MFA',
    sid: 'aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee',
    ...(options.pending ? { pending: options.pending } : {}),
  });
}

/** A distinct refresh token each call (the backend uses random UUIDs). */
export function refreshToken(): string {
  counter++;
  return `rt-${counter}-0b6f6c2e-4f1e-4b8e-9d0a-${String(counter).padStart(12, '0')}`;
}
