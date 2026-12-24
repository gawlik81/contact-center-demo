import { decodeJwtPayload, isExpiring, readAccessClaims } from '@/services/auth';

import { accessToken, fakeJwt } from '../../support/tokens';

describe('readAccessClaims', () => {
  it('reads the claims the app uses, UTF-8 included', () => {
    const now = Date.UTC(2026, 11, 24, 12, 0, 0);
    const claims = readAccessClaims(accessToken({ pending: 'MFA', now }));

    expect(claims).toEqual({
      userId: '7d3f4a2e-0000-4000-8000-000000000001',
      email: 'anna.agent@example.com',
      role: 'AGENT',
      tenantId: '11111111-2222-4333-8444-555555555555',
      tenantName: 'Żółta Łódź sp. z o.o.',
      exp: now / 1000 + 900,
      iat: now / 1000,
      pending: 'MFA',
    });
  });

  it('a full token has no pending step; an empty tenant reads as null', () => {
    const claims = readAccessClaims(
      fakeJwt({
        user_id: 'u',
        role: 'SUPER_ADMIN',
        exp: 1,
        sub: 'root@example.com',
        tenant_id: '',
      }),
    );

    expect(claims).toMatchObject({ email: 'root@example.com', tenantId: null, pending: null });
  });

  it.each([
    ['not a JWT', 'opaque'],
    ['two parts', 'a.b'],
    ['bad base64url', 'a.%%%.c'],
    ['not JSON', `a.${'bm90IGpzb24'}.c`],
    ['an array', `a.${'WzFd'}.c`],
    ['missing role', fakeJwt({ user_id: 'u', exp: 1 })],
    ['exp as a string', fakeJwt({ user_id: 'u', role: 'AGENT', exp: '1' })],
  ])('returns null for %s', (_name, token) => {
    expect(readAccessClaims(token)).toBeNull();
  });

  it('decodes padded and unpadded payloads alike', () => {
    // {"a":1} in base64url is eyJhIjoxfQ (padding stripped) — with `==` it must read the same.
    expect(decodeJwtPayload('h.eyJhIjoxfQ.s')).toEqual({ a: 1 });
    expect(decodeJwtPayload('h.eyJhIjoxfQ==.s')).toEqual({ a: 1 });
  });
});

describe('isExpiring', () => {
  const now = Date.UTC(2026, 11, 24, 12, 0, 0);

  it('is false well before the expiry and true inside the skew', () => {
    const token = accessToken({ now, expiresIn: 900 });

    expect(isExpiring(token, now)).toBe(false);
    expect(isExpiring(token, now + 869_000)).toBe(false);
    expect(isExpiring(token, now + 870_000)).toBe(true);
    expect(isExpiring(token, now + 899_000, 0)).toBe(false);
  });

  it('treats an unreadable token as expiring', () => {
    expect(isExpiring('opaque', now)).toBe(true);
  });
});
