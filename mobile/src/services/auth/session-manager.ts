import {
  HttpError,
  InvalidResponseError,
  ProblemCode,
  hasProblemCode,
  isHttpError,
  type HttpClient,
  type HttpMethod,
  type RequestOptions,
} from '@/services/api';
import type { LoginRequest, UserRole } from '@/shared/models';

import * as authApi from './auth-api';
import { readAccessClaims } from './jwt';
import type { RevocationQueue } from './revocation-queue';
import { SessionCleanup } from './session-cleanup';
import {
  IncompleteSessionError,
  NoSessionError,
  SessionEndedError,
  SignInExpiredError,
} from './session-errors';
import type { SessionLifecycle } from './session-lifecycle';
import type { RefreshTokenStore } from './token-store';

/** The only role the mobile app serves (EPIC-36). */
export const MOBILE_ROLE: UserRole = 'AGENT';

export interface SessionUser {
  userId: string;
  email: string;
  role: string;
  tenantId: string | null;
  tenantName: string | null;
}

/** Why the agent is on the sign-in screen; each has its own message. */
export type SignedOutNotice =
  /** The server refused the refresh (step 6): key change, revoked session, disabled account… */
  | 'sessionExpired'
  /** The agent signed out. */
  | 'signedOut'
  /** A role other than AGENT signed in or the token says so now. */
  | 'roleNotAllowed'
  /**
   * 403 `MOBILE_APP_DISABLED` from any endpoint (device registration, Voice token, BE-352/407):
   * the administrator switched the mobile app off for the organization.
   */
  | 'mobileAppDisabled'
  /**
   * 403 `MOBILE_ROLE_NOT_ALLOWED` (device registration, BE-407): the account is no longer an
   * active agent of the organization.
   */
  | 'mobileRoleNotAllowed'
  /** The 15-minute token of an unfinished login (password change / TOTP) expired. */
  | 'signInTimedOut';

export type PendingStep = 'passwordChange' | 'mfa';

export type SessionState =
  /** Reading the stored session and refreshing it (cold start). */
  | { kind: 'restoring' }
  /** A stored session exists but the server cannot be reached; kept and retried. */
  | { kind: 'unreachable'; retryAt: number | null }
  | { kind: 'signedOut'; notice: SignedOutNotice | null }
  /** Unfinished login: only the step and logout may be called (BE-347). Memory only. */
  | { kind: 'pending'; step: PendingStep; user: SessionUser }
  | { kind: 'signedIn'; user: SessionUser };

/** Where a sign-in call left the agent. */
export type SignInStep = 'signedIn' | PendingStep | 'roleNotAllowed';

export interface SessionManagerOptions {
  /** The anonymous API client; the manager adds the token itself. */
  http: HttpClient;
  store: RefreshTokenStore;
  lifecycle: SessionLifecycle;
  cleanup?: SessionCleanup;
  /**
   * Sessions to close on the server later (offline sign-out, MOB-010): every conscious sign-out
   * queues its refresh token first and takes it out once the server closed the session.
   */
  revocations?: RevocationQueue;
  now?: () => number;
  sleep?: (ms: number) => Promise<void>;
  random?: () => number;
  setTimer?: (callback: () => void, ms: number) => unknown;
  clearTimer?: (handle: unknown) => void;
  /** One refresh attempt (web: 10 s). */
  refreshTimeoutMs?: number;
  /** Extra attempts of a refresh after a transient failure, inside one single flight. */
  refreshRetries?: number;
  refreshRetryBaseMs?: number;
  /** Waits between reconnect attempts of a stored session while the server is unreachable. */
  reconnectDelaysMs?: readonly number[];
  logoutTimeoutMs?: number;
  /** Upper bound of a lifecycle hook (Voice SDK, device): the session end never hangs on it. */
  hookTimeoutMs?: number;
}

interface Tokens {
  /** Null right after a cold start: only the stored refresh token is known. */
  access: string | null;
  refresh: string;
  /**
   * When the access token expires, on the DEVICE clock: receipt time + the token's own lifetime
   * (`exp - iat`, both from the server). A phone clock that is minutes off does not matter.
   */
  accessExpiresAt: number | null;
}

/** Margin before the expiry at which a full access token is refreshed (network latency, skew). */
const ACCESS_MARGIN_MS = 30_000;
/**
 * Margin for a pending token: the receipt time is later than the issue time by the request's
 * latency, so a little more than the round trip of a slow mobile network.
 */
const PENDING_MARGIN_MS = 15_000;

