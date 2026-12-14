export type SocialPlatform = 'FACEBOOK' | 'INSTAGRAM' | 'WHATSAPP';

export type WebhookStatus = 'ACTIVE' | 'INACTIVE' | 'ERROR' | 'EXPIRED_TOKEN';

export interface SocialIntegration {
  integrationId: string;
  platform: SocialPlatform;
  pageId: string;
  displayName: string;
  webhookStatus: WebhookStatus;
  tokenExpiresAt: string | null;
  webhookUrl: string;
  createdAt: string;
  updatedAt: string;
  /** BE-299: whether an App Secret is stored. The secret itself is never returned. */
  appSecretConfigured: boolean;
  /** BE-299: whether a webhook verify token is stored. The token itself is never returned. */
  verifyTokenConfigured: boolean;
}

export interface OAuthInitiateResponse {
  platform: string;
  authorizationUrl: string;
  state: string;
}

export interface WhatsAppConnectRequest {
  phoneNumberId: string;
  accessToken: string;
  displayName: string;
  businessAccountId?: string;
  /** Optional, write-only (BE-299). Omitted when blank. */
  appSecret?: string;
  /** Optional, write-only (BE-299). Omitted when blank. */
  verifyToken?: string;
}

/**
 * Write-only body of PUT /api/integrations/{id}/webhook-secrets (BE-299).
 * Per field: null = leave unchanged, '' = clear the stored value, otherwise set it.
 */
export interface WebhookSecretsRequest {
  appSecret: string | null;
  verifyToken: string | null;
}
