import { Platform } from 'react-native';

import { appVersion } from '@/shared/config/env';
import type { RegisterMobileDeviceRequest } from '@/shared/models';

/** Limits of RegisterMobileDeviceRequest (backend `@Size`). */
const MAX = { appVersion: 32, osVersion: 32, deviceModel: 128 } as const;

/**
 * Body of the device registration: platform, app and OS version, device model (BE-350; shown to
 * the admin, no personal data, no serial numbers).
 */
export function deviceRegistration(): RegisterMobileDeviceRequest {
  const constants = (Platform.constants ?? {}) as {
    Release?: unknown;
    Model?: unknown;
    Manufacturer?: unknown;
  };
  const model = [constants.Manufacturer, constants.Model]
    .filter((part): part is string => typeof part === 'string' && part.trim() !== '')
    .join(' ');
  return {
    platform: 'ANDROID',
    appVersion: clip(appVersion, MAX.appVersion),
    osVersion: clip(
      typeof constants.Release === 'string' ? constants.Release : String(Platform.Version),
      MAX.osVersion,
    ),
    deviceModel: clip(model, MAX.deviceModel),
  };
}

function clip(value: string, max: number): string | undefined {
  const trimmed = value.trim();
  return trimmed === '' ? undefined : trimmed.slice(0, max);
}
