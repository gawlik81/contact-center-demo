import 'i18next';

import type pl from './locales/pl.json';

// Typed keys: `t('home.serverHeading')` is checked at compile time against the Polish source file.
declare module 'i18next' {
  interface CustomTypeOptions {
    defaultNS: 'translation';
    resources: { translation: typeof pl };
  }
}
