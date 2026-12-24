import * as SecureStore from 'expo-secure-store';

/**
 * Where the refresh token of a FINISHED login lives between app starts (ADR-22). Pending tokens
 * (MFA / password change not done) and the access token are memory only and never reach it.
 */
export interface RefreshTokenStore {
  load(): Promise<string | null>;
  save(refreshToken: string): Promise<void>;
  clear(): Promise<void>;
}

/** SecureStore key; letters, digits, `.`, `-`, `_` only. */
export const REFRESH_TOKEN_KEY = 'cc.session.refreshToken';

/**
 * expo-secure-store: on Android a value encrypted with a key held in the Android Keystore, in the
 * app's private storage; backups are off (`allowBackup: false`, app.config.ts). No biometrics.
 */
export const secureRefreshTokenStore: RefreshTokenStore = {
  load: () => SecureStore.getItemAsync(REFRESH_TOKEN_KEY),
  save: (refreshToken) => SecureStore.setItemAsync(REFRESH_TOKEN_KEY, refreshToken),
  clear: () => SecureStore.deleteItemAsync(REFRESH_TOKEN_KEY),
};
