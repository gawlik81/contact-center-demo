import '@/shared/i18n';
import '@/bootstrap/session-data';

import { Stack } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import { SafeAreaProvider } from 'react-native-safe-area-context';

import { session, useSession } from '@/features/auth/use-session';
import { acw } from '@/features/disposition/acw';
import { startLiveStatus } from '@/features/status/agent-status';
import { startVoice } from '@/features/voice/voice';
import { drainOnReconnect, type SessionState } from '@/services/auth';
import { reactNativeNetwork } from '@/services/realtime/realtime';
import { headerOptions, useThemeColors } from '@/shared/ui';

/** The one screen each session state may show; any other screen redirects there. */
function homeOf(state: SessionState): string {
  switch (state.kind) {
    case 'restoring':
    case 'unreachable':
      return 'session';
    case 'signedOut':
      return 'sign-in/index';
    case 'pending':
      return state.step === 'passwordChange' ? 'change-password' : 'verify-code';
    case 'signedIn':
      // The tabs group; its first tab (Status, `(tabs)/index`) opens.
      return '(tabs)';
  }
}

export default function RootLayout() {
  const { t } = useTranslation();
  const colors = useThemeColors();
  const state = useSession();
  const redirectTo = homeOf(state);

  useEffect(() => {
    void session.restore();
  }, []);

  // The live connection (`/ws-native`) and the agent status follow the session and the app state
  // by themselves (MOB-007): connected only while signed in and in the foreground.
  useEffect(() => startLiveStatus(), []);

  // Pending after-contact work (MOB-009) follows the session: read when it starts (also after the
  // app was killed), on every reconnect and on return to the foreground.
  useEffect(() => {
    acw.start();
    return () => acw.stop();
  }, []);

  // The phone's voice channel (MOB-010): device and Voice registration while signed in, incoming
  // invites rejected while nobody is.
  useEffect(() => startVoice(), []);

  // Sign-outs made offline are closed on the server once the network is back (MOB-010).
  useEffect(() => drainOnReconnect(reactNativeNetwork, () => session.drainRevocations()), []);

  return (
    <SafeAreaProvider>
      <StatusBar style="auto" />
      <Stack
        screenOptions={{
          ...headerOptions(colors),
          contentStyle: { backgroundColor: colors.surfacePage },
        }}
      >
        {/* Signed in: bottom tabs Status, Customers, Account; each tab has its own header. The
            after-contact form (MOB-009) opens over the tabs with a back arrow. */}
        <Stack.Protected guard={state.kind === 'signedIn'} redirectTo={redirectTo}>
          <Stack.Screen name="(tabs)" options={{ headerShown: false }} />
          <Stack.Screen name="acw/[id]" options={{ title: t('acw.title') }} />
        </Stack.Protected>

        {/* Cold start and a stored session waiting for the server. */}
        <Stack.Protected
          guard={state.kind === 'restoring' || state.kind === 'unreachable'}
          redirectTo={redirectTo}
        >
          <Stack.Screen name="session" options={{ headerShown: false, animation: 'fade' }} />
        </Stack.Protected>

        {/* Sign-in: e-mail -> organization (when several) -> password. */}
        <Stack.Protected guard={state.kind === 'signedOut'} redirectTo={redirectTo}>
          <Stack.Screen name="sign-in/index" options={{ headerShown: false, animation: 'fade' }} />
          <Stack.Screen name="sign-in/organization" options={{ headerShown: false }} />
          <Stack.Screen name="sign-in/password" options={{ headerShown: false }} />
        </Stack.Protected>

        {/* Unfinished login (BE-347): forced password change first, then the TOTP code. */}
        <Stack.Protected
          guard={state.kind === 'pending' && state.step === 'passwordChange'}
          redirectTo={redirectTo}
        >
          <Stack.Screen name="change-password" options={{ headerShown: false }} />
        </Stack.Protected>
        <Stack.Protected
          guard={state.kind === 'pending' && state.step === 'mfa'}
          redirectTo={redirectTo}
        >
          <Stack.Screen name="verify-code" options={{ headerShown: false }} />
        </Stack.Protected>

        <Stack.Screen name="+not-found" options={{ title: t('notFound.title') }} />
      </Stack>
    </SafeAreaProvider>
  );
}
