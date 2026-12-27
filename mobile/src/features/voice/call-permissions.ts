import { Linking, PermissionsAndroid, Platform, type Permission } from 'react-native';

/**
 * `granted`; `denied` (may be asked again); `blocked` (Android "don't ask again": only the app's
 * system settings can change it).
 */
export type PermissionState = 'granted' | 'denied' | 'blocked';

/**
 * What a phone needs to take calls (EPIC-36-PLAN §10).
 *
 * TODO(MOB-011 / MOB-024): the full-screen incoming call (USE_FULL_SCREEN_INTENT is special access
 * from Android 14 on, not a runtime permission): check it and open its settings page there.
 */
export interface CallPermissions {
  /** RECORD_AUDIO: without it the SDK skips an incoming call (error 31401, no ring). */
  microphone: PermissionState;
  /** POST_NOTIFICATIONS (Android 13+): the incoming call notification and its buttons. */
  notifications: PermissionState;
  /** BLUETOOTH_CONNECT (Android 12+): a Bluetooth headset; optional. */
  bluetooth: PermissionState;
}

export interface CallPermissionsPort {
  /** Current state without asking (a denied permission reads as `denied`, never `blocked`). */
  check(): Promise<CallPermissions>;
  /** Asks for what is missing (one system dialog per permission). */
  request(): Promise<CallPermissions>;
  /** The app's page in the system settings (the only way back from `blocked`). */
  openSettings(): Promise<void>;
}

/** The phone can ring and the call can be answered: microphone and notifications. */
export function canTakeCalls(permissions: CallPermissions | null): boolean {
  return permissions?.microphone === 'granted' && permissions.notifications === 'granted';
}

const KEYS = ['microphone', 'notifications', 'bluetooth'] as const;

/** The runtime permission of each key on this Android version; null: granted at install. */
function runtimePermission(key: (typeof KEYS)[number]): Permission | null {
  const api = typeof Platform.Version === 'number' ? Platform.Version : Number(Platform.Version);
  switch (key) {
    case 'microphone':
      return PermissionsAndroid.PERMISSIONS.RECORD_AUDIO;
    case 'notifications':
      return api >= 33 ? PermissionsAndroid.PERMISSIONS.POST_NOTIFICATIONS : null;
    case 'bluetooth':
      return api >= 31 ? PermissionsAndroid.PERMISSIONS.BLUETOOTH_CONNECT : null;
  }
}

/**
 * React Native's PermissionsAndroid. `blocked` is only known from a request's answer, so it is
 * remembered for the process (a later check would read it as plain `denied`).
 */
export function androidCallPermissions(): CallPermissionsPort {
  const blocked = new Set<Permission>();
  const read = async (ask: boolean): Promise<CallPermissions> => {
    const result = {} as CallPermissions;
    for (const key of KEYS) {
      const permission = runtimePermission(key);
      if (permission === null) {
        result[key] = 'granted';
        continue;
      }
      if (await PermissionsAndroid.check(permission)) {
        blocked.delete(permission);
        result[key] = 'granted';
        continue;
      }
      if (!ask) {
        result[key] = blocked.has(permission) ? 'blocked' : 'denied';
        continue;
      }
      const answer = await PermissionsAndroid.request(permission);
      if (answer === PermissionsAndroid.RESULTS.GRANTED) {
        result[key] = 'granted';
      } else if (answer === PermissionsAndroid.RESULTS.NEVER_ASK_AGAIN) {
        blocked.add(permission);
        result[key] = 'blocked';
      } else {
        result[key] = 'denied';
      }
    }
    return result;
  };
  return {
    check: () => read(false),
    request: () => read(true),
    openSettings: () => Linking.openSettings(),
  };
}

/** Outside Android (Jest runs as iOS): everything granted, nothing to ask. */
export const grantedCallPermissions: CallPermissionsPort = {
  check: async () => ({ microphone: 'granted', notifications: 'granted', bluetooth: 'granted' }),
  request: async () => ({ microphone: 'granted', notifications: 'granted', bluetooth: 'granted' }),
  openSettings: async () => undefined,
};
