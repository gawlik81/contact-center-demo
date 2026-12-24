import { useFocusEffect } from 'expo-router';
import { useCallback } from 'react';
import { BackHandler } from 'react-native';

import { session } from './use-session';

/**
 * System Back on an unfinished-login step leaves the login (revoked on the server), back to the
 * e-mail step, instead of closing the app with a pending session in memory.
 */
export function useCancelSignInOnBack(enabled = true): void {
  useFocusEffect(
    useCallback(() => {
      if (!enabled) return undefined;
      const subscription = BackHandler.addEventListener('hardwareBackPress', () => {
        void session.cancelPendingSignIn();
        return true;
      });
      return () => subscription.remove();
    }, [enabled]),
  );
}
