// Copied from frontend/src/app/core/models/language.model.ts (same set and default as the web app).

export type SupportedLanguage = 'pl' | 'en' | 'de' | 'uk';

export const SUPPORTED_LANGUAGES: readonly SupportedLanguage[] = ['pl', 'en', 'de', 'uk'];

export const DEFAULT_LANGUAGE: SupportedLanguage = 'pl';

export function isSupportedLanguage(value: unknown): value is SupportedLanguage {
  return typeof value === 'string' && (SUPPORTED_LANGUAGES as readonly string[]).includes(value);
}
