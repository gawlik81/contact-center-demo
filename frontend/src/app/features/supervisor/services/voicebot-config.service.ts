import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../../environments/environment';
import { SKIP_ERROR_TOAST } from '../../../core/interceptors/error-handler.interceptor';

export type VoicebotRegion = 'US' | 'EU' | 'IN' | 'SG';
export const VOICEBOT_REGIONS: readonly VoicebotRegion[] = ['US', 'EU', 'IN', 'SG'];

/** Upper bound of the tenant limit, mirrors the backend (BE-321). */
export const VOICEBOT_MAX_CONCURRENT_CALLS = 1000;

export type VoicebotStatus =
  | 'NOT_CONFIGURED'
  | 'INCOMPLETE'
  | 'DISABLED'
  | 'NOT_ALLOWED'
  | 'ACTIVE';

/** GET/PUT response (BE-321) plus `previousToolSecretValidUntil` (BE-322). Never contains a secret. */
export interface VoicebotConfig {
  configured: boolean;
  aiAgentsAllowed: boolean;
  enabled: boolean;
  region: VoicebotRegion | string;
  agentId: string | null;
  apiKeyMasked: string | null;
  apiKeyConfigured: boolean;
  toolSecretConfigured: boolean;
  toolSecretRotatedAt: string | null;
  webhookSecretConfigured: boolean;
  /** null = no tenant limit, 0 = bot paused. */
  maxConcurrentCalls: number | null;
  unlimited: boolean;
  effectiveMaxConcurrentCalls: number | null;
  /** null while no configuration exists. */
  version: number | null;
  updatedAt: string | null;
  updatedBy: string | null;
  status: VoicebotStatus | string;
  warnings: string[];
  toolEscalateUrl: string | null;
  toolSaveDataUrl: string | null;
  postCallUrl: string | null;
  toolSecretHeaderName: string;
  sessionTokenVariable: string;
  previousToolSecretValidUntil: string | null;
}

/** PUT body: the limit is an explicit choice, a number 0..1000 XOR `unlimited: true`. */
export interface VoicebotConfigRequest {
  enabled: boolean;
  region: string;
  agentId: string | null;
  /** null/omitted = keep the stored key. */
  apiKey: string | null;
  maxConcurrentCalls: number | null;
  unlimited: boolean;
  version: number | null;
}

/** Response of the rotation: the only place where the plaintext tool secret ever appears. */
export interface ToolSecretRotation {
  toolSecret: string;
  toolSecretHeaderName: string;
  toolSecretRotatedAt: string;
  previousToolSecretValidUntil: string | null;
  version: number;
}

/** GET /usage (BE-329). The counters are null when `available` is false (Redis unreadable). */
export interface VoicebotUsage {
  available: boolean;
  platformEnabled: boolean;
  configured: boolean;
  enabled: boolean;
  activeCalls: number | null;
  /** null = no tenant limit (or no configuration, see `configured`), 0 = paused. */
  maxConcurrentCalls: number | null;
  effectiveMaxConcurrentCalls: number | null;
  globalCeilingReached: boolean | null;
  skippedToday: number | null;
  skippedLast7Days: number | null;
  /** Indicative, ElevenLabs side; absent when it cannot be read. */
  providerLiveCount?: number;
}

/** Body of POST /test (BE-330): every null field means "use the stored value". */
export interface VoicebotTestRequest {
  apiKey: string | null;
  agentId: string | null;
  region: string;
}

/** Always 200; `hint` is a Polish backend text the UI does not show (it has its own i18n). */
export interface VoicebotTestResult {
  success: boolean;
  errorCode: string | null;
  warnings: string[];
  missing: string[];
  hint: string | null;
}

export type VoicebotErrorKind =
  | 'VERSION_CONFLICT'
  | 'AI_AGENTS_NOT_ALLOWED'
  | 'CONFIGURATION_INCOMPLETE'
  | 'RATE_LIMITED'
  | 'VALIDATION'
  | 'FORBIDDEN'
  | 'NETWORK'
  | 'GENERIC';

export interface VoicebotErrorInfo {
  kind: VoicebotErrorKind;
  /** Field -> message map of a 400 (messages are the backend's, not shown to the user). */
  fieldErrors: Record<string, string>;
  retryAfterSeconds: number | null;
}

