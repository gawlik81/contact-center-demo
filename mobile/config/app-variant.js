// @ts-check
/**
 * Build variants of the agent app (EPIC-36-PLAN §6.1), resolved at build time by app.config.ts.
 * Plain CommonJS without Expo imports: the Expo config loader cannot require a sibling .ts file,
 * and Jest tests it as is.
 *
 * - `development` (default): package `com.kmncontactcenter.agent.dev`, API `http://localhost:8080`
 *   (physical phone over USB with `adb reverse`, backend of the local demo).
 * - `staging` / `production`: CC_API_BASE_URL is required and must be HTTPS.
 */

/** @typedef {'development' | 'staging' | 'production'} AppVariant */
/** @typedef {{ packageSuffix: string, nameSuffix: string, defaultApiBaseUrl?: string }} VariantSettings */

const BASE_PACKAGE = 'com.kmncontactcenter.agent';

/** Name under the launcher icon (owner decision 2026-12-24). */
const APP_NAME = 'KMN Agent';

/** @type {Readonly<Record<AppVariant, VariantSettings>>} */
const VARIANTS = {
  development: {
    packageSuffix: '.dev',
    nameSuffix: ' (dev)',
    defaultApiBaseUrl: 'http://localhost:8080',
  },
  staging: { packageSuffix: '.staging', nameSuffix: ' (staging)' },
  production: { packageSuffix: '', nameSuffix: '' },
};

/** Hosts reachable without TLS, only in the development variant (adb reverse, emulator host). */
const CLEARTEXT_DEV_HOSTS = new Set(['localhost', '127.0.0.1', '10.0.2.2']);

/**
 * @param {string | undefined} raw
 * @returns {AppVariant}
 */
function resolveVariant(raw) {
  const value = raw?.trim() || 'development';
  if (Object.hasOwn(VARIANTS, value)) return /** @type {AppVariant} */ (value);
  throw new Error(`APP_VARIANT must be one of ${Object.keys(VARIANTS).join(', ')}, got "${value}"`);
}

/**
 * The API origin of a variant; throws on anything that could send traffic in clear text.
 * @param {AppVariant} variant
 * @param {string | undefined} raw
 * @returns {string}
 */
function resolveApiBaseUrl(variant, raw) {
  const value = raw?.trim() || VARIANTS[variant].defaultApiBaseUrl;
  if (!value) throw new Error(`CC_API_BASE_URL is required for the ${variant} variant`);
  let url;
  try {
    url = new URL(value);
  } catch {
    throw new Error(`CC_API_BASE_URL is not a valid URL: "${value}"`);
  }
  // IPv6 literals are unsupported: the HTTP client's origin check (originOf) parses host names
  // and IPv4 only, and no environment of this app is addressed by an IPv6 literal.
  if (url.hostname.startsWith('[')) {
    throw new Error(`CC_API_BASE_URL must use a host name or IPv4 address, not IPv6: "${value}"`);
  }
  const cleartextAllowed = variant === 'development' && CLEARTEXT_DEV_HOSTS.has(url.hostname);
  if (url.protocol !== 'https:' && !(url.protocol === 'http:' && cleartextAllowed)) {
    throw new Error(`CC_API_BASE_URL must use https for the ${variant} variant: "${value}"`);
  }
  if (url.username || url.password) {
    throw new Error('CC_API_BASE_URL must not contain credentials');
  }
  if (url.pathname !== '/' || url.search || url.hash) {
    throw new Error(`CC_API_BASE_URL must be an origin without a path: "${value}"`);
  }
  return url.origin;
}

/**
 * ABIs to build; arm64 only by default (physical phones), CI adds x86_64 for the emulator.
 * @param {string | undefined} raw
 * @returns {string[]}
 */
function resolveBuildArchs(raw) {
  const archs = (raw ?? '')
    .split(',')
    .map((a) => a.trim())
    .filter(Boolean);
  return archs.length > 0 ? archs : ['arm64-v8a'];
}

/**
 * Everything app.config.ts needs from the environment (APP_VARIANT, CC_API_BASE_URL,
 * CC_ANDROID_ARCHS).
 * @param {Readonly<Record<string, string | undefined>>} env
 */
function resolveAppVariant(env) {
  const variant = resolveVariant(env.APP_VARIANT);
  const settings = VARIANTS[variant];
  return {
    variant,
    name: `${APP_NAME}${settings.nameSuffix}`,
    androidPackage: `${BASE_PACKAGE}${settings.packageSuffix}`,
    scheme: `kmnagent${settings.packageSuffix.replace('.', '')}`,
    apiBaseUrl: resolveApiBaseUrl(variant, env.CC_API_BASE_URL),
    buildArchs: resolveBuildArchs(env.CC_ANDROID_ARCHS),
  };
}

module.exports = {
  APP_NAME,
  BASE_PACKAGE,
  CLEARTEXT_DEV_HOSTS,
  VARIANTS,
  resolveApiBaseUrl,
  resolveAppVariant,
  resolveBuildArchs,
  resolveVariant,
};
