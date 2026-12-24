/**
 * Intl.PluralRules for i18next plurals (`_one` / `_few` / `_many` / `_other`, MOB-006).
 *
 * Hermes on Android has no Intl.PluralRules: the engine of this build (RN 0.88.2,
 * hermes-android 260318099.0.5, `react-native/sdks/hermes-engine/version.properties`) implements
 * only Intl.Collator, Intl.DateTimeFormat, Intl.NumberFormat, getCanonicalLocales and
 * supportedLocalesOf (checked 2026-12-24 in libhermesvm.so and the com.facebook.hermes.intl
 * classes of the AAR; no PluralRules, no Locale). Without it i18next cannot tell the Polish and
 * Ukrainian few / many forms apart.
 *
 * `polyfill.js` installs only when the engine lacks a usable Intl.PluralRules (it keeps the
 * native one under Jest / Node). Locale data: the app languages only.
 */
import '@formatjs/intl-pluralrules/polyfill.js';
import '@formatjs/intl-pluralrules/locale-data/de.js';
import '@formatjs/intl-pluralrules/locale-data/en.js';
import '@formatjs/intl-pluralrules/locale-data/pl.js';
import '@formatjs/intl-pluralrules/locale-data/uk.js';
