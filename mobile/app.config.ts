import type { ConfigContext, ExpoConfig } from 'expo/config';

import { resolveAppVariant } from './config/app-variant';

/**
 * Expo config of the agent app. Variants and their validation: config/app-variant.js.
 *
 * The Twilio Voice config plugin and google-services.json come with MOB-010 (the plugin needs
 * `android.googleServicesFile`); until then the app uses the mock VoiceClient and needs no secrets.
 */
export default ({ config }: ConfigContext): ExpoConfig => {
  const resolved = resolveAppVariant(process.env);

  return {
    ...config,
    name: resolved.name,
    slug: 'kmn-contact-center-agent',
    scheme: resolved.scheme,
    version: '0.1.0',
    orientation: 'portrait',
    userInterfaceStyle: 'automatic',
    platforms: ['android'],
    android: {
      package: resolved.androidPackage,
      versionCode: 1,
      // Session secrets live in the Keystore (expo-secure-store, MOB-006); backups would leak state.
      allowBackup: false,
      // Template defaults the app does not use (Google Play declarations, EPIC-36-PLAN §10). The
      // debug build keeps SYSTEM_ALERT_WINDOW from its own manifest for the React Native dev menu.
      blockedPermissions: [
        'android.permission.READ_EXTERNAL_STORAGE',
        'android.permission.WRITE_EXTERNAL_STORAGE',
        'android.permission.SYSTEM_ALERT_WINDOW',
      ],
    },
    plugins: [
      'expo-router',
      'expo-localization',
      [
        'expo-build-properties',
        {
          android: {
            // compileSdk stays at the React Native 0.88 default (37); targetSdk 36 keeps the
            // Android behaviour verified in the W0 spike (Android 17 changes apply only to 37).
            targetSdkVersion: 36,
            minSdkVersion: 24,
            buildArchs: resolved.buildArchs,
          },
        },
      ],
      './plugins/withEmbeddedDebugBundle.js',
      './plugins/withReleaseSigning.js',
    ],
    experiments: {
      typedRoutes: true,
    },
    extra: {
      appVariant: resolved.variant,
      apiBaseUrl: resolved.apiBaseUrl,
    },
  };
};
