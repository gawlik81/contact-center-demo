import * as SecureStore from 'expo-secure-store';

/** The in-memory SecureStore of jest.setup.ts. */
export function secureStoreValues(): Map<string, string> {
  return (SecureStore as unknown as { __secureStore: Map<string, string> }).__secureStore;
}
