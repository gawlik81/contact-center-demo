// Build-time config the app reads from expo-constants (app.config.ts `extra`), fixed for tests.
jest.mock('expo-constants', () => ({
  __esModule: true,
  default: {
    expoConfig: {
      name: 'KMN Agent (dev)',
      version: '0.1.0',
      extra: { appVariant: 'development', apiBaseUrl: 'http://localhost:8080' },
    },
  },
}));

// Tests decide the language; the device locale must not leak in.
jest.mock('expo-localization', () => ({
  getLocales: () => [{ languageCode: 'pl', languageTag: 'pl-PL' }],
}));

// expo-secure-store has no native module under Jest: an in-memory Keystore double. Tests read it
// through `__secureStore` (e.g. to check what was stored and that nothing else is).
jest.mock('expo-secure-store', () => {
  const values = new Map<string, string>();
  return {
    __esModule: true,
    __secureStore: values,
    getItem: jest.fn((key: string) => values.get(key) ?? null),
    setItem: jest.fn((key: string, value: string) => {
      values.set(key, value);
    }),
    getItemAsync: jest.fn(async (key: string) => values.get(key) ?? null),
    setItemAsync: jest.fn(async (key: string, value: string) => {
      values.set(key, value);
    }),
    deleteItemAsync: jest.fn(async (key: string) => {
      values.delete(key);
    }),
  };
});

// NetInfo has no native module under Jest: the library's own mock (online, no events). Tests that
// drive the network replace `addEventListener` (see __tests__/app/status-screen.test.tsx).
jest.mock('@react-native-community/netinfo', () =>
  // eslint-disable-next-line @typescript-eslint/no-require-imports -- jest.mock factories cannot import.
  require('@react-native-community/netinfo/jest/netinfo-mock.js'),
);

// The native date and time dialogs (MOB-009) have no native module under Jest. Tests answer them
// through `DateTimePickerAndroid.open` (props.onValueChange / props.onDismiss).
jest.mock('@react-native-community/datetimepicker', () => ({
  __esModule: true,
  default: () => null,
  DateTimePickerAndroid: { open: jest.fn(), dismiss: jest.fn(async () => true) },
}));