/**
 * The agent's session (ADR-22, MOB-006): sign-in steps, the refresh token in the Keystore, the
 * access token in memory, one refresh at a time (rotation) and the end of the session.
 *
 * Rules kept here:
 * - A refresh answered 200 is stored (Keystore) BEFORE its access token is used.
 * - A refresh answered 401 (`invalid-token`) or 403 (`account-disabled`) ends the session: memory,
 *   Keystore, local data and the Voice registration (best effort) are cleared; nothing is sent with
 *   a dead token. Every other answer (other 4xx, 5xx, network errors, timeouts, an unreadable 200)
 *   keeps the session.
 * - An unfinished login (pending token) is never stored and sends nothing but its step / logout;
 *   403 `MFA_REQUIRED` / `PASSWORD_CHANGE_REQUIRED` never triggers a refresh.
 * - Sign-in errors (401 of `/login`, `/change-password`, `/mfa/verify`) are the caller's to show;
 *   they never end a session.
 * - The end of a session switches the state first and starts wiping the in-memory data at once;
 *   Keystore, the rest of the local data, the Voice / device hook and `/logout` follow in the
 *   background (with their timeouts). A new sign-in waits for the local part.
 * - No token, password or code is logged.
 */
export class SessionManager {
  /** HTTP client of signed-in requests: adds the token, refreshes once on 401, retries once. */
  readonly client: HttpClient;

  private state: SessionState = { kind: 'restoring' };
  private readonly listeners = new Set<() => void>();
  private readonly tokenListeners = new Set<() => void>();
  private tokens: Tokens | null = null;
  private refreshFlight: Promise<string> | null = null;
  private restoreFlight: Promise<void> | null = null;
  private restoreStarted = false;
  /** Background work of the last session end, all of it (Keystore, cleanup, hooks, `/logout`). */
  private closing: Promise<void> = Promise.resolve();
  /** Its local part only (Keystore clear, local data): what a new sign-in has to wait for. */
  private closingLocal: Promise<void> = Promise.resolve();
  /** Bumped whenever a session ends or a new one starts: late answers of the old one are dropped. */
  private generation = 0;
  private reconnectTimer: unknown = null;
  private reconnectAttempt = 0;

  private readonly http: HttpClient;
  private readonly store: RefreshTokenStore;
  private readonly lifecycle: SessionLifecycle;
  private readonly cleanup: SessionCleanup;
  private readonly revocations: RevocationQueue | null;
  private readonly now: () => number;
  private readonly sleep: (ms: number) => Promise<void>;
  private readonly random: () => number;
  private readonly setTimer: (callback: () => void, ms: number) => unknown;
  private readonly clearTimer: (handle: unknown) => void;
  private readonly refreshTimeoutMs: number;
  private readonly refreshRetries: number;
  private readonly refreshRetryBaseMs: number;
  private readonly reconnectDelaysMs: readonly number[];
  private readonly logoutTimeoutMs: number;
  private readonly hookTimeoutMs: number;

  constructor(options: SessionManagerOptions) {
    this.http = options.http;
    this.store = options.store;
    this.lifecycle = options.lifecycle;
    this.cleanup = options.cleanup ?? new SessionCleanup();
    this.revocations = options.revocations ?? null;
    this.now = options.now ?? Date.now;
    this.sleep = options.sleep ?? ((ms) => new Promise((resolve) => setTimeout(resolve, ms)));
    this.random = options.random ?? Math.random;
    this.setTimer = options.setTimer ?? ((callback, ms) => setTimeout(callback, ms));
    this.clearTimer =
      options.clearTimer ?? ((handle) => clearTimeout(handle as ReturnType<typeof setTimeout>));
    this.refreshTimeoutMs = options.refreshTimeoutMs ?? 10_000;
    this.refreshRetries = options.refreshRetries ?? 2;
    this.refreshRetryBaseMs = options.refreshRetryBaseMs ?? 1_000;
    this.reconnectDelaysMs = options.reconnectDelaysMs ?? [5_000, 15_000, 30_000, 60_000];
    this.logoutTimeoutMs = options.logoutTimeoutMs ?? 5_000;
    this.hookTimeoutMs = options.hookTimeoutMs ?? 5_000;

    this.client = {
      request: (method, path, opts) => this.authorizedRequest(method, path, opts),
      get: (path, opts) => this.authorizedRequest('GET', path, opts),
      post: (path, body, opts) => this.authorizedRequest('POST', path, { ...opts, body }),
      put: (path, body, opts) => this.authorizedRequest('PUT', path, { ...opts, body }),
      delete: (path, opts) => this.authorizedRequest('DELETE', path, opts),
    };
  }

