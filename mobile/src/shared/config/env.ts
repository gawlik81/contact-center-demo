import Constants from 'expo-constants';

export type AppVariant = 'development' | 'staging' | 'production';

export interface AppEnv {
  variant: AppVariant;
  /** Origin of the backend API, without a trailing slash. */
  apiBaseUrl: string;
}

const VARIANTS: readonly AppVariant[] = ['development', 'staging', 'production'];

/**
 * Reads the build-time `extra` written by app.config.ts. app.config.ts validates the values at
 * build time; this check guards against a build made without it.
 */
export function readAppEnv(extra: unknown): AppEnv {
  const record = (typeof extra === 'object' && extra !== null ? extra : {}) as Record<
    string,
    unknown
  >;
  const variant = record.appVariant;
  const apiBaseUrl = record.apiBaseUrl;
  if (typeof variant !== 'string' || !(VARIANTS as readonly string[]).includes(variant)) {
    throw new Error('App config: extra.appVariant is missing or invalid');
  }
  if (typeof apiBaseUrl !== 'string' || !/^https?:\/\/[^/]+$/.test(apiBaseUrl)) {
    throw new Error('App config: extra.apiBaseUrl is missing or invalid');
  }
  if (variant !== 'development' && !apiBaseUrl.startsWith('https://')) {
    throw new Error(`App config: the ${variant} variant needs an https API`);
  }
  return { variant: variant as AppVariant, apiBaseUrl };
}

export const appEnv: AppEnv = readAppEnv(Constants.expoConfig?.extra);

/** App version from app.config.ts (`version`), sent with the device registration (MOB-010). */
export const appVersion: string = Constants.expoConfig?.version ?? '0.0.0';
