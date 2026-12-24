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
