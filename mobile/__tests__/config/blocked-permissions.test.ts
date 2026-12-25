import type { ConfigContext, ExpoConfig } from 'expo/config';

import appConfig from '../../app.config';

/** Permissions the manifest must not carry (removed with `tools:node="remove"` at prebuild). */
describe('app.config blockedPermissions', () => {
  it('removes the template and library permissions the app does not use', () => {
    const config = appConfig({ config: {} } as ConfigContext) as ExpoConfig;

    expect(config.android?.blockedPermissions).toEqual(
      expect.arrayContaining([
        'android.permission.READ_EXTERNAL_STORAGE',
        'android.permission.WRITE_EXTERNAL_STORAGE',
        'android.permission.SYSTEM_ALERT_WINDOW',
        // NetInfo's manifest adds it; the app reads no Wi-Fi details (MOB-007 re-review L-N1).
        'android.permission.ACCESS_WIFI_STATE',
      ]),
    );
    // Network state is what NetInfo needs: it must stay.
    expect(config.android?.blockedPermissions).not.toContain(
      'android.permission.ACCESS_NETWORK_STATE',
    );
  });
});
