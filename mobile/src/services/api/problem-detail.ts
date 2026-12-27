/**
 * RFC 9457 ProblemDetail as written by the backend (`GlobalExceptionHandler`,
 * `UnauthorizedResponseWriter`): `application/problem+json`, `type` =
 * `https://contactcenter.io/errors/<slug>`, optional machine `code`, and `errors` (field -> message)
 * on validation failures, which are always HTTP 422 (BE-273).
 */
export interface ProblemDetail {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  instance?: string;
  timestamp?: string;
  /** Stable machine code, e.g. `MFA_REQUIRED`, `MOBILE_APP_DISABLED`. */
  code?: string;
  /** Field -> message, on 422 validation failures. */
  errors?: Record<string, string>;
  retryAfterSeconds?: number;
  /** Some handlers mirror `detail` here for the web interceptor. */
  message?: string;
  [extension: string]: unknown;
}

/** Codes the mobile app reacts to. The backend may send others; compare by string. */
export const ProblemCode = {
  /** 403 on a pending session: finish the MFA step (MOB-006). */
  MFA_REQUIRED: 'MFA_REQUIRED',
  /** 403 on a pending session: change the password first (MOB-006). */
  PASSWORD_CHANGE_REQUIRED: 'PASSWORD_CHANGE_REQUIRED',
  /** 403 from the mobile Voice token: re-register the device in this session and retry (BE-352). */
  MOBILE_DEVICE_NOT_ACTIVE: 'MOBILE_DEVICE_NOT_ACTIVE',
  /** 403 from the mobile Voice token: re-register the device in this session and retry (BE-352). */
  MOBILE_DEVICE_SESSION_MISMATCH: 'MOBILE_DEVICE_SESSION_MISMATCH',
  /** 403: the tenant switched the mobile app off; no registration loop (BE-352). */
  MOBILE_APP_DISABLED: 'MOBILE_APP_DISABLED',
  /** 403 of device registration: the account is not an active agent of the tenant (BE-407). */
  MOBILE_ROLE_NOT_ALLOWED: 'MOBILE_ROLE_NOT_ALLOWED',
  /** 409: no push credential for the tenant's Twilio account (BE-351). */
  PUSH_NOT_CONFIGURED: 'PUSH_NOT_CONFIGURED',
  /** 502: push credential provisioning failed; retry with backoff (BE-351). */
  PUSH_PROVISIONING_FAILED: 'PUSH_PROVISIONING_FAILED',
  /** 404: the tenant's Twilio account has no API key (BE-351). */
  TWILIO_APIKEY_MISSING: 'TWILIO_APIKEY_MISSING',
  /** 409: the voice channel cannot change during a call (BE-353). */
  CALL_IN_PROGRESS: 'CALL_IN_PROGRESS',
  /** 409: MOBILE requested without a live device (BE-353). */
  NO_ACTIVE_DEVICE: 'NO_ACTIVE_DEVICE',
} as const;

export type KnownProblemCode = (typeof ProblemCode)[keyof typeof ProblemCode];

/** 403 codes of a session that has not finished MFA or the forced password change. */
export const INCOMPLETE_AUTH_CODES: readonly string[] = [
  ProblemCode.MFA_REQUIRED,
  ProblemCode.PASSWORD_CHANGE_REQUIRED,
];

const ERROR_TYPE_PREFIX = 'https://contactcenter.io/errors/';

/**
 * A ProblemDetail from a parsed JSON error body, or null when the body is not an object. Known
 * fields with a wrong type are dropped rather than trusted (a proxy or an old backend may answer).
 */
export function parseProblemDetail(body: unknown): ProblemDetail | null {
  if (typeof body !== 'object' || body === null || Array.isArray(body)) return null;
  const raw = body as Record<string, unknown>;
  const problem: ProblemDetail = { ...raw };
  for (const key of ['type', 'title', 'detail', 'instance', 'timestamp', 'code', 'message']) {
    if (key in problem && typeof problem[key] !== 'string') delete problem[key];
  }
  for (const key of ['status', 'retryAfterSeconds']) {
    if (key in problem && !isFiniteNumber(problem[key])) delete problem[key];
  }
  if ('errors' in problem) {
    const errors = stringRecord(problem.errors);
    if (errors) problem.errors = errors;
    else delete problem.errors;
  }
  return problem;
}

/** Last segment of a backend error `type` URI (e.g. `invalid-token`, `account-disabled`). */
export function problemTypeSlug(problem: ProblemDetail | null | undefined): string | null {
  const type = problem?.type;
  if (!type?.startsWith(ERROR_TYPE_PREFIX)) return null;
  const slug = type.slice(ERROR_TYPE_PREFIX.length);
  return slug.length > 0 ? slug : null;
}

function isFiniteNumber(value: unknown): value is number {
  return typeof value === 'number' && Number.isFinite(value);
}

function stringRecord(value: unknown): Record<string, string> | null {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) return null;
  const result: Record<string, string> = {};
  for (const [key, message] of Object.entries(value)) {
    if (typeof message === 'string') result[key] = message;
  }
  return result;
}
