import NetInfo from '@react-native-community/netinfo';
import { AppState } from 'react-native';

import { session } from '@/services/auth/session';
import { appEnv } from '@/shared/config/env';

import { RealtimeClient, type AppStateSource, type NetworkSource } from './realtime-client';
import { wsUrlOf } from './ws-protocol';

/** React Native's AppState as the client's foreground signal. */
export const reactNativeAppState: AppStateSource = {
  current: () => AppState.currentState ?? null,
  subscribe: (listener) => {
    const subscription = AppState.addEventListener('change', listener);
    return () => subscription.remove();
  },
};

// Only the OS network state is used: no reachability probe to a third-party URL (privacy, and a
// demo network may have no internet while the server is reachable). No Wi-Fi SSID either.
NetInfo.configure({ reachabilityShouldRun: () => false, shouldFetchWiFiSSID: false });

/** Last OS answer; unknown (null) counts as online, so the connect itself decides. */
let lastOnline = true;

/** NetInfo as the network signal: online unless the OS says there is no connection. */
export const reactNativeNetwork: NetworkSource = {
  isOnline: () => lastOnline,
  subscribe: (listener) =>
    NetInfo.addEventListener((state) => {
      lastOnline = state.isConnected !== false;
      listener(lastOnline);
    }),
};

/** The app's live connection (`/ws-native`); started and stopped by the root layout. */
export const realtime = new RealtimeClient({
  url: wsUrlOf(appEnv.apiBaseUrl),
  session,
  appState: reactNativeAppState,
  network: reactNativeNetwork,
});
