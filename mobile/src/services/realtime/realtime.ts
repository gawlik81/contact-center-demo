import { AppState } from 'react-native';

import { session } from '@/services/auth/session';
import { appEnv } from '@/shared/config/env';

import { RealtimeClient, type AppStateSource } from './realtime-client';
import { wsUrlOf } from './ws-protocol';

/** React Native's AppState as the client's foreground signal. */
export const reactNativeAppState: AppStateSource = {
  current: () => AppState.currentState ?? null,
  subscribe: (listener) => {
    const subscription = AppState.addEventListener('change', listener);
    return () => subscription.remove();
  },
};

/** The app's live connection (`/ws-native`); started and stopped by the root layout. */
export const realtime = new RealtimeClient({
  url: wsUrlOf(appEnv.apiBaseUrl),
  session,
  appState: reactNativeAppState,
});
