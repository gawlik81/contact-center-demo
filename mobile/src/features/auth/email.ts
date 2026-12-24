/** Longest address SMTP carries (RFC 5321 path limit); longer input cannot be an account. */
export const EMAIL_MAX_LENGTH = 254;

/** Same shape check as the web form (the server validates RFC 5322 itself). */
export function isEmailLike(value: string): boolean {
  return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value);
}

/** Trimmed; the case is kept (the backend compares e-mails case-insensitively). */
export function normalizeEmail(value: string): string {
  return value.trim();
}
