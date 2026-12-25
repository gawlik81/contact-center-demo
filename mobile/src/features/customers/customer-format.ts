import type { Customer } from '@/services/customers';
import { parseServerInstant, type ServerInstant } from '@/shared/time/server-instant';

/**
 * What names a customer on a row or the card: first and last name, else the external id, the
 * first phone number, the first e-mail; null when there is none of them (the screen then shows
 * `customers.search.noName`).
 */
export function displayNameOf(customer: Customer): string | null {
  const name = [customer.firstName, customer.lastName].filter(Boolean).join(' ');
  return name || customer.externalId || customer.phones[0] || customer.emails[0] || null;
}

const formatters = new Map<string, Intl.DateTimeFormat>();

function formatter(language: string, withYear: boolean): Intl.DateTimeFormat | null {
  const key = `${language}|${withYear}`;
  let cached = formatters.get(key);
  if (!cached) {
    try {
      // Explicit fields instead of dateStyle / timeStyle: the narrowest Intl surface of Hermes.
      cached = new Intl.DateTimeFormat(language, {
        day: 'numeric',
        month: 'short',
        ...(withYear ? { year: 'numeric' } : {}),
        hour: '2-digit',
        minute: '2-digit',
      });
    } catch {
      return null;
    }
    formatters.set(key, cached);
  }
  return cached;
}

/**
 * A server instant as a short local date and time in the app language (e.g. `4 lis, 11:15`); the
 * year is added when it is not the current one. Null when the value is not a usable instant.
 */
export function formatServerDateTime(
  value: ServerInstant | null | undefined,
  language: string,
  now: number = Date.now(),
): string | null {
  const ms = parseServerInstant(value);
  if (ms === null) return null;
  const date = new Date(ms);
  const withYear = date.getFullYear() !== new Date(now).getFullYear();
  const format = formatter(language, withYear);
  if (format) {
    try {
      return format.format(date);
    } catch {
      // Falls through to the plain form below.
    }
  }
  const pad = (n: number) => String(n).padStart(2, '0');
  return (
    `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ` +
    `${pad(date.getHours())}:${pad(date.getMinutes())}`
  );
}

/** Whole minutes and the remaining seconds of a duration. */
export function durationParts(totalSeconds: number): { minutes: number; seconds: number } {
  const whole = Math.max(0, Math.round(totalSeconds));
  return { minutes: Math.floor(whole / 60), seconds: whole % 60 };
}
