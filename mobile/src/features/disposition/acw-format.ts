import type { TFunction } from 'i18next';

import type { PendingAcw } from '@/services/contacts';

import type { DispositionChoice } from './acw-store';

/** Who the call was with: the customer's name, else the number, else a neutral text. */
export function callerOf(t: TFunction, acw: PendingAcw): string {
  return acw.customerName ?? acw.customerIdentifier ?? t('acw.unknownCaller');
}

/** Label of a code: as configured, or the translated system code of the fallback list. */
export function choiceLabel(t: TFunction, choice: DispositionChoice): string {
  if (choice.label !== null) return choice.label;
  return t(`acw.fallbackCodes.${choice.code as 'OTHER'}`, { defaultValue: choice.code });
}

const formatters = new Map<string, Intl.DateTimeFormat | null>();

function formatter(language: string, part: 'date' | 'time'): Intl.DateTimeFormat | null {
  const key = `${language}|${part}`;
  if (!formatters.has(key)) {
    try {
      // Explicit fields instead of dateStyle / timeStyle: the narrowest Intl surface of Hermes.
      formatters.set(
        key,
        new Intl.DateTimeFormat(
          language,
          part === 'date'
            ? { weekday: 'short', day: 'numeric', month: 'long', year: 'numeric' }
            : { hour: '2-digit', minute: '2-digit' },
        ),
      );
    } catch {
      formatters.set(key, null);
    }
  }
  return formatters.get(key) ?? null;
}

const pad = (n: number) => String(n).padStart(2, '0');

/** The calendar day of an epoch-ms instant on the device, e.g. "pt., 25 grudnia 2026". */
export function formatDay(ms: number, language: string): string {
  const date = new Date(ms);
  try {
    const format = formatter(language, 'date');
    if (format) return format.format(date);
  } catch {
    // Falls through to the plain form.
  }
  return `${pad(date.getDate())}.${pad(date.getMonth() + 1)}.${date.getFullYear()}`;
}

/** The time of day of an epoch-ms instant on the device, e.g. "14:35". */
export function formatTimeOfDay(ms: number, language: string): string {
  const date = new Date(ms);
  try {
    const format = formatter(language, 'time');
    if (format) return format.format(date);
  } catch {
    // Falls through to the plain form.
  }
  return `${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

/** Day and time together (callback confirmations). */
export function formatDayTime(ms: number, language: string): string {
  return `${formatDay(ms, language)}, ${formatTimeOfDay(ms, language)}`;
}