/** Maps a failed voicebot-config request to what the page needs (BE-321 / BE-322 contract). */
export function classifyVoicebotError(err: unknown): VoicebotErrorInfo {
  const info: VoicebotErrorInfo = { kind: 'GENERIC', fieldErrors: {}, retryAfterSeconds: null };
  if (!(err instanceof HttpErrorResponse)) return info;
  const body = (err.error ?? {}) as {
    code?: string;
    errors?: Record<string, string>;
    retryAfterSeconds?: number;
  };
  switch (err.status) {
    case 0:
      info.kind = 'NETWORK';
      break;
    case 400:
      info.kind = 'VALIDATION';
      info.fieldErrors = body.errors && typeof body.errors === 'object' ? body.errors : {};
      break;
    case 403:
      info.kind = 'FORBIDDEN';
      break;
    case 409:
      info.kind =
        body.code === 'AI_AGENTS_NOT_ALLOWED' || body.code === 'CONFIGURATION_INCOMPLETE'
          ? body.code
          : 'VERSION_CONFLICT';
      break;
    case 429: {
      info.kind = 'RATE_LIMITED';
      const header = Number(err.headers?.get('Retry-After'));
      const fromBody = Number(body.retryAfterSeconds);
      const seconds = Number.isFinite(fromBody) && fromBody > 0 ? fromBody : header;
      info.retryAfterSeconds = Number.isFinite(seconds) && seconds > 0 ? seconds : null;
      break;
    }
    default:
      break;
  }
  return info;
}

/**
 * All calls to /api/supervisor/voicebot-config (BE-321, BE-322) live here, so a contract change
 * touches one file. Every request opts out of the global error toast: the page maps the errors
 * itself (409 codes, 400 field map, 429 with Retry-After). No method logs or caches a secret.
 */
@Injectable({ providedIn: 'root' })
export class VoicebotConfigService {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = `${environment.apiUrl}/supervisor/voicebot-config`;
  private readonly context = new HttpContext().set(SKIP_ERROR_TOAST, true);

  getConfig(): Observable<VoicebotConfig> {
    return this.http.get<VoicebotConfig>(this.baseUrl, { context: this.context });
  }

  saveConfig(request: VoicebotConfigRequest): Observable<VoicebotConfig> {
    return this.http.put<VoicebotConfig>(this.baseUrl, request, { context: this.context });
  }

  deleteConfig(version: number | null): Observable<void> {
    return this.http.delete<void>(this.baseUrl, {
      context: this.context,
      params: this.versionParams(version),
    });
  }

  rotateToolSecret(version: number | null): Observable<ToolSecretRotation> {
    return this.http.post<ToolSecretRotation>(
      `${this.baseUrl}/tool-secret/rotate`,
      { version },
      { context: this.context },
    );
  }

  endPreviousToolSecret(version: number | null): Observable<VoicebotConfig> {
    return this.http.delete<VoicebotConfig>(`${this.baseUrl}/tool-secret/previous`, {
      context: this.context,
      params: this.versionParams(version),
    });
  }

  setWebhookSecret(secret: string, version: number | null): Observable<VoicebotConfig> {
    return this.http.put<VoicebotConfig>(
      `${this.baseUrl}/webhook-secret`,
      { secret, version },
      { context: this.context },
    );
  }

  clearWebhookSecret(version: number | null): Observable<VoicebotConfig> {
    return this.http.delete<VoicebotConfig>(`${this.baseUrl}/webhook-secret`, {
      context: this.context,
      params: this.versionParams(version),
    });
  }

  getUsage(): Observable<VoicebotUsage> {
    return this.http.get<VoicebotUsage>(`${this.baseUrl}/usage`, { context: this.context });
  }

  testConnection(request: VoicebotTestRequest): Observable<VoicebotTestResult> {
    return this.http.post<VoicebotTestResult>(`${this.baseUrl}/test`, request, {
      context: this.context,
    });
  }

  private versionParams(version: number | null): HttpParams {
    return version === null ? new HttpParams() : new HttpParams().set('version', String(version));
  }
}
