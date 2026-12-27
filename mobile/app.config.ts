import type { ConfigContext, ExpoConfig } from 'expo/config';

import { resolveAppVariant } from './config/app-variant';
import { googleServicesFileFor } from './plugins/withGoogleServicesFile';

const fontFile = (pkg: string, face: string) =>
  `./node_modules/@expo-google-fonts/${pkg}/${face}/${pkg === 'geist' ? 'Geist' : 'GeistMono'}_${face}.ttf`;

/** Faces of the DESIGN.md type roles: Geist 400/500/600, Geist Mono 500/700 (`value`). */
const GEIST = {
  fontFamily: 'Geist',
  fontDefinitions: [
    { path: fontFile('geist', '400Regular'), weight: 400 },
    { path: fontFile('geist', '500Medium'), weight: 500 },
    { path: fontFile('geist', '600SemiBold'), weight: 600 },
    { path: fontFile('geist', '700Bold'), weight: 700 },
  ],
};
const GEIST_MONO = {
  fontFamily: 'GeistMono',
  fontDefinitions: [
    { path: fontFile('geist-mono', '400Regular'), weight: 400 },
    { path: fontFile('geist-mono', '500Medium'), weight: 500 },
    { path: fontFile('geist-mono', '700Bold'), weight: 700 },
  ],
};

/**
 * Expo config of the agent app. Variants and their validation: config/app-variant.js.
 *
 * Twilio Voice (MOB-010): the SDK's config plugin plus Firebase. google-services.json stays
 * outside the repository: its path comes from CC_GOOGLE_SERVICES_FILE, and
 * plugins/withGoogleServicesFile.js fails the prebuild with a clear message without it.
 */
export default ({ config, projectRoot }: ConfigContext): ExpoConfig => {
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
      // Only a file that exists (else the plugin below stops the prebuild with a clear message).
      googleServicesFile: googleServicesFileFor(process.env, projectRoot),
      // Session secrets live in the Keystore (expo-secure-store, MOB-006); backups would leak state.
      allowBackup: false,
      // Template defaults the app does not use (Google Play declarations, EPIC-36-PLAN §10). The
      // debug build keeps SYSTEM_ALERT_WINDOW from its own manifest for the React Native dev menu.
      blockedPermissions: [
        'android.permission.READ_EXTERNAL_STORAGE',
        'android.permission.WRITE_EXTERNAL_STORAGE',
        'android.permission.SYSTEM_ALERT_WINDOW',
        // Added by NetInfo's manifest; only its Wi-Fi details need it and the app reads none
        // (MOB-007: no SSID, no isWifiEnabled). The library checks the grant before each use.
        'android.permission.ACCESS_WIFI_STATE',
      ],
    },
    plugins: [
      'expo-router',
      'expo-localization',
      // Refresh token and the chosen language (MOB-006). No biometrics (owner decision
      // 2026-12-24, EPIC-36-PLAN §14 q14), so the Face ID text and the permission are not added.
      ['expo-secure-store', { faceIDPermission: false }],
      // Geist / Geist Mono embedded at build time as Android font families (DESIGN.md): no
      // runtime loading, `fontWeight` picks the face. Names used by src/shared/ui/theme.ts.
      ['expo-font', { android: { fonts: [GEIST, GEIST_MONO] } }],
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
      [
        '@twilio/voice-react-native-sdk',
        {
          // The app asks for the microphone, notifications and Bluetooth itself, when the agent
          // chooses to take calls on the phone, with its own explanation (MOB-010).
          launcherPermissionPrompt: false,
          // The SDK default: the app shows over the lock screen so a call can be answered there.
          // MOB-024 narrows what is visible over the lock screen to the call screen.
          launcherWindowFlags: true,
        },
      ],
      './plugins/withGoogleServicesFile.js',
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
