import type { DispositionTone } from '@/services/contacts';

/**
 * System codes shown when `available-dispositions` cannot be loaded (web `DISPOSITION_CODES`
 * fallback, same codes and order as the backend's system defaults). Labels come from i18n
 * (`acw.fallbackCodes.<code>`); the screen says that the list is the system one.
 */
export const FALLBACK_CODES: readonly { code: FallbackCode; tone: DispositionTone }[] = [
  { code: 'SALE', tone: 'positive' },
  { code: 'NO_INTEREST', tone: 'negative' },
  { code: 'CALLBACK', tone: 'warning' },
  { code: 'WRONG_NUMBER', tone: 'neutral' },
  { code: 'TECH_ISSUE', tone: 'neutral' },
  { code: 'OTHER', tone: 'neutral' },
];

export type FallbackCode =
  'SALE' | 'NO_INTEREST' | 'CALLBACK' | 'WRONG_NUMBER' | 'TECH_ISSUE' | 'OTHER';

/** Longest note the form accepts (web disposition panel `maxlength`; the backend allows 5000). */
export const MAX_NOTES_LENGTH = 1000;
