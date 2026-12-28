import type { HttpClient, RequestOptions } from '@/services/api';
import type {
  MobileDeviceResponse,
  MobileVoiceTokenResponse,
  RegisterMobileDeviceRequest,
  VoiceEndpoint,
  VoiceEndpointResponse,
} from '@/shared/models';

/**
 * Device, voice channel, presence and mobile Voice token calls (BE-350, BE-352, BE-353, BE-358).
 * Signed-in callers use `session.client`; the sign-out hook passes the anonymous client and the
 * still valid access token itself (`bearer`), because the session is already over locally by
 * then. The installation id is a random UUID (not personal data); nothing here is logged, and
 * the Voice token of the answer is a secret (memory only, never logged).
 */

type Extra = Pick<RequestOptions, 'headers' | 'auth' | 'timeoutMs'>;

/** Options of a call made with an explicit access token (the sign-out hook). */
export function bearer(accessToken: string, timeoutMs?: number): Extra {
  return { auth: false, headers: { Authorization: `Bearer ${accessToken}` }, timeoutMs };
}

const devicePath = (installationId: string) =>
  `/api/agent/me/mobile-devices/${encodeURIComponent(installationId)}`;

/**
 * `PUT /api/agent/me/mobile-devices/{installationId}`: idempotent; binds the device to this
 * session (claim `sid`) and refreshes `last_seen_at`. 403 `MOBILE_APP_DISABLED` /
 * `MOBILE_ROLE_NOT_ALLOWED`, 409 dead session, 422 platform or a token without `sid`.
 */
export function registerDevice(
  client: HttpClient,
  installationId: string,
  request: RegisterMobileDeviceRequest,
) {
  return client.put<MobileDeviceResponse>(devicePath(installationId), request);
}

/**
 * `POST /api/agent/me/mobile-devices/{installationId}/heartbeat` (BE-358): the app is alive (204;
 * the server writes `last_seen_at` at most once per 60 s, so a call is cheap). 403
 * `MOBILE_DEVICE_NOT_ACTIVE`: no active own device for this installation (register it again).
 */
export function sendHeartbeat(client: HttpClient, installationId: string) {
  return client.post<void>(`${devicePath(installationId)}/heartbeat`);
}

/** `DELETE` of the own device: 204 also when there is none; switches the channel to WEB. */
export function unregisterDevice(client: HttpClient, installationId: string, extra?: Extra) {
  return client.delete<void>(devicePath(installationId), extra);
}

/**
 * `POST /api/telephony/voice-token/mobile`: Twilio Voice token (TTL 3600 s, incoming only) for the
 * device bound to this session. 403 codes `MOBILE_DEVICE_NOT_ACTIVE` /
 * `MOBILE_DEVICE_SESSION_MISMATCH` / `MOBILE_APP_DISABLED`, 404 `TWILIO_APIKEY_MISSING`, 409
 * `PUSH_*`, 422 session, 502 `PUSH_PROVISIONING_FAILED`.
 */
export function issueMobileVoiceToken(client: HttpClient, installationId: string, extra?: Extra) {
  return client.post<MobileVoiceTokenResponse>(
    '/api/telephony/voice-token/mobile',
    { installationId, platform: 'ANDROID' },
    extra,
  );
}

/** `GET /api/agent/me/voice-endpoint`: the effective channel (the source of truth, BE-353). */
export function getVoiceEndpoint(client: HttpClient) {
  return client.get<VoiceEndpointResponse>('/api/agent/me/voice-endpoint');
}

/** `PUT /api/agent/me/voice-endpoint`: 409 `CALL_IN_PROGRESS` / `NO_ACTIVE_DEVICE`, 503. */
export function setVoiceEndpoint(client: HttpClient, endpoint: VoiceEndpoint) {
  return client.put<VoiceEndpointResponse>('/api/agent/me/voice-endpoint', { endpoint });
}
