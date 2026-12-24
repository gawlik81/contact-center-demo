import type { MobileConfigResponse } from '@/shared/models';

import type { HttpClient } from './http-client';

/** `GET /api/public/mobile/config` (BE-371): public, no JWT; also proves the server is reachable. */
export function getMobileConfig(client: HttpClient, signal?: AbortSignal) {
  return client.get<MobileConfigResponse>('/api/public/mobile/config', { auth: false, signal });
}
