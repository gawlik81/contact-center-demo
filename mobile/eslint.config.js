// https://docs.expo.dev/guides/using-eslint/
const { defineConfig } = require('eslint/config');
const expoConfig = require('eslint-config-expo/flat');
const prettierConfig = require('eslint-config-prettier');

const NATIVE_EXCLUDED =
  'Excluded from autolinking (mobile/README.md, "Moduły natywne wyłączone z autolinkingu"): ' +
  'add the native module with npx expo install and remove it from expo.autolinking.exclude first.';

module.exports = defineConfig([
  expoConfig,
  prettierConfig,
  {
    ignores: ['android/*', 'ios/*', '.expo/*', 'coverage/*', 'dist/*', 'expo-env.d.ts'],
  },
  {
    rules: {
      // Tokens, passwords, codes and personal data must never reach the device log (MOB-006,
      // R36-06): no console at all, also not warn / error (they reach logcat in release builds).
      // Crash reporting without PII comes with MOB-018.
      'no-console': 'error',
      // These native modules are excluded from autolinking (package.json expo.autolinking.exclude,
      // see README "Moduły natywne wyłączone z autolinkingu"): importing them would crash at
      // runtime, as would the expo-router layouts that need them.
      'no-restricted-imports': [
        'error',
        {
          paths: [
            { name: 'expo-router', importNames: ['JSStack'], message: NATIVE_EXCLUDED },
            { name: 'expo-router/drawer', message: NATIVE_EXCLUDED },
            { name: 'expo-router/js-stack', message: NATIVE_EXCLUDED },
          ],
          patterns: [
            {
              group: [
                '@react-navigation/stack',
                '@react-navigation/stack/*',
                '@react-navigation/drawer',
                '@react-navigation/drawer/*',
                'react-native-reanimated',
                'react-native-reanimated/*',
                'react-native-worklets',
                'react-native-worklets/*',
                'react-native-gesture-handler',
                'react-native-gesture-handler/*',
                'react-native-screens/reanimated',
                'react-native-screens/gesture-handler',
              ],
              message: NATIVE_EXCLUDED,
            },
          ],
        },
      ],
    },
  },
]);
