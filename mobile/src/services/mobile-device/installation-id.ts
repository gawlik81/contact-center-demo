import { randomUUID } from 'expo-crypto';
import * as SecureStore from 'expo-secure-store';

/** SecureStore key of the installation id; letters, digits, `.`, `-`, `_` only. */
export const INSTALLATION_ID_KEY = 'cc.device.installationId';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export interface InstallationIdSource {
  get(): Promise<string>;
}

/**
 * The id of this app installation (`installationId` of BE-350; 8 of its characters end up in the
 * Twilio identity, ADR-18). A random UUID made once and kept across sign-outs: it names the
 * installation, not the agent, so the server replaces the row of the last agent on a shared
 * phone. Gone with the app's data (no backup, `allowBackup: false`). When the Keystore cannot keep
 * it, the id lives for this process only and the next start registers a new installation (the
 * server revokes the old row of the agent).
 */
export function createInstallationIdSource(
  store: Pick<typeof SecureStore, 'getItemAsync' | 'setItemAsync'> = SecureStore,
  newId: () => string = randomUUID,
): InstallationIdSource {
  let cached: Promise<string> | null = null;
  const load = async (): Promise<string> => {
    try {
      const stored = await store.getItemAsync(INSTALLATION_ID_KEY);
      if (stored && UUID.test(stored)) return stored.toLowerCase();
    } catch {
      // Unreadable: a new id below.
    }
    const id = newId().toLowerCase();
    try {
      await store.setItemAsync(INSTALLATION_ID_KEY, id);
    } catch {
      // Keystore unavailable: memory only (see above).
    }
    return id;
  };
  return {
    get: () => {
      cached ??= load().catch((error: unknown) => {
        cached = null;
        throw error;
      });
      return cached;
    },
  };
}

export const installationId = createInstallationIdSource();
