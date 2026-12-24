/* eslint-disable @typescript-eslint/no-require-imports -- jest.isolateModules loads fresh copies. */
/**
 * Hermes (the app's engine) has no Intl.PluralRules (see src/shared/i18n/plural-rules.ts); Node
 * has one. These tests remove it, as on the phone, and check the polyfill brings the Polish and
 * Ukrainian few / many forms back.
 */
type IntlWithPlurals = typeof Intl & { PluralRules?: typeof Intl.PluralRules };

const nativePluralRules = Intl.PluralRules;

afterEach(() => {
  (Intl as IntlWithPlurals).PluralRules = nativePluralRules;
});

function loadWithoutNativePluralRules<T>(load: () => T): T {
  Reflect.deleteProperty(Intl, 'PluralRules');
  let result: T | undefined;
  jest.isolateModules(() => {
    result = load();
  });
  return result as T;
}

it('installs Intl.PluralRules when the engine has none, with the app languages', () => {
  loadWithoutNativePluralRules(() => require('@/shared/i18n/plural-rules'));

  const PluralRules = (Intl as IntlWithPlurals).PluralRules;
  expect(PluralRules).toBeDefined();
  expect(PluralRules).not.toBe(nativePluralRules);
  const pl = new PluralRules!('pl');
  expect([1, 2, 5, 22, 25].map((n) => pl.select(n))).toEqual(['one', 'few', 'many', 'few', 'many']);
  const uk = new PluralRules!('uk');
  expect([1, 3, 11, 21].map((n) => uk.select(n))).toEqual(['one', 'few', 'many', 'one']);
  expect(new PluralRules!('de').resolvedOptions().pluralCategories).toEqual(
    expect.arrayContaining(['one', 'other']),
  );
});

it('gives i18next the Polish plural forms of the app texts without a native PluralRules', () => {
  const i18n = loadWithoutNativePluralRules(
    () => require('@/shared/i18n').default as typeof import('@/shared/i18n').default,
  );

  const t = (count: number) => i18n.t('auth.retryInMinutes', { count, lng: 'pl' });
  expect(t(1)).toBe('Spróbuj ponownie za 1 minutę.');
  expect(t(3)).toBe('Spróbuj ponownie za 3 minuty.');
  expect(t(15)).toBe('Spróbuj ponownie za 15 minut.');
  expect(i18n.t('session.nextAttempt', { count: 5, lng: 'uk' })).toBe(
    'Наступна спроба через 5 секунд.',
  );
});

it('keeps a native Intl.PluralRules when there is one', () => {
  jest.isolateModules(() => require('@/shared/i18n/plural-rules'));

  expect(Intl.PluralRules).toBe(nativePluralRules);
});
