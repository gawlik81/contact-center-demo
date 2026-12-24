import * as SecureStore from 'expo-secure-store';

import { isSupportedLanguage, type SupportedLanguage } from '@/shared/models/language.model';

/**
 * The language the agent chose in the app (MOB-006), kept across starts. SecureStore is used for
 * this small, non-secret value so the app needs no second storage module; the synchronous read
 * lets the first render use the stored language (no flash of the device language). Not session
 * data: it survives sign-out.
 */
export const LANGUAGE_KEY = 'cc.app.language';

export function readStoredLanguage(): SupportedLanguage | null {
  try {
    const value = SecureStore.getItem(LANGUAGE_KEY);
    return isSupportedLanguage(value) ? value : null;
  } catch {
    return null;
  }
}

export async function storeLanguage(language: SupportedLanguage): Promise<void> {
  try {
    await SecureStore.setItemAsync(LANGUAGE_KEY, language);
  } catch {
    // The choice still applies now; the next start falls back to the device language.
  }
}