  getState = (): SessionState => this.state;

  subscribe = (listener: () => void): (() => void) => {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  };

  /**
   * Called after every refresh that gave a signed-in session a new access token (the STOMP client
   * of MOB-007 reconnects with it). Not called for sign-in, a pending result or a session end.
   */
  onTokenRefreshed = (listener: () => void): (() => void) => {
    this.tokenListeners.add(listener);
    return () => {
      this.tokenListeners.delete(listener);
    };
  };

  /** Resolves when the background work of the last session end is done (tests, sign-in). */
  settled(): Promise<void> {
    return this.closing;
  }

  // ---------------------------------------------------------------------------------------------
  // Cold start
  // ---------------------------------------------------------------------------------------------

  /**
   * Reads the stored refresh token and refreshes it, once per app start. Idempotent: a remount of
   * the root layout (StrictMode, route restore) joins the running restore or does nothing; a
   * second run would drop the refresh in flight and present an already rotated token.
   */
  restore(): Promise<void> {
    if (this.restoreFlight) return this.restoreFlight;
    if (this.restoreStarted || this.state.kind !== 'restoring') return Promise.resolve();
    this.restoreStarted = true;
    this.restoreFlight = this.runRestore().finally(() => {
      this.restoreFlight = null;
    });
    return this.restoreFlight;
  }

  /** While unreachable: try again now instead of waiting for the timer. */
  retryNow(): void {
    if (this.state.kind === 'unreachable') void this.reconnect();
  }

  /**
   * Closes the sessions of earlier offline sign-outs on the server (at start and when the network
   * is back). Never rejects; independent of the current session.
   */
  drainRevocations(): Promise<void> {
    return this.revocations?.drain() ?? Promise.resolve();
  }

  private async runRestore(): Promise<void> {
    let stored: string | null = null;
    try {
      stored = await this.store.load();
    } catch {
      stored = null;
    }
    // Killed during a sign-out after the token was queued, before the entry was cleared: the
    // agent signed out, so the token is revoked (by the drain below), never resumed (N2). The
    // queue is read BEFORE the drain starts: a drain that already rotated or revoked the entry
    // would hide it, and the restore would resume a dead (or stolen) family (R1).
    const queued = stored !== null && (await this.isQueuedForRevocation(stored));
    void this.drainRevocations();
    if (this.state.kind !== 'restoring') return;
    if (queued) {
      await this.clearStore();
      stored = null;
    }
    if (this.state.kind !== 'restoring') return;
    if (!stored) {
      this.setState({ kind: 'signedOut', notice: null });
      return;
    }
    this.tokens = { access: null, refresh: stored, accessExpiresAt: null };
    await this.reconnect();
  }

  private async reconnect(): Promise<void> {
    this.cancelReconnect();
    if (this.state.kind === 'unreachable') this.setState({ kind: 'unreachable', retryAt: null });
    try {
      // One attempt: the reconnect schedule below is the backoff here, and the agent sees the
      // "unreachable" screen after one failure instead of a spinner through every retry.
      await this.refreshSession(0);
      this.reconnectAttempt = 0;
    } catch (error) {
      if (
        error instanceof SessionEndedError ||
        error instanceof IncompleteSessionError ||
        error instanceof NoSessionError ||
        !this.tokens
      ) {
        return;
      }
      // Transient (network, timeout, 5xx, other 4xx, unreadable 200): keep it, try again later.
      const delays = this.reconnectDelaysMs;
      const delay = delays[Math.min(this.reconnectAttempt, delays.length - 1)] ?? 60_000;
      this.reconnectAttempt++;
      this.setState({ kind: 'unreachable', retryAt: this.now() + delay });
      this.reconnectTimer = this.setTimer(() => {
        this.reconnectTimer = null;
        void this.reconnect();
      }, delay);
    }
  }

