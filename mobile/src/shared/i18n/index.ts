import './plural-rules';

import { getLocales } from 'expo-localization';
import { createInstance } from 'i18next';
import { initReactI18next } from 'react-i18next';

import {
  DEFAULT_LANGUAGE,
  isSupportedLanguage,
  type SupportedLanguage,
} from '@/shared/models/language.model';

import { readStoredLanguage, storeLanguage } from './language-store';
import de from './locales/de.json';
import en from './locales/en.json';
import pl from './locales/pl.json';
import uk from './locales/uk.json';

export const resources = {
  pl: { translation: pl },
  en: { translation: en },
  de: { translation: de },
  uk: { translation: uk },
} as const satisfies Record<SupportedLanguage, { translation: unknown }>;

/**
 * First device language the app supports, else Polish (same default as the web app). Used until
 * the agent picks a language in the app (then the stored choice wins).
 */
export function resolveDeviceLanguage(
  locales: readonly { languageCode: string | null }[],
): SupportedLanguage {
  for (const locale of locales) {
    if (isSupportedLanguage(locale.languageCode)) return locale.languageCode;
  }
  return DEFAULT_LANGUAGE;
}

const i18n = createInstance();

// Synchronous init: resources are bundled, so the first render already has the texts.
void i18n.use(initReactI18next).init({
  resources,
  lng: readStoredLanguage() ?? resolveDeviceLanguage(getLocales()),
  fallbackLng: DEFAULT_LANGUAGE,
  interpolation: { escapeValue: false },
  returnNull: false,
});

/** Switches the UI language and remembers the choice for the next start. */
export async function changeAppLanguage(language: SupportedLanguage): Promise<void> {
  await i18n.changeLanguage(language);
  await storeLanguage(language);
}

export default i18n;
