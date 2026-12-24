import { appEnv } from '@/shared/config/env';
import i18n from '@/shared/i18n';

import { createHttpClient } from './http-client';

/**
 * The app-wide API client. MOB-006 plugs the in-memory access token (and the single-flight
 * refresh) in through `getAccessToken`; until then every request is anonymous.
 */
export const apiClient = createHttpClient({
  baseUrl: appEnv.apiBaseUrl,
  getLanguage: () => i18n.language || null,
});
