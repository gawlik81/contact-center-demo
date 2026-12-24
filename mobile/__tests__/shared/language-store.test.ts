import { LANGUAGE_KEY, readStoredLanguage } from '@/shared/i18n/language-store';

import { secureStoreValues } from '../support/secure-store';

beforeEach(() => secureStoreValues().clear());

function freshI18n() {
  let module: typeof import('@/shared/i18n') | undefined;
  jest.isolateModules(() => {
    // eslint-disable-next-line @typescript-eslint/no-require-imports -- a fresh copy per start.
    module = require('@/shared/i18n');
  });
  return module!;
}

describe('language choice (MOB-006)', () => {
  it('is stored when the agent picks a language', async () => {
    const { changeAppLanguage, default: i18n } = freshI18n();

    await changeAppLanguage('uk');

    expect(i18n.language).toBe('uk');
    expect(secureStoreValues().get(LANGUAGE_KEY)).toBe('uk');
  });

  it('wins over the device language at the next start', () => {
    // The device language of the tests is Polish (jest.setup.ts).
    secureStoreValues().set(LANGUAGE_KEY, 'de');

    expect(freshI18n().default.language).toBe('de');
  });

  it('falls back to the device language when nothing (or garbage) is stored', () => {
    expect(freshI18n().default.language).toBe('pl');

    secureStoreValues().set(LANGUAGE_KEY, 'xx');
    expect(readStoredLanguage()).toBeNull();
    expect(freshI18n().default.language).toBe('pl');
  });
});
