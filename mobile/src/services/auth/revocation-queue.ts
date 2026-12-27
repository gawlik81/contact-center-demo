import * as SecureStore from 'expo-secure-store';

import { HttpError, type HttpClient } from '@/services/api';

import * as authApi from './auth-api';

/**
 * Refresh tokens of sessions the agent signed out of while the server could not be told (offline
 * sign-out, accepted in v1 by the owner 2026-12-24): kept in the Keystore under their own key,
 * "to be revoked", and closed on the server later (MOB-010).
 */
export interface RevocationStore {
  load(): Promise<string[]>;
  save(tokens: readonly string[]): Promise<void>;
}

/** SecureStore key; letters, digits, `.`, `-`, `_` only. */
export const PENDING_REVOCATIONS_KEY = 'cc.session.pendingRevocations';

/**
 * Sessions kept at most: a few offline sign-outs in a row. Past it the OLDEST entry is dropped on
 * purpose (never the newest, the agent's last session): its family still ends on the server by
 * its own TTL (up to 30 days for a device-bound one), so the cap only bounds the Keystore entry.
 */
export const MAX_PENDING_REVOCATIONS = 3;

export const secureRevocationStore: RevocationStore = {
  load: async () => parseTokens(await SecureStore.getItemAsync(PENDING_REVOCATIONS_KEY)),
  save: async (tokens) => {
    if (tokens.length === 0) await SecureStore.deleteItemAsync(PENDING_REVOCATIONS_KEY);
    else await SecureStore.setItemAsync(PENDING_REVOCATIONS_KEY, JSON.stringify(tokens));
  },
};

function parseTokens(raw: string | null): string[] {
  if (!raw) return [];
  try {
    const value: unknown = JSON.parse(raw);
    return Array.isArray(value)
      ? value.filter((t): t is string => typeof t === 'string' && t !== '')
      : [];
  } catch {
    return [];
  }
}

/**
 * 401 / 403: the server already closed (or never knew) this family, so there is nothing left to
 * revoke and the entry goes. Anything else (network, timeout, 5xx, 429, a proxy's 4xx) keeps it.
 */
function closedOnServer(error: unknown): boolean {
  return error instanceof HttpError && (error.status === 401 || error.status === 403);
}

/**
 * The queue of sessions to close on the server. `/api/auth/logout` needs a valid access token, so
 * each entry is refreshed first (one new pair; the successor replaces the entry in the Keystore
 * BEFORE the logout, because the presented token is dead after the rotation), then logged out.
 * An entry goes after a successful logout or a 401 / 403 of either call. A failure without an
 * answer keeps the entry and stops the run; the next one comes at the next app start or when the
 * network is back. Runs one at a time. Tokens are never logged.
 */
export class RevocationQueue {
  private running: Promise<void> | null = null;
  /** Serializes the Keystore read-modify-write of `enqueue`, `remove` and the run. */
  private writes: Promise<void> = Promise.resolve();

  constructor(
    private readonly http: HttpClient,
    private readonly store: RevocationStore = secureRevocationStore,
    private readonly timeoutMs = 5_000,
  ) {}

  /**
   * Keeps `refreshToken` to be revoked later: deduplicated, appended as the newest, and when more
   * than {@link MAX_PENDING_REVOCATIONS} are waiting the oldest one is dropped (see there).
   */
  enqueue(refreshToken: string): Promise<void> {
    return this.update((tokens) =>
      [...tokens.filter((t) => t !== refreshToken), refreshToken].slice(-MAX_PENDING_REVOCATIONS),
    );
  }

  /** `refreshToken` waits to be revoked (a restore must not resume it). */
  async contains(refreshToken: string): Promise<boolean> {
    return (await this.read()).includes(refreshToken);
  }

  /** Drops `refreshToken` (revoked, or the server refused it). */
  remove(refreshToken: string): Promise<void> {
    return this.update((tokens) => tokens.filter((t) => t !== refreshToken));
  }

  /** `previous` was rotated into `next`: only `next` can still be revoked. */
  replace(previous: string, next: string): Promise<void> {
    return this.update((tokens) =>
      tokens.includes(previous) ? tokens.map((t) => (t === previous ? next : t)) : tokens,
    );
  }

  /** Closes every queued session on the server; joins a run in progress. Never rejects. */
  drain(): Promise<void> {
    this.running ??= this.run().finally(() => {
      this.running = null;
    });
    return this.running;
  }

  private async run(): Promise<void> {
    let tokens: string[];
    try {
      tokens = await this.read();
    } catch {
      return;
    }
    for (const token of tokens) {
      if (!(await this.revoke(token))) return;
    }
  }

  /** False: no answer, stop here and keep the entry for the next run. */
  private async revoke(token: string): Promise<boolean> {
    let pair: { access: string; refresh: string };
    try {
      const response = await authApi.refresh(this.http, token, this.timeoutMs);
      if (typeof response?.accessToken !== 'string' || typeof response.refreshToken !== 'string') {
        // Unreadable: the token was probably rotated; nothing more can be done with it.
        await this.remove(token);
        return true;
      }
      pair = { access: response.accessToken, refresh: response.refreshToken };
    } catch (error) {
      if (!closedOnServer(error)) return false;
      await this.remove(token);
      return true;
    }
    await this.replace(token, pair.refresh);
    try {
      await authApi.logout(this.http, pair.access, pair.refresh, this.timeoutMs);
    } catch (error) {
      if (!closedOnServer(error)) return false;
    }
    await this.remove(pair.refresh);
    return true;
  }

  private read(): Promise<string[]> {
    const read = this.writes.then(() => this.store.load());
    this.writes = read.then(
      () => undefined,
      () => undefined,
    );
    return read;
  }

  private update(change: (tokens: string[]) => string[]): Promise<void> {
    const write = this.writes.then(async () => {
      let tokens: string[];
      try {
        tokens = await this.store.load();
      } catch {
        tokens = [];
      }
      const next = change(tokens);
      if (next.length === tokens.length && next.every((t, i) => t === tokens[i])) return;
      try {
        await this.store.save(next);
      } catch {
        // Keystore unavailable: the token cannot be kept; the server expires the family itself.
      }
    });
    this.writes = write.catch(() => undefined);
    return this.writes;
  }
}

/** The network signal the retry needs (`NetworkSource` of the realtime client). */
export interface NetworkSignal {
  subscribe(listener: (online: boolean) => void): () => void;
}

/**
 * Drains the queue each time the network comes back (offline → online); the start of the app
 * drains it in `SessionManager.restore`. Returns the unsubscribe.
 */
export function drainOnReconnect(network: NetworkSignal, drain: () => Promise<void>): () => void {
  let online: boolean | null = null;
  return network.subscribe((next) => {
    const back = online === false && next;
    online = next;
    if (back) void drain().catch(() => undefined);
  });
}