  private cancelReconnect(): void {
    if (this.reconnectTimer !== null) {
      this.clearTimer(this.reconnectTimer);
      this.reconnectTimer = null;
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Sign-in steps
  // ---------------------------------------------------------------------------------------------

  /**
   * `POST /api/auth/login`. HTTP errors are thrown for the screen (401 = wrong e-mail or password,
   * never "session expired"). Another role than AGENT is signed out at once (`roleNotAllowed`).
   */
  async signIn(request: LoginRequest): Promise<SignInStep> {
    if (this.state.kind === 'pending') await this.cancelPendingSignIn();
    if (this.state.kind === 'signedOut' && this.state.notice !== null) {
      this.setState({ kind: 'signedOut', notice: null });
    }
    // The previous session's Keystore clear must not run after this login stored its token. Only
    // that local part is awaited (milliseconds); its remote part (token for /logout, Voice hook,
    // /logout, up to ~15 s on a weak network) goes on and never touches the new session.
    await this.closingLocal;
    const generation = ++this.generation;
    const response = await authApi.login(this.http, request);
    if (generation !== this.generation) throw new SessionEndedError();
    return this.adoptSignIn(
      this.received(loginTokens(response, '/api/auth/login')),
      response.passwordResetRequired === true,
      response.mfaRequired === true,
      generation,
    );
  }

  /** Forced password change (pending). 401 = wrong current password; 422 = weak new password. */
  async changePassword(currentPassword: string, newPassword: string): Promise<SignInStep> {
    const tokens = this.pendingTokens('passwordChange');
    const generation = this.generation;
    const response = await authApi.changePassword(this.http, tokens.access, {
      currentPassword,
      newPassword,
    });
    if (generation !== this.generation) throw new SessionEndedError();
    return this.adoptSignIn(
      this.received(loginTokens(response, '/api/auth/change-password')),
      response.passwordResetRequired === true,
      response.mfaRequired === true,
      generation,
    );
  }

  /**
   * TOTP step (pending). The answer has only a new access token: the refresh token of the login
   * stays valid, its family is now verified (BE-347). 401 wrong code, 409, 429 + Retry-After.
   */
  async verifyMfa(code: string): Promise<SignInStep> {
    const tokens = this.pendingTokens('mfa');
    const generation = this.generation;
    const response = await authApi.verifyMfa(this.http, tokens.access, code);
    if (generation !== this.generation) throw new SessionEndedError();
    if (typeof response?.accessToken !== 'string' || !readAccessClaims(response.accessToken)) {
      throw new InvalidResponseError('POST', '/api/auth/mfa/verify', 200);
    }
    return this.adoptSignIn(
      this.received({ access: response.accessToken, refresh: tokens.refresh }),
      response.passwordResetRequired === true,
      false,
      generation,
    );
  }

  /** Leaves an unfinished login: revoked on the server (best effort, background), nothing kept. */
  cancelPendingSignIn(): Promise<void> {
    if (this.state.kind !== 'pending') return this.closing;
    const tokens = this.tokens;
    this.dropSession();
    this.setState({ kind: 'signedOut', notice: null });
    // Nothing local to clear: a pending login is never stored.
    return this.inBackground(null, async () => {
      if (tokens?.access && this.accessUsable(tokens, 0)) {
        await this.revokeQuietly(tokens.access, tokens.refresh);
      }
    });
  }

  private pendingTokens(step: PendingStep): { access: string; refresh: string } {
    const tokens = this.tokens;
    if (this.state.kind !== 'pending' || this.state.step !== step || !tokens?.access) {
      throw new NoSessionError();
    }
    // A 401 of an expired pending token would read as "wrong password / code": check first.
    if (!this.accessUsable(tokens, PENDING_MARGIN_MS)) {
      this.dropSession();
      this.setState({ kind: 'signedOut', notice: 'signInTimedOut' });
      throw new SignInExpiredError();
    }
    return { access: tokens.access, refresh: tokens.refresh };
  }

  private async adoptSignIn(
    tokens: Tokens & { access: string },
    passwordResetRequired: boolean,
    mfaRequired: boolean,
    generation: number,
  ): Promise<SignInStep> {
    const user = userOf(tokens.access);
    if (user.role !== MOBILE_ROLE) {
      this.dropSession();
      this.setState({ kind: 'signedOut', notice: null });
      await this.revokeQuietly(tokens.access, tokens.refresh);
      return 'roleNotAllowed';
    }
    const step = pendingStepOf(tokens.access, passwordResetRequired, mfaRequired);
    if (step === 'unknown') {
      // A pending step this app does not know: never store it, close it on the server.
      this.dropSession();
      this.setState({ kind: 'signedOut', notice: null });
      await this.revokeQuietly(tokens.access, tokens.refresh);
      throw new InvalidResponseError('POST', '/api/auth', 200);
    }
    if (step !== null) {
      // Password change comes before TOTP (BE-347); the pending tokens stay in memory only.
      this.tokens = tokens;
      this.setState({ kind: 'pending', step, user });
      return step;
    }
    await this.persist(tokens.refresh, generation);
    this.tokens = tokens;
    this.setState({ kind: 'signedIn', user });
    return 'signedIn';
  }

  // ---------------------------------------------------------------------------------------------
  // Refresh
  // ---------------------------------------------------------------------------------------------

  /**
   * A valid access token for a signed-in request (refreshed when it expires within 30 s). Also for
   * the STOMP CONNECT of MOB-007.
   */
  async getAccessToken(): Promise<string> {
    const tokens = this.tokens;
    if (this.state.kind === 'pending') throw new IncompleteSessionError();
    if (!tokens) throw new NoSessionError();
    if (tokens.access && this.accessUsable(tokens, ACCESS_MARGIN_MS)) return tokens.access;
    return this.refreshSession();
  }

  /**
   * Single flight: every caller during a refresh waits for the same `POST /api/auth/refresh`.
   * `retries`: extra attempts after a transient failure (a joined flight keeps its own count).
   */
  refreshSession(retries: number = this.refreshRetries): Promise<string> {
    if (this.refreshFlight) return this.refreshFlight;
    const tokens = this.tokens;
    if (!tokens || this.state.kind === 'pending') return Promise.reject(new NoSessionError());
    const generation = this.generation;
    const flight: Promise<string> = this.runRefresh(generation, tokens.refresh, retries).finally(
      () => {
        if (this.refreshFlight === flight) this.refreshFlight = null;
      },
    );
    this.refreshFlight = flight;
    return flight;
  }

  private async runRefresh(
    generation: number,
    refreshToken: string,
    retries: number,
  ): Promise<string> {
    for (let attempt = 0; ; attempt++) {
      let response: Awaited<ReturnType<typeof authApi.refresh>>;
      try {
        response = await authApi.refresh(this.http, refreshToken, this.refreshTimeoutMs);
      } catch (error) {
        if (generation !== this.generation) throw new SessionEndedError();
        if (isRefreshRefused(error)) {
          this.endRefused();
          throw new SessionEndedError();
        }
        // NOTE (CR M1): a lost answer (timeout, broken connection) may come AFTER the server
        // rotated the token. The backend has no rotation grace window yet, so the retry below is
        // then refused (401) and the session ends. BE-406 (rotation grace window) fixes it.
        // An unreadable answer (e.g. a 200 that is not JSON) may follow a rotation the server did:
        // a retry would present the dead token and end the session. Kept, not retried.
        if (attempt >= retries || error instanceof InvalidResponseError) throw error;
        await this.sleep(this.refreshRetryBaseMs * 2 ** attempt * (1 + this.random()));
        if (generation !== this.generation) throw new SessionEndedError();
        continue;
      }
      if (generation !== this.generation) throw new SessionEndedError();
      return this.adoptRefreshed(response, generation);
    }
  }

  private async adoptRefreshed(
    response: Awaited<ReturnType<typeof authApi.refresh>>,
    generation: number,
  ): Promise<string> {
    // An unreadable 200 is handled like a lost answer: nothing is adopted or stored, the old
    // token stays in the Keystore and the error is transient (the session is kept, not signed
    // out). The server has probably rotated already, so the next refresh is likely refused until
    // BE-406 gives the backend a rotation grace window (CR M1).
    const tokens = this.received(loginTokens(response, '/api/auth/refresh'));
    const user = userOf(tokens.access);
    if (user.role !== MOBILE_ROLE) {
      // The role changed on the server; the new tokens are valid, so the server side is closed too.
      void this.endSession('roleNotAllowed', tokens, 'signingOut');
      throw new SessionEndedError();
    }
    const step = pendingStepOf(
      tokens.access,
      response.passwordResetRequired === true,
      response.mfaRequired === true,
    );
    if (step === 'unknown') {
      // The server already rotated: keeping the old token would only be refused later (until
      // BE-406). End the session now, and close the new (valid) family on the server.
      void this.endSession('sessionExpired', tokens, 'signingOut');
      throw new SessionEndedError();
    }
    if (step !== null) {
      // E.g. MFA turned on in the web app: this session never passed TOTP. The stored token was
      // rotated away; the new pending one is memory only, like any unfinished login.
      await this.clearStore();
      this.tokens = tokens;
      this.setState({ kind: 'pending', step, user });
      throw new IncompleteSessionError();
    }
    await this.persist(tokens.refresh, generation);
    const renewed = this.state.kind === 'signedIn';
    this.tokens = tokens;
    if (this.state.kind !== 'signedIn' || !sameUser(this.state.user, user)) {
      this.setState({ kind: 'signedIn', user });
    }
    if (renewed) {
      for (const listener of [...this.tokenListeners]) {
        try {
          listener();
        } catch {
          // A listener's failure must not fail the refresh of every caller.
        }
      }
    }
    return tokens.access;
  }

  /** Step 6: the server refused the refresh. Nothing is sent: there is no valid access token. */
  private endRefused(): void {
    void this.endSession('sessionExpired', null, 'rejected');
  }

  // ---------------------------------------------------------------------------------------------
  // Sign-out
  // ---------------------------------------------------------------------------------------------

  /**
   * Conscious sign-out (step 7). The sign-in screen shows at once; in the background: Keystore and
   * local data cleared, a valid access token obtained (the current one, or ONE refresh attempt of
   * at most 5 s, also from the "unreachable" screen), the device / Voice hook, then
   * `POST /api/auth/logout`. A refused or failed refresh sends nothing more (local sign-out).
   * Resolves when the background work is done.
   */
  signOut(notice: SignedOutNotice = 'signedOut'): Promise<void> {
    if (this.state.kind === 'signedOut') return this.closing;
    if (this.state.kind === 'pending') return this.cancelPendingSignIn();
    return this.endSession(notice, this.tokens, 'signingOut');
  }

  /**
   * Ends the session: final state first, then the in-memory data of the features (customer data,
   * drafts: `cleanup.run()` starts in the same tick, so it never waits for the Keystore), then the
   * background work. Local part first (Keystore and the cleanup tasks; a new sign-in waits for
   * it), then the remote part: `signingOut` may call the server (refresh once, hook, `/logout`),
   * `rejected` (step 6) calls only the rejected hook. The remote part never touches the Keystore
   * or the state, and skips the device-wide Voice / device hook once a new session has started
   * (it would hit the new session's registration).
   */
  private endSession(
    notice: SignedOutNotice,
    tokens: Tokens | null,
    kind: 'signingOut' | 'rejected',
  ): Promise<void> {
    this.dropSession();
    this.setState({ kind: 'signedOut', notice });
    // Started before any await: a slow or hung Keystore must not keep personal data in memory.
    const wiped = this.cleanup.run();
    const ended = this.generation;
    const noNewSession = () => this.generation === ended;
    return this.inBackground(
      async () => {
        // Kept "to be revoked" before anything is sent, and before the session's own entry is
        // cleared: an app killed at any point here, or a phone offline, still closes the session
        // on the server later (MOB-010 N2). A restore never resumes a queued token (runRestore).
        if (kind === 'signingOut' && tokens) await this.queueRevocation(tokens.refresh);
        await Promise.all([this.clearStore(), wiped]);
      },
      async () => {
        if (kind === 'rejected') {
          await this.runHook(noNewSession, (gate) => this.lifecycle.onSessionRejected(gate));
          return;
        }
        const result = tokens ? await this.tokensForLogout(tokens) : 'unreachable';
        const valid = typeof result === 'object' ? result : null;
        await this.runHook(noNewSession, (gate) =>
          this.lifecycle.onSigningOut(valid?.access ?? null, gate),
        );
        if (!tokens) return;
        if (result === 'refused') {
          await this.unqueueRevocation(tokens.refresh);
          return;
        }
        if (!valid) return; // unreachable: stays queued
        if (valid.refresh !== tokens.refresh) {
          await this.revocations?.replace(tokens.refresh, valid.refresh);
        }
        // The old family only: harmless for a new session.
        if (await this.revokeQuietly(valid.access, valid.refresh)) {
          await this.unqueueRevocation(valid.refresh);
        }
      },
    );
  }

  /**
   * Tokens to close the session on the server with: the current ones while the access token is
   * valid, else one refresh (not stored: the session is already over locally). `refused`: the
   * server closed the family already; `unreachable`: no usable answer (it stays queued).
   */
  private async tokensForLogout(
    tokens: Tokens,
  ): Promise<{ access: string; refresh: string } | 'refused' | 'unreachable'> {
    if (tokens.access && this.accessUsable(tokens, this.logoutTimeoutMs)) {
      return { access: tokens.access, refresh: tokens.refresh };
    }
    try {
      const response = await authApi.refresh(this.http, tokens.refresh, this.logoutTimeoutMs);
      return loginTokens(response, '/api/auth/refresh');
    } catch (error) {
      return isRefreshRefused(error) ? 'refused' : 'unreachable';
    }
  }

  private async queueRevocation(refreshToken: string): Promise<void> {
    try {
      await this.revocations?.enqueue(refreshToken);
    } catch {
      // Never blocks the end of the session.
    }
  }

  private async isQueuedForRevocation(refreshToken: string): Promise<boolean> {
    try {
      return (await this.revocations?.contains(refreshToken)) ?? false;
    } catch {
      return false;
    }
  }

  private async unqueueRevocation(refreshToken: string): Promise<void> {
    try {
      await this.revocations?.remove(refreshToken);
    } catch {
      // A leftover entry is refused (401) and removed by the next run.
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Signed-in requests
  // ---------------------------------------------------------------------------------------------

  private async authorizedRequest<T>(
    method: HttpMethod,
    path: string,
    options: RequestOptions = {},
  ): Promise<T> {
    if (options.auth === false) return this.http.request<T>(method, path, options);
    // Unfinished login: nothing but its step and logout leaves the app (they use authApi).
    if (this.state.kind === 'pending') throw new IncompleteSessionError();
    const generation = this.generation;
    const token = await this.getAccessToken();
    try {
      return await this.send<T>(method, path, options, token);
    } catch (error) {
      // The session ended while the request was out: one error for every caller.
      if (generation !== this.generation) throw new SessionEndedError();
      // Only a 401 means "token refused". 403 (incl. MFA_REQUIRED / PASSWORD_CHANGE_REQUIRED) is
      // an answer about the request and never starts a refresh.
      if (!isHttpError(error, 401)) throw this.observe(error);
      // A parallel request may already have rotated the token: use it instead of refreshing again.
      const current = this.tokens?.access;
      const fresh = current && current !== token ? current : await this.refreshSession();
      try {
        return await this.send<T>(method, path, options, fresh);
      } catch (retryError) {
        if (generation !== this.generation) throw new SessionEndedError();
        throw this.observe(retryError);
      }
    }
  }

  private send<T>(
    method: HttpMethod,
    path: string,
    options: RequestOptions,
    token: string,
  ): Promise<T> {
    return this.http.request<T>(method, path, {
      ...options,
      auth: false,
      headers: { ...options.headers, Authorization: `Bearer ${token}` },
    });
  }

  /**
   * 403 `MOBILE_APP_DISABLED` (the tenant switched the app off) or `MOBILE_ROLE_NOT_ALLOWED` (not
   * an active agent any more) from any endpoint: sign out once, with its own message. No retry
   * and no registration loop follow (MOB-010).
   */
  private observe(error: unknown): unknown {
    if (isHttpError(error, 403) && this.state.kind === 'signedIn') {
      if (hasProblemCode(error, ProblemCode.MOBILE_APP_DISABLED)) {
        void this.signOut('mobileAppDisabled');
      } else if (hasProblemCode(error, ProblemCode.MOBILE_ROLE_NOT_ALLOWED)) {
        void this.signOut('mobileRoleNotAllowed');
      }
    }
    return error;
  }

  // ---------------------------------------------------------------------------------------------
  // Helpers
  // ---------------------------------------------------------------------------------------------

  /** Memory side of every session end: later answers of this session are dropped. */
  private dropSession(): void {
    this.generation++;
    this.tokens = null;
    this.refreshFlight = null;
    this.cancelReconnect();
  }

  /**
   * Queues end-of-session work: `local` after the previous local parts, `remote` after it and
   * after the previous remote parts. Never rejects; resolves when both are done.
   */
  private inBackground(
    local: (() => Promise<void>) | null,
    remote: () => Promise<void>,
  ): Promise<void> {
    const localRun = this.closingLocal.then(local ?? (() => undefined)).catch(() => undefined);
    this.closingLocal = localRun;
    const run = Promise.all([this.closing, localRun])
      .then(remote)
      .catch(() => undefined);
    this.closing = run;
    return run;
  }

  /** Tokens as just received: the access expiry is pinned to the device clock now. */
  private received(tokens: { access: string; refresh: string }): Tokens & { access: string } {
    return { ...tokens, accessExpiresAt: localExpiry(tokens.access, this.now()) };
  }

  private accessUsable(tokens: Tokens, marginMs: number): boolean {
    return (
      tokens.access !== null &&
      tokens.accessExpiresAt !== null &&
      tokens.accessExpiresAt - marginMs > this.now()
    );
  }

  /** Stores the refresh token; a session ended meanwhile must not leave it behind. */
  private async persist(refreshToken: string, generation: number): Promise<void> {
    try {
      await this.store.save(refreshToken);
    } catch {
      // Keystore unavailable: the session works in memory and is lost on the next cold start.
    }
    if (generation !== this.generation) {
      await this.clearStore();
      throw new SessionEndedError();
    }
  }

  private async clearStore(): Promise<void> {
    try {
      await this.store.clear();
    } catch {
      // Nothing more to do: a value left behind is refused by the server on the next start.
    }
  }

  /**
   * `/logout`, best effort (the local state is cleared anyway). True when the session is closed on
   * the server: 204, or 401 / 403 (already closed or never valid).
   */
  private async revokeQuietly(access: string, refresh: string): Promise<boolean> {
    try {
      await authApi.logout(this.http, access, refresh, this.logoutTimeoutMs);
      return true;
    } catch (error) {
      return isRefreshRefused(error);
    }
  }

  /**
   * Runs the device-wide Voice / device hook, bounded by the hook timeout. The hook gets a gate
   * that closes when a new session starts on this phone or when the timeout gave up on it, so a
   * hook still running cannot unregister or delete the binding of the next session (S1).
   */
  private async runHook(
    noNewSession: () => boolean,
    hook: (gate: () => boolean) => Promise<void>,
  ): Promise<void> {
    if (!noNewSession()) return;
    let open = true;
    const gate = () => open && noNewSession();
    let timer: ReturnType<typeof setTimeout> | undefined;
    try {
      await Promise.race([
        hook(gate),
        new Promise<void>((resolve) => {
          timer = setTimeout(resolve, this.hookTimeoutMs);
        }),
      ]);
    } catch {
      // A failing Voice SDK / device call never blocks the end of the session.
    } finally {
      open = false;
      clearTimeout(timer);
    }
  }

  private setState(next: SessionState): void {
    this.state = next;
    for (const listener of [...this.listeners]) listener();
  }
}

/**
 * The server refused the refresh token: 401 (`invalid-token`: unknown, rotated, expired, revoked)
 * or 403 (`account-disabled`: user or tenant inactive), the only answers AuthServiceImpl.refresh
 * gives about the token (EPIC-36-PLAN §2.1). 400 / 422 are left out: the backend returns them only
 * for a malformed body (unreadable JSON, blank `refreshToken`), which this client never sends, so
 * they would come from something in between. Every other answer keeps the session: 404, 407, 421,
 * 426, 451… from a proxy, WAF, captive portal or a half-deployed ingress must not sign out every
 * agent; 408, 429, 5xx, network errors and timeouts neither.
 */
export function isRefreshRefused(error: unknown): boolean {
  return error instanceof HttpError && (error.status === 401 || error.status === 403);
}

/**
 * Step of an unfinished login. The body flags and the token's `pending` claim are both sources of
 * truth (fail closed): a pending token is never taken for a full session, even without the flags.
 */
function pendingStepOf(
  accessToken: string,
  passwordResetRequired: boolean,
  mfaRequired: boolean,
): PendingStep | 'unknown' | null {
  const pending = readAccessClaims(accessToken)?.pending ?? null;
  if (passwordResetRequired || pending === 'PASSWORD_CHANGE') return 'passwordChange';
  if (mfaRequired || pending === 'MFA') return 'mfa';
  return pending === null ? null : 'unknown';
}

/**
 * Device-clock expiry of an access token received at `receivedAt`: its lifetime from the server's
 * own claims (`exp - iat`), so a phone clock minutes off neither expires every token at once nor
 * keeps an expired one. Without `iat`, falls back to `exp` against the device clock.
 */
function localExpiry(accessToken: string, receivedAt: number): number | null {
  const claims = readAccessClaims(accessToken);
  if (!claims) return null;
  if (claims.iat !== null && claims.exp > claims.iat) {
    return receivedAt + (claims.exp - claims.iat) * 1000;
  }
  return claims.exp * 1000;
}

function loginTokens(
  response: { accessToken?: unknown; refreshToken?: unknown } | null | undefined,
  path: string,
): { access: string; refresh: string } {
  const access = response?.accessToken;
  const refresh = response?.refreshToken;
  if (
    typeof access !== 'string' ||
    typeof refresh !== 'string' ||
    refresh.trim() === '' ||
    !readAccessClaims(access)
  ) {
    throw new InvalidResponseError('POST', path, 200);
  }
  return { access, refresh };
}

function userOf(accessToken: string): SessionUser {
  const claims = readAccessClaims(accessToken);
  if (!claims) throw new InvalidResponseError('POST', '/api/auth', 200);
  return {
    userId: claims.userId,
    email: claims.email,
    role: claims.role,
    tenantId: claims.tenantId,
    tenantName: claims.tenantName,
  };
}

function sameUser(a: SessionUser, b: SessionUser): boolean {
  return (
    a.userId === b.userId &&
    a.email === b.email &&
    a.role === b.role &&
    a.tenantId === b.tenantId &&
    a.tenantName === b.tenantName
  );
}
