import { appEnv } from '@/shared/config/env';
import i18n from '@/shared/i18n';

import { createHttpClient } from './http-client';

/**
 * The anonymous API client (public endpoints and the sign-in calls). Signed-in requests go through
 * `session.client` (src/services/auth/session.ts), which adds the in-memory access token and the
 * single-flight refresh on top of this one.
 */
export const apiClient = createHttpClient({
  baseUrl: appEnv.apiBaseUrl,
  getLanguage: () => i18n.language || null,
});
