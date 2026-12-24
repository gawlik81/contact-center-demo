// Backend DTOs of the mobile device, voice channel and mobile Voice token (BE-350, BE-352, BE-353;
// api/mobiledevice/dto, api/telephony/dto). No web counterpart.

import type { ServerInstant } from './server-instant.model';

export type MobilePlatform = 'ANDROID';

/** `PUT /api/agent/me/mobile-devices/{installationId}` */
export interface RegisterMobileDeviceRequest {
  platform: MobilePlatform;
  appVersion?: string;
  osVersion?: string;
  deviceModel?: string;
}

export interface MobileDeviceResponse {
  deviceId: string;
  installationId: string;
  platform: string;
  /** Twilio Voice identity of this device (alphanumerics and `_` only, ADR-18). */
  voiceIdentity: string;
  appVersion?: string | null;
  osVersion?: string | null;
  deviceModel?: string | null;
  registeredAt: ServerInstant;
  lastSeenAt?: ServerInstant | null;
}

export type VoiceEndpoint = 'WEB' | 'MOBILE';

/** `GET/PUT /api/agent/me/voice-endpoint` */
export interface VoiceEndpointRequest {
  endpoint: VoiceEndpoint;
}

export interface VoiceEndpointResponse {
  /** Effective channel: MOBILE only with a live mobile device. */
  endpoint: VoiceEndpoint;
  changedAt: ServerInstant | null;
  mobileDeviceAvailable: boolean;
}

/** Payload of the `VOICE_ENDPOINT_CHANGED` event: a hint only, re-read the GET (BE-353). */
export interface VoiceEndpointChangedPayload {
  endpoint: VoiceEndpoint;
  changedAt: ServerInstant;
  reason: 'USER_SELECTED' | 'DEVICE_UNAVAILABLE';
}

/** `POST /api/telephony/voice-token/mobile` */
export interface MobileVoiceTokenRequest {
  installationId: string;
  platform: MobilePlatform;
}

/** Secret: never log, persist only in memory (TTL 3600 s, incoming calls only). */
export interface MobileVoiceTokenResponse {
  token: string;
  identity: string;
  ttlSeconds: number;
  expiresAt: ServerInstant;
}

/** `GET /api/public/mobile/config` (BE-371): version thresholds, `0.0.0` = no restriction. */
export interface MobileConfigResponse {
  android: PlatformVersions;
}

export interface PlatformVersions {
  minVersion: string;
  recommendedVersion: string;
}
