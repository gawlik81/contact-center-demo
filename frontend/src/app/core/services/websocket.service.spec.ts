import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Subject, of, throwError } from 'rxjs';
import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { Client } from '@stomp/stompjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthService } from './auth.service';
import {
  DEDUPE_MAX_ENTRIES,
  DEDUPE_WINDOW_MS,
  EventDeduper,
  HEARTBEAT_INCOMING_MS,
  HEARTBEAT_OUTGOING_MS,
  HEARTBEAT_TOLERANCE_MULTIPLIER,
  RECONNECT_NOTICE_DELAY_MS,
  wsEventDedupeKey,
  PRESENCE_PING_DESTINATION,
  PRESENCE_PING_INTERVAL_MS,
  RECONNECT_MAX_DELAY_MS,
  WAKE_DEBOUNCE_MS,
  WebSocketService,
  classifyCloseReason,
  classifyStompError,
  computeReconnectDelay,
  computeTokenReconnectDelay,
  MAX_RENEWAL_ATTEMPTS,
  STABLE_CONNECTION_MS,
  TOKEN_RECONNECT_JITTER_MS,
} from './websocket.service';
import { GOLDEN } from '../utils/ws-golden-fixtures';

/** Role of the signed-in user as seen by the mocked AuthService (decides the tenant topic, BE-235). */
let role: string | null = 'AGENT';
beforeEach(() => {
  role = 'AGENT';
});

describe('WebSocketService presence ping (FE-164)', () => {
  let service: WebSocketService;
  let client: Client;
  let connected = false;
  let publish: ReturnType<typeof vi.fn>;
  const pings = () =>
    publish.mock.calls.filter(
      (c) => (c[0] as { destination: string }).destination === PRESENCE_PING_DESTINATION,
    ).length;
  const open = () => {
    connected = true;
    client.onConnect({} as never);
  };
  const close = () => {
    connected = false;
    client.onWebSocketClose({} as never);
  };

  beforeEach(() => {
    vi.useFakeTimers();
    connected = false;
    vi.spyOn(Client.prototype, 'activate').mockImplementation(() => undefined);
    vi.spyOn(Client.prototype, 'deactivate').mockResolvedValue(undefined);
    publish = vi.spyOn(Client.prototype, 'publish').mockImplementation(() => undefined);
    vi.spyOn(Client.prototype, 'subscribe').mockReturnValue({} as never);
    vi.spyOn(Client.prototype, 'connected', 'get').mockImplementation(() => connected);
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        {
          provide: AuthService,
          useValue: {
            getAccessToken: () => 't',
            currentUserId: () => 'u-1',
            currentTenantId: () => 't-1',
            currentRole: () => role,
          },
        },
      ],
    });
    service = TestBed.inject(WebSocketService);
    service.connect();
    client = (service as unknown as { client: Client }).client;
  });

  afterEach(() => {
    service.disconnect();
    vi.restoreAllMocks();
    vi.useRealTimers();
  });

  it('does not ping before the connection is up', () => {
    vi.advanceTimersByTime(PRESENCE_PING_INTERVAL_MS * 3);
    expect(pings()).toBe(0);
  });

  it('pings right after connect and then every interval', () => {
    open();
    expect(pings()).toBe(1);
    vi.advanceTimersByTime(PRESENCE_PING_INTERVAL_MS);
    expect(pings()).toBe(2);
    vi.advanceTimersByTime(PRESENCE_PING_INTERVAL_MS * 2);
    expect(pings()).toBe(4);
  });

  it('stops when the socket closes and resumes with one timer after a reconnect', () => {
    open();
    close();
    vi.advanceTimersByTime(PRESENCE_PING_INTERVAL_MS * 3);
    expect(pings()).toBe(1);

    open();
    expect(pings()).toBe(2);
    vi.advanceTimersByTime(PRESENCE_PING_INTERVAL_MS);
    expect(pings()).toBe(3);
  });

  it('a second connect callback without a close does not stack timers', () => {
    open();
    open();
    vi.advanceTimersByTime(PRESENCE_PING_INTERVAL_MS);
    expect(pings()).toBe(3);
  });

  it('stops on disconnect()', () => {
    open();
    service.disconnect();
    vi.advanceTimersByTime(PRESENCE_PING_INTERVAL_MS * 3);
    expect(pings()).toBe(1);
  });

  it('stops the ping on a STOMP error and on a WebSocket error', () => {
    vi.spyOn(console, 'error').mockImplementation(() => undefined);
    open();
    client.onStompError({} as never);
    vi.advanceTimersByTime(PRESENCE_PING_INTERVAL_MS * 3);
    expect(pings()).toBe(1);
    expect(service.connectionState()).toBe('ERROR');

    open();
    expect(pings()).toBe(2);
    client.onWebSocketError({} as never);
    vi.advanceTimersByTime(PRESENCE_PING_INTERVAL_MS * 3);
    expect(pings()).toBe(2);
    expect(service.connectionState()).toBe('ERROR');
  });

  it('does not publish a ping when the socket silently dropped between ticks', () => {
    open();
    connected = false; // half-open: no close callback yet
    vi.advanceTimersByTime(PRESENCE_PING_INTERVAL_MS);
    expect(pings()).toBe(1);
  });

  describe('wake-up (throttled background tab)', () => {
    const setVisibility = (state: 'visible' | 'hidden') =>
      vi.spyOn(document, 'visibilityState', 'get').mockReturnValue(state);

    it('pings once, debounced, when the tab becomes visible, focus and online arrive together', () => {
      open();
      setVisibility('visible');
      document.dispatchEvent(new Event('visibilitychange'));
      window.dispatchEvent(new Event('focus'));
      window.dispatchEvent(new Event('online'));
      expect(pings()).toBe(1);
      vi.advanceTimersByTime(WAKE_DEBOUNCE_MS);
      expect(pings()).toBe(2);
    });

    it('ignores the tab being hidden', () => {
      open();
      setVisibility('hidden');
      document.dispatchEvent(new Event('visibilitychange'));
      vi.advanceTimersByTime(WAKE_DEBOUNCE_MS * 2);
      expect(pings()).toBe(1);
    });

    it('notifies onWake subscribers until they unregister', () => {
      open();
      const cb = vi.fn();
      const off = service.onWake(cb);
      window.dispatchEvent(new Event('online'));
      vi.advanceTimersByTime(WAKE_DEBOUNCE_MS);
      expect(cb).toHaveBeenCalledTimes(1);
      off();
      window.dispatchEvent(new Event('online'));
      vi.advanceTimersByTime(WAKE_DEBOUNCE_MS);
      expect(cb).toHaveBeenCalledTimes(1);
    });

    it('disconnect() removes the listeners and a pending debounce', () => {
      open();
      window.dispatchEvent(new Event('focus'));
      service.disconnect();
      vi.advanceTimersByTime(WAKE_DEBOUNCE_MS);
      window.dispatchEvent(new Event('focus'));
      vi.advanceTimersByTime(WAKE_DEBOUNCE_MS);
      expect(pings()).toBe(1);
    });
  });
});

describe('computeReconnectDelay / classifyStompError (FE-169)', () => {
  it('doubles the ceiling, caps it at 30 s and keeps jitter within [ceiling/2, ceiling]', () => {
    expect(computeReconnectDelay(0, () => 0)).toBe(500);
    expect(computeReconnectDelay(0, () => 0.999999)).toBe(1000);
    expect(computeReconnectDelay(1, () => 0)).toBe(1000);
    expect(computeReconnectDelay(2, () => 0)).toBe(2000);
    expect(computeReconnectDelay(4, () => 0)).toBe(8000);
    expect(computeReconnectDelay(5, () => 0)).toBe(15000);
    expect(computeReconnectDelay(50, () => 0)).toBe(15000);
    expect(computeReconnectDelay(50, () => 0.999999)).toBe(RECONNECT_MAX_DELAY_MS);
  });

  it('never classifies by the message text (FE-172)', () => {
    const f = (message: string): { headers: Record<string, string> } => ({ headers: { message } });
    expect(classifyStompError(f('Brak uprawnień do wskazanej destynacji STOMP'))).toBe('OTHER');
    expect(classifyStompError(f('Nieprawidłowy token JWT: expired'))).toBe('OTHER');
    expect(classifyStompError(f('Brak tokenu uwierzytelniającego.'))).toBe('OTHER');
    expect(classifyStompError({ headers: {} })).toBe('OTHER');
    expect(classifyStompError({})).toBe('OTHER');
  });

  describe('by native `code` header (FE-171)', () => {
    const withCode = (code: string, message?: string): { headers: Record<string, string> } => ({
      headers: message ? { code, message } : { code },
    });

    it.each([
      ['WS_FORBIDDEN', 'FORBIDDEN'],
      ['WS_TOKEN_EXPIRED', 'TOKEN'],
      ['WS_TOKEN_INVALID', 'TOKEN'],
      ['WS_TOKEN_MISSING', 'TOKEN'],
      ['AUTH_INCOMPLETE', 'INCOMPLETE'],
      ['WS_NO_SESSION', 'OTHER'],
      ['WS_INTERNAL', 'OTHER'],
    ])('maps %s to %s', (code, kind) => {
      expect(classifyStompError(withCode(code))).toBe(kind);
    });

    it('treats an unknown code as OTHER (plain reconnect)', () => {
      expect(classifyStompError(withCode('WS_SOMETHING_NEW'))).toBe('OTHER');
      expect(classifyStompError(withCode('toString'))).toBe('OTHER');
    });

    it('treats an empty code as absent: OTHER, whatever the message says', () => {
      expect(classifyStompError(withCode('', 'Brak uprawnień do wskazanej destynacji'))).toBe(
        'OTHER',
      );
      expect(classifyStompError(withCode('', 'Nieprawidłowy token JWT'))).toBe('OTHER');
    });

    it('warns once per unknown code', () => {
      const warn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);
      classifyStompError(withCode('WS_WARN_ONCE'));
      classifyStompError(withCode('WS_WARN_ONCE'));
      expect(warn).toHaveBeenCalledTimes(1);
      warn.mockRestore();
    });

    it('ignores the message text when a code is present', () => {
      expect(classifyStompError(withCode('WS_INTERNAL', 'Brak uprawnień'))).toBe('OTHER');
      expect(classifyStompError(withCode('WS_FORBIDDEN', 'Nieprawidłowy token JWT'))).toBe(
        'FORBIDDEN',
      );
      expect(classifyStompError(withCode('WS_TOKEN_EXPIRED', 'Brak uprawnień'))).toBe('TOKEN');
      expect(classifyStompError(withCode('WS_UNKNOWN', 'Nieprawidłowy token JWT'))).toBe('OTHER');
    });
  });
});

describe('WebSocketService reconnect (FE-169)', () => {
  let service: WebSocketService;
  let client: Client;
  let activate: ReturnType<typeof vi.fn>;
  let refresh: ReturnType<typeof vi.fn>;
  let authenticated = true;
  const err = (code?: string) => client.onStompError({ headers: code ? { code } : {} } as never);
  const drop = () => client.onWebSocketClose({} as never);
  const current = () => (service as unknown as { client: Client }).client;
  const subscribeSpy = () => vi.mocked(Client.prototype.subscribe);

  beforeEach(() => {
    vi.useFakeTimers();
    vi.spyOn(console, 'error').mockImplementation(() => undefined);
    vi.spyOn(Math, 'random').mockReturnValue(0); // jitter floor: delay = ceiling / 2
    activate = vi.spyOn(Client.prototype, 'activate').mockImplementation(() => undefined);
    vi.spyOn(Client.prototype, 'deactivate').mockResolvedValue(undefined);
    vi.spyOn(Client.prototype, 'publish').mockImplementation(() => undefined);
    vi.spyOn(Client.prototype, 'subscribe').mockReturnValue({} as never);
    vi.spyOn(Client.prototype, 'connected', 'get').mockReturnValue(true);
    refresh = vi.fn(() => of({}));
    authenticated = true;
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        {
          provide: AuthService,
          useValue: {
            getAccessToken: () => 't',
            currentUserId: () => 'u-1',
            currentTenantId: () => 't-1',
            currentRole: () => role,
            refresh,
            endIncompleteSession: vi.fn(),
            isAuthenticated: () => authenticated,
          },
        },
      ],
    });
    service = TestBed.inject(WebSocketService);
    service.connect();
    client = (service as unknown as { client: Client }).client;
    activate.mockClear();
  });

  afterEach(() => {
    service.disconnect();
    vi.restoreAllMocks();
    vi.useRealTimers();
  });

  it('retries a plain drop with growing delays: 500 ms, 1 s, 2 s (random = 0)', async () => {
    drop();
    await vi.advanceTimersByTimeAsync(499);
    expect(activate).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(1);
    expect(activate).toHaveBeenCalledTimes(1);

    drop();
    await vi.advanceTimersByTimeAsync(999);
    expect(activate).toHaveBeenCalledTimes(1);
    await vi.advanceTimersByTimeAsync(1);
    expect(activate).toHaveBeenCalledTimes(2);

    drop();
    await vi.advanceTimersByTimeAsync(1999);
    expect(activate).toHaveBeenCalledTimes(2);
    await vi.advanceTimersByTimeAsync(1);
    expect(activate).toHaveBeenCalledTimes(3);
  });

  it('a duplicate close during the wait does not stack a second timer', async () => {
    drop();
    drop();
    await vi.advanceTimersByTimeAsync(1000);
    expect(activate).toHaveBeenCalledTimes(1);
  });

  it('resets the backoff after a successful connect', async () => {
    for (let i = 0; i < 3; i++) {
      drop();
      await vi.advanceTimersByTimeAsync(30000);
    }
    client.onConnect({} as never);
    activate.mockClear();
    drop();
    await vi.advanceTimersByTimeAsync(500);
    expect(activate).toHaveBeenCalledTimes(1);
  });

  it('an authorization ERROR stops reconnecting and exposes FORBIDDEN', async () => {
    err('WS_FORBIDDEN');
    drop(); // the server closes the session after ERROR
    await vi.advanceTimersByTimeAsync(60000);
    expect(activate).not.toHaveBeenCalled();
    expect(service.connectionState()).toBe('FORBIDDEN');
  });

  const errCode = (code: string) => client.onStompError({ headers: { code } } as never);

  it('WS_FORBIDDEN stops reconnecting and exposes FORBIDDEN (FE-171)', async () => {
    errCode('WS_FORBIDDEN');
    drop();
    await vi.advanceTimersByTimeAsync(60000);
    expect(activate).not.toHaveBeenCalled();
    expect(refresh).not.toHaveBeenCalled();
    expect(service.connectionState()).toBe('FORBIDDEN');
  });

  it('AUTH_INCOMPLETE: no token refresh, no reconnect loop, the session is ended (FE-200)', async () => {
    errCode('AUTH_INCOMPLETE');
    drop(); // the server closes the connection after ERROR
    await vi.advanceTimersByTimeAsync(120000);

    expect(refresh).not.toHaveBeenCalled();
    expect(activate).not.toHaveBeenCalled();
    expect(service.connectionState()).toBe('FORBIDDEN');
    expect(TestBed.inject(AuthService).endIncompleteSession).toHaveBeenCalledTimes(1);
  });

  it('AUTH_INCOMPLETE in the close reason alone behaves the same (FE-200)', async () => {
    client.onWebSocketClose({ reason: 'AUTH_INCOMPLETE' } as never);
    await vi.advanceTimersByTimeAsync(120000);

    expect(refresh).not.toHaveBeenCalled();
    expect(activate).not.toHaveBeenCalled();
    expect(TestBed.inject(AuthService).endIncompleteSession).toHaveBeenCalledTimes(1);
  });

  it('two WS_TOKEN_EXPIRED without a connect between: one refresh, then SESSION_EXPIRED (FE-171)', async () => {
    errCode('WS_TOKEN_EXPIRED');
    drop();
    await vi.advanceTimersByTimeAsync(1);
    errCode('WS_TOKEN_EXPIRED');
    drop();
    await vi.advanceTimersByTimeAsync(60000);
    expect(refresh).toHaveBeenCalledTimes(1);
    expect(activate).toHaveBeenCalledTimes(1);
    expect(service.connectionState()).toBe('SESSION_EXPIRED');
  });

  it('WS_NO_SESSION is a plain reconnect without a token refresh (FE-171)', async () => {
    errCode('WS_NO_SESSION');
    expect(service.connectionState()).toBe('ERROR');
    drop();
    await vi.advanceTimersByTimeAsync(1000);
    expect(refresh).not.toHaveBeenCalled();
    expect(activate).toHaveBeenCalledTimes(1);
  });

  it('an unrelated ERROR frame is a transient drop and is retried', async () => {
    err();
    expect(service.connectionState()).toBe('ERROR');
    drop();
    await vi.advanceTimersByTimeAsync(1000);
    expect(activate).toHaveBeenCalledTimes(1);
  });

  it('a token ERROR refreshes the token once and reconnects at once', async () => {
    err('WS_TOKEN_EXPIRED');
    drop();
    await vi.advanceTimersByTimeAsync(1);
    expect(refresh).toHaveBeenCalledTimes(1);
    expect(activate).toHaveBeenCalledTimes(1);
  });

  it('a second token ERROR without a successful connect gives up: SESSION_EXPIRED', async () => {
    err('WS_TOKEN_EXPIRED');
    drop();
    await vi.advanceTimersByTimeAsync(1);
    err('WS_TOKEN_EXPIRED');
    drop();
    await vi.advanceTimersByTimeAsync(60000);
    expect(refresh).toHaveBeenCalledTimes(1);
    expect(activate).toHaveBeenCalledTimes(1);
    expect(service.connectionState()).toBe('SESSION_EXPIRED');
  });

  it('a failed token refresh gives up: SESSION_EXPIRED', async () => {
    refresh.mockReturnValue(throwError(() => new Error('401')));
    err('WS_TOKEN_MISSING');
    drop();
    await vi.advanceTimersByTimeAsync(60000);
    expect(activate).not.toHaveBeenCalled();
    expect(service.connectionState()).toBe('SESSION_EXPIRED');
  });

  describe('close reason (FE-182)', () => {
    const dropWith = (reason?: string) =>
      client.onWebSocketClose((reason === undefined ? {} : { reason }) as never);

    it('classifies only an exact, trimmed known code', () => {
      expect(classifyCloseReason('WS_FORBIDDEN')).toBe('FORBIDDEN');
      expect(classifyCloseReason('  WS_TOKEN_INVALID ')).toBe('TOKEN');
      expect(classifyCloseReason('WS_INTERNAL')).toBe('OTHER');
      expect(classifyCloseReason('')).toBeNull();
      expect(classifyCloseReason(undefined)).toBeNull();
      expect(classifyCloseReason('ws_forbidden')).toBeNull();
      expect(classifyCloseReason('Going away')).toBeNull();
      expect(classifyCloseReason('x WS_FORBIDDEN')).toBeNull();
      expect(classifyCloseReason('toString')).toBeNull();
    });

    it('ERROR with a code stops reconnecting (primary path)', async () => {
      err('WS_FORBIDDEN');
      await vi.advanceTimersByTimeAsync(60000);
      expect(service.connectionState()).toBe('FORBIDDEN');
      expect(activate).not.toHaveBeenCalled();
    });

    it('close with WS_FORBIDDEN and no ERROR frame halts like the ERROR would', async () => {
      dropWith('WS_FORBIDDEN');
      await vi.advanceTimersByTimeAsync(60000);
      expect(service.connectionState()).toBe('FORBIDDEN');
      expect(activate).not.toHaveBeenCalled();
      expect(refresh).not.toHaveBeenCalled();
    });

    it('close with a token code refreshes once and reconnects at once', async () => {
      dropWith('WS_TOKEN_EXPIRED');
      expect(service.renewingSession()).toBe(true);
      await vi.advanceTimersByTimeAsync(TOKEN_RECONNECT_JITTER_MS + 1);
      expect(refresh).toHaveBeenCalledTimes(1);
      expect(activate).toHaveBeenCalledTimes(1);
    });

    it('close with WS_INTERNAL is a plain reconnect with backoff', async () => {
      dropWith('WS_INTERNAL');
      expect(service.connectionState()).toBe('ERROR');
      await vi.advanceTimersByTimeAsync(1000);
      expect(refresh).not.toHaveBeenCalled();
      expect(activate).toHaveBeenCalledTimes(1);
    });

    it.each([[undefined], [''], ['   '], ['Going away'], ['WS_SOMETHING_NEW']])(
      'close with reason %j keeps the plain-drop behaviour',
      async (reason) => {
        dropWith(reason);
        expect(service.connectionState()).toBe('DISCONNECTED');
        await vi.advanceTimersByTimeAsync(1000);
        expect(refresh).not.toHaveBeenCalled();
        expect(activate).toHaveBeenCalledTimes(1);
      },
    );

    it('ERROR then close with the same code is handled once (token: one refresh)', async () => {
      err('WS_TOKEN_EXPIRED');
      dropWith('WS_TOKEN_EXPIRED');
      await vi.advanceTimersByTimeAsync(60000);
      expect(refresh).toHaveBeenCalledTimes(1);
      expect(activate).toHaveBeenCalledTimes(1);
      expect(service.connectionState()).not.toBe('SESSION_EXPIRED');
    });

    it('ERROR then close with the same code is handled once (forbidden)', async () => {
      err('WS_FORBIDDEN');
      dropWith('WS_FORBIDDEN');
      await vi.advanceTimersByTimeAsync(60000);
      expect(service.connectionState()).toBe('FORBIDDEN');
      expect(activate).not.toHaveBeenCalled();
    });

    it('ERROR with a code wins over a different close reason of the same connection', async () => {
      err('WS_INTERNAL');
      dropWith('WS_FORBIDDEN');
      await vi.advanceTimersByTimeAsync(1000);
      expect(service.connectionState()).not.toBe('FORBIDDEN');
      expect(activate).toHaveBeenCalledTimes(1);
    });

    it('the next connection attempt is classified afresh', async () => {
      err('WS_INTERNAL');
      dropWith();
      await vi.advanceTimersByTimeAsync(1000); // reconnect: beforeConnect re-arms the guard
      client.beforeConnect?.(client);
      dropWith('WS_FORBIDDEN');
      expect(service.connectionState()).toBe('FORBIDDEN');
    });

    it('a late close of a superseded socket with WS_FORBIDDEN does not halt the new attempt', async () => {
      const oldSocket = {};
      const newSocket = {};
      const wsGetter = vi.spyOn(Client.prototype, 'webSocket', 'get');
      wsGetter.mockReturnValue(oldSocket as never);
      err('WS_INTERNAL'); // OTHER: reconnect scheduled
      await vi.advanceTimersByTimeAsync(1000);
      client.beforeConnect?.(client); // new attempt starts, errorHandled re-armed
      wsGetter.mockReturnValue(newSocket as never);
      client.onWebSocketClose({ target: oldSocket, reason: 'WS_FORBIDDEN' } as never);
      expect(service.connectionState()).not.toBe('FORBIDDEN');
      await vi.advanceTimersByTimeAsync(60000);
      expect(service.isTerminal()).toBe(false);
      // the new socket's own close is still classified
      client.onWebSocketClose({ target: newSocket, reason: 'WS_FORBIDDEN' } as never);
      expect(service.connectionState()).toBe('FORBIDDEN');
      wsGetter.mockRestore();
    });

    it('a stable connection closed with WS_TOKEN_EXPIRED re-arms the refresh budget (FE-173)', async () => {
      client.onConnect({} as never);
      dropWith('WS_TOKEN_EXPIRED'); // first token close: one refresh
      await vi.advanceTimersByTimeAsync(TOKEN_RECONNECT_JITTER_MS + 1);
      expect(refresh).toHaveBeenCalledTimes(1);
      client.beforeConnect?.(client);
      client.onConnect({} as never);
      await vi.advanceTimersByTimeAsync(STABLE_CONNECTION_MS);
      dropWith('WS_TOKEN_EXPIRED'); // stable: earns a new refresh instead of SESSION_EXPIRED
      await vi.advanceTimersByTimeAsync(TOKEN_RECONNECT_JITTER_MS + 1);
      expect(refresh).toHaveBeenCalledTimes(2);
      expect(service.connectionState()).not.toBe('SESSION_EXPIRED');
    });

    it('a short-lived connection closed with WS_TOKEN_EXPIRED twice ends in SESSION_EXPIRED', async () => {
      client.onConnect({} as never);
      dropWith('WS_TOKEN_EXPIRED');
      await vi.advanceTimersByTimeAsync(TOKEN_RECONNECT_JITTER_MS + 1);
      client.beforeConnect?.(client);
      client.onConnect({} as never);
      await vi.advanceTimersByTimeAsync(1000);
      dropWith('WS_TOKEN_EXPIRED');
      await vi.advanceTimersByTimeAsync(60000);
      expect(refresh).toHaveBeenCalledTimes(1);
      expect(service.connectionState()).toBe('SESSION_EXPIRED');
    });

    it('ERROR without a code is a transient drop: reconnect with growing backoff, no loop', async () => {
      err();
      expect(service.connectionState()).toBe('ERROR');
      drop();
      await vi.advanceTimersByTimeAsync(1000);
      expect(refresh).not.toHaveBeenCalled();
      expect(activate).toHaveBeenCalledTimes(1);
      expect(service.connectionState()).not.toBe('FORBIDDEN');
      expect(service.connectionState()).not.toBe('SESSION_EXPIRED');
    });
  });

  it('disconnect() cancels a pending retry', async () => {
    drop();
    service.disconnect();
    await vi.advanceTimersByTimeAsync(60000);
    expect(activate).not.toHaveBeenCalled();
  });

  it('a late close of a replaced client does not restart the new one (M1)', async () => {
    const old = client;
    service.disconnect();
    service.connect();
    activate.mockClear();
    old.onWebSocketClose({} as never);
    old.onStompError({ headers: { code: 'WS_FORBIDDEN' } } as never);
    await vi.advanceTimersByTimeAsync(60000);
    expect(activate).not.toHaveBeenCalled();
    expect(service.connectionState()).toBe('CONNECTING');
  });

  it('connect() during a backoff wait clears the old timer, so the new client can retry (M2)', async () => {
    drop();
    service.connect();
    activate.mockClear();
    client = current();
    drop();
    await vi.advanceTimersByTimeAsync(500);
    expect(activate).toHaveBeenCalledTimes(1);
  });

  it('a transient ERROR schedules the retry itself, without waiting for a close (S3)', async () => {
    err();
    await vi.advanceTimersByTimeAsync(500);
    expect(activate).toHaveBeenCalledTimes(1);
  });

  it('the state is not CONNECTED while a token refresh is in flight; the close does not retry (S5)', async () => {
    client.onConnect({} as never);
    const pending = new Subject<unknown>();
    refresh.mockReturnValue(pending);
    err('WS_TOKEN_EXPIRED');
    expect(service.connectionState()).toBe('DISCONNECTED');
    drop();
    await vi.advanceTimersByTimeAsync(60000);
    expect(activate).not.toHaveBeenCalled();
    pending.next({});
    await vi.advanceTimersByTimeAsync(1);
    expect(activate).toHaveBeenCalledTimes(1);
  });

  it('a refresh finishing after disconnect()+connect() does not touch the new session (S2)', async () => {
    const pending = new Subject<unknown>();
    refresh.mockReturnValue(pending);
    err('WS_TOKEN_EXPIRED');
    service.disconnect();
    service.connect();
    activate.mockClear();
    expect(pending.observed).toBe(false);
    pending.error(new Error('401'));
    pending.next({});
    await vi.advanceTimersByTimeAsync(60000);
    expect(activate).not.toHaveBeenCalled();
    expect(service.connectionState()).toBe('CONNECTING');
  });

  describe('server-closed session (FE-173)', () => {
    const connected = () => client.onConnect({} as never);

    it('WS_TOKEN_EXPIRED renews silently: refresh, no terminal state, banner flag on then off', async () => {
      connected();
      errCode('WS_TOKEN_EXPIRED');
      expect(service.renewingSession()).toBe(true);
      expect(service.isTerminal()).toBe(false);
      drop();
      await vi.advanceTimersByTimeAsync(1);
      expect(refresh).toHaveBeenCalledTimes(1);
      expect(activate).toHaveBeenCalledTimes(1);
      connected();
      expect(service.renewingSession()).toBe(false);
      expect(service.connectionState()).toBe('CONNECTED');
    });

    it('the jitter window is [0, TOKEN_RECONNECT_JITTER_MS); the reconnect follows the refresh', async () => {
      vi.mocked(Math.random).mockReturnValue(0.5);
      connected();
      errCode('WS_TOKEN_EXPIRED');
      drop();
      await vi.advanceTimersByTimeAsync(TOKEN_RECONNECT_JITTER_MS / 2 - 1);
      expect(refresh).not.toHaveBeenCalled();
      expect(activate).not.toHaveBeenCalled();
      await vi.advanceTimersByTimeAsync(2);
      expect(refresh).toHaveBeenCalledTimes(1);
      expect(activate).toHaveBeenCalledTimes(1);
      expect(computeTokenReconnectDelay(() => 0)).toBe(0);
      expect(computeTokenReconnectDelay(() => 0.999)).toBeLessThan(TOKEN_RECONNECT_JITTER_MS);
    });

    it('WS_TOKEN_INVALID with a refused refresh ends in SESSION_EXPIRED, once, without a loop', async () => {
      refresh.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 403 })));
      connected();
      errCode('WS_TOKEN_INVALID');
      drop();
      await vi.advanceTimersByTimeAsync(120000);
      expect(refresh).toHaveBeenCalledTimes(1);
      expect(activate).not.toHaveBeenCalled();
      expect(service.connectionState()).toBe('SESSION_EXPIRED');
      expect(service.renewingSession()).toBe(false);
    });

    it('a transient refresh failure does NOT end the session: refresh is retried after a backoff, reconnect only after it succeeds', async () => {
      refresh.mockReturnValueOnce(throwError(() => new HttpErrorResponse({ status: 503 })));
      connected();
      errCode('WS_TOKEN_EXPIRED');
      drop();
      await vi.advanceTimersByTimeAsync(1);
      expect(refresh).toHaveBeenCalledTimes(1);
      expect(service.isTerminal()).toBe(false);
      expect(service.renewingSession()).toBe(false); // offline banner may show now
      expect(activate).not.toHaveBeenCalled(); // never reconnect with a known-expired token
      await vi.advanceTimersByTimeAsync(500); // backoff (random = 0): 500 ms
      expect(refresh).toHaveBeenCalledTimes(2);
      await vi.advanceTimersByTimeAsync(1);
      expect(activate).toHaveBeenCalledTimes(1);
    });

    it('hard cap: after MAX_RENEWAL_ATTEMPTS failed renewals the client gives up with SESSION_EXPIRED', async () => {
      refresh.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 429 })));
      connected();
      errCode('WS_TOKEN_EXPIRED');
      drop();
      await vi.advanceTimersByTimeAsync(10 * 60 * 1000);
      expect(refresh).toHaveBeenCalledTimes(MAX_RENEWAL_ATTEMPTS);
      expect(activate).not.toHaveBeenCalled();
      expect(service.connectionState()).toBe('SESSION_EXPIRED');
    });

    it('R4: the refresh itself is jittered, so a mass close does not send a refresh storm', async () => {
      vi.mocked(Math.random).mockReturnValue(0.5);
      connected();
      errCode('WS_TOKEN_EXPIRED');
      drop();
      await vi.advanceTimersByTimeAsync(TOKEN_RECONNECT_JITTER_MS / 2 - 1);
      expect(refresh).not.toHaveBeenCalled();
      await vi.advanceTimersByTimeAsync(1);
      expect(refresh).toHaveBeenCalledTimes(1);
    });

    it('R2: a connection that died young does not count as stable for the next handshake', async () => {
      connected();
      errCode('WS_TOKEN_EXPIRED');
      drop();
      await vi.advanceTimersByTimeAsync(1);
      connected();
      await vi.advanceTimersByTimeAsync(1000);
      drop(); // plain drop after 1 s
      await vi.advanceTimersByTimeAsync(STABLE_CONNECTION_MS * 2); // long backoff/idle time
      errCode('WS_TOKEN_EXPIRED'); // the next handshake is rejected
      await vi.advanceTimersByTimeAsync(60000);
      expect(refresh).toHaveBeenCalledTimes(1);
      expect(service.connectionState()).toBe('SESSION_EXPIRED');
    });

    it('R2: a long-lived connection that dropped plainly keeps its refresh budget', async () => {
      connected();
      errCode('WS_TOKEN_EXPIRED');
      drop();
      await vi.advanceTimersByTimeAsync(1);
      connected();
      await vi.advanceTimersByTimeAsync(STABLE_CONNECTION_MS + 1);
      drop();
      await vi.advanceTimersByTimeAsync(1);
      errCode('WS_TOKEN_EXPIRED');
      await vi.advanceTimersByTimeAsync(1);
      expect(refresh).toHaveBeenCalledTimes(2);
    });

    it('N2: disconnect() during the jitter wait cancels the refresh and clears the flag', async () => {
      vi.mocked(Math.random).mockReturnValue(0.5);
      connected();
      errCode('WS_TOKEN_EXPIRED');
      expect(service.renewingSession()).toBe(true);
      service.disconnect();
      expect(service.renewingSession()).toBe(false);
      await vi.advanceTimersByTimeAsync(60000);
      expect(refresh).not.toHaveBeenCalled();
      expect(activate).not.toHaveBeenCalled();
    });

    it('N2: disconnect() while the refresh is in flight unsubscribes it and never reconnects', async () => {
      const pending = new Subject<unknown>();
      refresh.mockReturnValue(pending);
      connected();
      errCode('WS_TOKEN_EXPIRED');
      await vi.advanceTimersByTimeAsync(1);
      expect(pending.observed).toBe(true);
      service.disconnect();
      expect(pending.observed).toBe(false);
      expect(service.renewingSession()).toBe(false);
      pending.next({});
      await vi.advanceTimersByTimeAsync(60000);
      expect(activate).not.toHaveBeenCalled();
    });

    it('N2: connect() while the refresh is in flight cancels it and clears the flag', async () => {
      const pending = new Subject<unknown>();
      refresh.mockReturnValue(pending);
      connected();
      errCode('WS_TOKEN_EXPIRED');
      await vi.advanceTimersByTimeAsync(1);
      service.disconnect();
      service.connect();
      activate.mockClear();
      expect(pending.observed).toBe(false);
      expect(service.renewingSession()).toBe(false);
      expect(service.connectionState()).toBe('CONNECTING');
    });

    it('N2: disconnect() (logout) during a plain backoff wait cancels the reconnect', async () => {
      connected();
      drop();
      service.disconnect();
      await vi.advanceTimersByTimeAsync(60000);
      expect(activate).not.toHaveBeenCalled();
    });

    it('loop guard: a close right after a refresh+reconnect gives up instead of refreshing again', async () => {
      connected();
      errCode('WS_TOKEN_EXPIRED');
      drop();
      await vi.advanceTimersByTimeAsync(1);
      connected();
      await vi.advanceTimersByTimeAsync(STABLE_CONNECTION_MS - 1000);
      errCode('WS_TOKEN_EXPIRED'); // closed again within the window
      drop();
      await vi.advanceTimersByTimeAsync(120000);
      expect(refresh).toHaveBeenCalledTimes(1);
      expect(service.connectionState()).toBe('SESSION_EXPIRED');
    });

    it('a connection that stayed up long enough earns a new refresh (every ~15 min is fine)', async () => {
      connected();
      errCode('WS_TOKEN_EXPIRED');
      drop();
      await vi.advanceTimersByTimeAsync(1);
      connected();
      await vi.advanceTimersByTimeAsync(STABLE_CONNECTION_MS + 1);
      errCode('WS_TOKEN_EXPIRED');
      drop();
      await vi.advanceTimersByTimeAsync(1);
      expect(refresh).toHaveBeenCalledTimes(2);
      expect(service.isTerminal()).toBe(false);
    });

    it('a transient ERROR also keeps the banner flag off (only token renewals are silent)', () => {
      connected();
      err();
      expect(service.renewingSession()).toBe(false);
    });
  });

  describe('wake during backoff (S4)', () => {
    const wake = async (event: Event) => {
      window.dispatchEvent(event);
      await vi.advanceTimersByTimeAsync(WAKE_DEBOUNCE_MS);
    };

    it('online retries at once and resets the attempt counter', async () => {
      for (let i = 0; i < 4; i++) {
        drop();
        await vi.advanceTimersByTimeAsync(30000);
      }
      activate.mockClear();
      drop(); // would wait 8-16 s now
      await wake(new Event('online'));
      await vi.advanceTimersByTimeAsync(1);
      expect(activate).toHaveBeenCalledTimes(1);
      drop(); // backoff restarted from the bottom: 1 s, not 8-16 s
      await vi.advanceTimersByTimeAsync(1000);
      expect(activate).toHaveBeenCalledTimes(2);
    });

    it('a bare focus does not cut the wait short', async () => {
      for (let i = 0; i < 4; i++) {
        drop();
        await vi.advanceTimersByTimeAsync(30000);
      }
      activate.mockClear();
      drop();
      await wake(new Event('focus'));
      expect(activate).not.toHaveBeenCalled();
    });

    it('never retries from a terminal state', async () => {
      err('WS_FORBIDDEN');
      await wake(new Event('online'));
      await vi.advanceTimersByTimeAsync(60000);
      expect(activate).not.toHaveBeenCalled();
    });
  });

  it('connect() resumes from a terminal state and keeps registered topics', async () => {
    service.registerTopic('/topic/x');
    err('WS_FORBIDDEN');
    expect(service.isTerminal()).toBe(true);
    expect(service.isDown()).toBe(true);
    service.connect();
    expect(activate).toHaveBeenCalledTimes(1);
    expect(service.connectionState()).toBe('CONNECTING');
    expect(service.isTerminal()).toBe(false);
    current().onConnect({} as never);
    expect(subscribeSpy()).toHaveBeenCalledWith('/topic/x', expect.any(Function));
  });

  it('isDown covers DISCONNECTED, ERROR and terminal states, not CONNECTING/CONNECTED', () => {
    expect(service.isDown()).toBe(false); // CONNECTING
    client.onConnect({} as never);
    expect(service.isDown()).toBe(false);
    drop();
    expect(service.isDown()).toBe(true);
  });

  it('an AGENT session subscribes only to its own channels, never to /supervisor (AC3)', () => {
    client.onConnect({} as never);
    const topics = subscribeSpy().mock.calls.map((c) => c[0]);
    expect(topics).toEqual(['/topic/user/u-1/events', '/topic/tenant/t-1/queue']);
  });

  describe('tenant topics by role (BE-235)', () => {
    const topics = () => subscribeSpy().mock.calls.map((c) => c[0]);
    const reconnect = async () => {
      drop();
      await vi.advanceTimersByTimeAsync(30000);
      subscribeSpy().mockClear();
      client.onConnect({} as never);
    };

    it.each(['SUPERVISOR', 'ADMIN'])('%s subscribes to the queue and the agents topic', (r) => {
      role = r;
      client.onConnect({} as never);
      expect(topics()).toEqual([
        '/topic/user/u-1/events',
        '/topic/tenant/t-1/queue',
        '/topic/tenant/t-1/agents',
      ]);
    });

    it.each(['SUPER_ADMIN', null])('role %s does not subscribe to the agents topic', (r) => {
      role = r;
      client.onConnect({} as never);
      expect(topics()).toEqual(['/topic/user/u-1/events', '/topic/tenant/t-1/queue']);
    });

    it('an AGENT gets the queue topic but never agents, also after a reconnect', async () => {
      client.onConnect({} as never);
      await reconnect();
      expect(topics()).toEqual(['/topic/user/u-1/events', '/topic/tenant/t-1/queue']);
    });

    it('the role is read on every connect, not remembered from the previous one', async () => {
      role = 'SUPERVISOR';
      client.onConnect({} as never);
      role = 'AGENT';
      await reconnect();
      expect(topics()).toEqual(['/topic/user/u-1/events', '/topic/tenant/t-1/queue']);
    });

    it('a new login after disconnect() follows the new role', () => {
      role = 'SUPERVISOR';
      client.onConnect({} as never);
      service.disconnect();
      role = 'AGENT';
      service.connect();
      subscribeSpy().mockClear();
      current().onConnect({} as never);
      expect(topics()).toEqual(['/topic/user/u-1/events', '/topic/tenant/t-1/queue']);
    });
  });

  describe('onReconnect (FE-152)', () => {
    it('does not fire on the first connect, fires on every later connect after a drop', async () => {
      const cb = vi.fn();
      service.onReconnect(cb);
      client.onConnect({} as never);
      expect(cb).not.toHaveBeenCalled();
      drop();
      await vi.advanceTimersByTimeAsync(30000);
      client.onConnect({} as never);
      expect(cb).toHaveBeenCalledTimes(1);
      drop();
      await vi.advanceTimersByTimeAsync(30000);
      client.onConnect({} as never);
      expect(cb).toHaveBeenCalledTimes(2);
    });

    it('a throwing callback does not stop the next one', async () => {
      const next = vi.fn();
      service.onReconnect(() => {
        throw new Error('boom');
      });
      service.onReconnect(next);
      client.onConnect({} as never);
      drop();
      await vi.advanceTimersByTimeAsync(30000);
      client.onConnect({} as never);
      expect(next).toHaveBeenCalledTimes(1);
    });

    it('stops firing after unregister and starts over after disconnect (new session)', () => {
      const cb = vi.fn();
      const unregister = service.onReconnect(cb);
      client.onConnect({} as never);
      unregister();
      client.onConnect({} as never);
      expect(cb).not.toHaveBeenCalled();

      const again = vi.fn();
      service.onReconnect(again);
      service.disconnect();
      service.connect();
      current().onConnect({} as never); // first connect of the new session
      expect(again).not.toHaveBeenCalled();
    });
  });

  describe('resumeAfterRejection (N3)', () => {
    const forbid = () => err('WS_FORBIDDEN');
    const http = () => TestBed.inject(HttpTestingController);

    it('success: re-reads the profile, then connects', () => {
      forbid();
      activate.mockClear();
      service.resumeAfterRejection();
      expect(service.resuming()).toBe(true);
      http().expectOne('/api/users/me').flush({});
      expect(service.resuming()).toBe(false);
      expect(activate).toHaveBeenCalledTimes(1);
      expect(service.connectionState()).toBe('CONNECTING');
    });

    it('error with a live session: still connects', () => {
      forbid();
      activate.mockClear();
      service.resumeAfterRejection();
      http().expectOne('/api/users/me').flush({}, { status: 500, statusText: 'Server Error' });
      expect(service.resuming()).toBe(false);
      expect(activate).toHaveBeenCalledTimes(1);
    });

    it('error after logout (no session): does not open a socket', () => {
      forbid();
      activate.mockClear();
      service.resumeAfterRejection();
      authenticated = false;
      http().expectOne('/api/users/me').flush({}, { status: 401, statusText: 'Unauthorized' });
      expect(service.resuming()).toBe(false);
      expect(activate).not.toHaveBeenCalled();
      expect(service.connectionState()).toBe('FORBIDDEN');
    });

    it('repeated clicks while the GET is in flight send one request', () => {
      forbid();
      service.resumeAfterRejection();
      service.resumeAfterRejection();
      service.resumeAfterRejection();
      http().expectOne('/api/users/me').flush({});
    });
  });
});

describe('WebSocketService resilience (FE-155)', () => {
  let service: WebSocketService;
  let client: Client;
  let connected = false;
  let subscribe: ReturnType<typeof vi.fn>;
  const handlers = new Map<string, ((m: { body: string }) => void)[]>();
  const handles: { dest: string; unsubscribe: ReturnType<typeof vi.fn> }[] = [];
  const open = () => {
    connected = true;
    client.onConnect({} as never);
  };
  const drop = () => {
    connected = false;
    client.onWebSocketClose({} as never);
  };
  const received: { eventType: string }[] = [];
  const deliver = (dest: string, event: unknown) =>
    handlers.get(dest)?.forEach((h) => h({ body: JSON.stringify(event) }));
  const msg = (id: string) => ({
    eventType: 'CONTACT_MESSAGE_RECEIVED',
    payload: { contactId: 'c', channel: 'EMAIL', messageId: id, receivedAt: GOLDEN.receivedAt },
  });
  const status = (since: string | number | null, st = 'AVAILABLE') => ({
    eventType: 'AGENT_STATUS_CHANGED',
    payload: { agentId: 'u-1', status: st, statusSince: since },
  });

  beforeEach(() => {
    role = 'SUPERVISOR';
    vi.useFakeTimers();
    connected = false;
    handlers.clear();
    handles.length = 0;
    received.length = 0;
    vi.spyOn(Math, 'random').mockReturnValue(0);
    vi.spyOn(Client.prototype, 'activate').mockImplementation(() => undefined);
    vi.spyOn(Client.prototype, 'deactivate').mockResolvedValue(undefined);
    vi.spyOn(Client.prototype, 'publish').mockImplementation(() => undefined);
    subscribe = vi.spyOn(Client.prototype, 'subscribe').mockImplementation(((
      dest: string,
      cb: (m: { body: string }) => void,
    ) => {
      handlers.set(dest, [...(handlers.get(dest) ?? []), cb]);
      const handle = { dest, unsubscribe: vi.fn() };
      handles.push(handle);
      return handle;
    }) as never);
    vi.spyOn(Client.prototype, 'connected', 'get').mockImplementation(() => connected);
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        {
          provide: AuthService,
          useValue: {
            getAccessToken: () => 't',
            currentUserId: () => 'u-1',
            currentTenantId: () => 't-1',
            currentRole: () => role,
            refresh: () => of({}),
          },
        },
      ],
    });
    service = TestBed.inject(WebSocketService);
    service.events$.subscribe((e) => received.push(e));
    service.connect();
    client = (service as unknown as { client: Client }).client;
  });

  afterEach(() => {
    service.disconnect();
    vi.restoreAllMocks();
    vi.useRealTimers();
  });

  describe('heartbeat', () => {
    it('enables the incoming heartbeat with a tolerance margin', () => {
      expect(HEARTBEAT_INCOMING_MS).toBeGreaterThan(0);
      expect(client.heartbeatIncoming).toBe(HEARTBEAT_INCOMING_MS);
      expect(client.heartbeatOutgoing).toBe(HEARTBEAT_OUTGOING_MS);
      expect(client.heartbeatToleranceMultiplier).toBe(HEARTBEAT_TOLERANCE_MULTIPLIER);
    });
  });

  describe('subscriptions exactly once', () => {
    it('many reconnects subscribe each destination once per connect, never twice', async () => {
      service.registerTopic('/topic/extra');
      for (let i = 0; i < 4; i++) {
        open();
        drop();
        await vi.advanceTimersByTimeAsync(30000);
      }
      const per = (dest: string) => subscribe.mock.calls.filter((c) => c[0] === dest).length;
      expect(per('/topic/user/u-1/events')).toBe(4);
      expect(per('/topic/tenant/t-1/queue')).toBe(4);
      expect(per('/topic/tenant/t-1/agents')).toBe(4);
      expect(per('/topic/extra')).toBe(4);
    });

    it('registerTopic on a live link subscribes once, however often it is called', () => {
      open();
      service.registerTopic('/topic/x');
      service.registerTopic('/topic/x');
      expect(subscribe.mock.calls.filter((c) => c[0] === '/topic/x')).toHaveLength(1);
    });

    it('a second onConnect of the same session does not leave two live handlers', () => {
      open();
      open();
      const live = handlers.get('/topic/user/u-1/events') ?? [];
      // two subscribe() calls happened, but the first handle was cancelled; deliver via the last
      live.at(-1)?.({ body: JSON.stringify(msg('m-live')) });
      expect(received.filter((e) => e.eventType === 'CONTACT_MESSAGE_RECEIVED')).toHaveLength(1);
    });
  });

  describe('unregisterTopic and subscription order (FE-155 review)', () => {
    it('unregisterTopic cancels the live subscription and it is not restored after a reconnect', async () => {
      service.registerTopic('/topic/extra');
      open();
      const extra = handles.find((h) => h.dest === '/topic/extra');
      expect(extra).toBeDefined();
      service.unregisterTopic('/topic/extra');
      expect(extra?.unsubscribe).toHaveBeenCalledTimes(1);
      drop();
      await vi.advanceTimersByTimeAsync(30000);
      open();
      expect(subscribe.mock.calls.filter((c) => c[0] === '/topic/extra')).toHaveLength(1);
      // registering it again works (the map entry is gone)
      service.registerTopic('/topic/extra');
      expect(subscribe.mock.calls.filter((c) => c[0] === '/topic/extra')).toHaveLength(2);
    });

    it('unregisterTopic cannot cancel the core user/tenant subscriptions', () => {
      vi.spyOn(console, 'warn').mockImplementation(() => undefined);
      open();
      service.unregisterTopic('/topic/user/u-1/events');
      service.unregisterTopic('/topic/tenant/t-1/agents');
      service.unregisterTopic('/topic/tenant/t-1/queue');
      handles
        .filter((h) => h.dest.startsWith('/topic/user') || h.dest.startsWith('/topic/tenant'))
        .forEach((h) => expect(h.unsubscribe).not.toHaveBeenCalled());
    });

    it('a new session never unsubscribes handles of the previous one (ids restart at sub-0)', async () => {
      open();
      const first = [...handles];
      drop();
      await vi.advanceTimersByTimeAsync(30000);
      open();
      first.forEach((h) => expect(h.unsubscribe).not.toHaveBeenCalled());
    });

    it('a second onConnect of the same session cancels the old handles BEFORE subscribing again', () => {
      open();
      const first = [...handles];
      open();
      const lastUnsub = Math.max(...first.map((h) => h.unsubscribe.mock.invocationCallOrder[0]));
      const firstNewSubscribe = Math.min(...subscribe.mock.invocationCallOrder.slice(first.length));
      expect(lastUnsub).toBeLessThan(firstNewSubscribe);
    });
  });

  describe('event dedupe', () => {
    beforeEach(open);

    it('the same CONTACT_MESSAGE_RECEIVED twice produces one event, a new messageId passes', () => {
      deliver('/topic/user/u-1/events', msg('m-1'));
      deliver('/topic/user/u-1/events', msg('m-1'));
      deliver('/topic/tenant/t-1/agents', msg('m-1'));
      deliver('/topic/user/u-1/events', msg('m-2'));
      expect(received).toHaveLength(2);
    });

    it('QUEUE_UPDATE from the queue topic is delivered once, also after a second onConnect', () => {
      open();
      const live = handlers.get('/topic/tenant/t-1/queue') ?? [];
      const cancelled = handles.filter((h) => h.dest === '/topic/tenant/t-1/queue').slice(0, -1);
      live.at(-1)?.({
        body: JSON.stringify({ eventType: 'QUEUE_UPDATE', payload: { items: [] } }),
      });
      expect(received.filter((e) => e.eventType === 'QUEUE_UPDATE')).toHaveLength(1);
      cancelled.forEach((h) => expect(h.unsubscribe).toHaveBeenCalled());
    });

    it('a SUPERVISOR gets one event when its unicast and the supervisor topic both deliver it', () => {
      service.registerTopic('/topic/tenant/t-1/supervisor');
      const own = status('2026-01-01T10:00:00Z');
      deliver('/topic/user/u-1/events', own);
      deliver('/topic/tenant/t-1/supervisor', own);
      expect(received).toHaveLength(1);
    });

    it('the same AGENT_STATUS_CHANGED twice is one event; a different statusSince or status passes', () => {
      deliver('/topic/user/u-1/events', status('2026-01-01T10:00:00Z'));
      deliver('/topic/user/u-1/events', status('2026-01-01T10:00:00Z'));
      deliver('/topic/user/u-1/events', status('2026-01-01T10:05:00Z'));
      deliver('/topic/user/u-1/events', status('2026-01-01T10:05:00Z', 'BREAK'));
      expect(received).toHaveLength(3);
    });

    it('AGENT_STATUS_CHANGED with statusSince as epoch seconds is deduped (FE-187)', () => {
      deliver('/topic/user/u-1/events', status(GOLDEN.statusSinceAfterContact));
      deliver('/topic/user/u-1/events', status(GOLDEN.statusSinceAfterContact));
      deliver('/topic/tenant/t-1/agents', status(GOLDEN.statusSinceAfterContact));
      deliver('/topic/user/u-1/events', status(GOLDEN.statusSinceAfterContact + 1));
      expect(received).toHaveLength(2);
    });

    it('the same moment as a number and as ISO is ONE event and one key (FE-187)', () => {
      deliver('/topic/user/u-1/events', status(GOLDEN.statusSinceAfterContact));
      deliver('/topic/user/u-1/events', status('2026-11-04T10:15:30.500Z'));
      deliver('/topic/user/u-1/events', status('2026-11-04T10:15:30.500123Z'));
      expect(received).toHaveLength(1);
      expect(wsEventDedupeKey(status(GOLDEN.statusSinceAfterContact) as never)).toBe(
        wsEventDedupeKey(status('2026-11-04T10:15:30.500Z') as never),
      );
      expect(wsEventDedupeKey(status(GOLDEN.statusSinceAfterContact) as never)).toBe(
        'asc:u-1:AVAILABLE:1793787330500:',
      );
    });

    it('the 9-decimal golden statusSince of the reason event matches its ISO twin (FE-187)', () => {
      deliver('/topic/user/u-1/events', status(GOLDEN.statusSinceReason, 'OFFLINE'));
      deliver('/topic/user/u-1/events', status('2026-11-04T10:15:30.123456Z', 'OFFLINE'));
      expect(received).toHaveLength(1);
    });

    it('garbage or empty statusSince has no key (FE-187)', () => {
      expect(wsEventDedupeKey(status('garbage') as never)).toBeNull();
      expect(wsEventDedupeKey(status('') as never)).toBeNull();
      expect(wsEventDedupeKey(status(NaN) as never)).toBeNull();
      expect(wsEventDedupeKey(status('1793787330') as never)).toBeNull();
    });

    it('AGENT_STATUS_CHANGED with another reason is a different event', () => {
      const withReason = {
        eventType: 'AGENT_STATUS_CHANGED',
        payload: {
          agentId: 'u-1',
          status: 'OFFLINE',
          statusSince: '2026-01-01T10:00:00Z',
          reason: 'PRESENCE_TIMEOUT',
        },
      };
      deliver('/topic/user/u-1/events', status('2026-01-01T10:00:00Z', 'OFFLINE'));
      deliver('/topic/user/u-1/events', withReason);
      deliver('/topic/user/u-1/events', withReason);
      expect(received).toHaveLength(2);
    });

    it('events without a key are never dropped', () => {
      deliver('/topic/user/u-1/events', status(null));
      deliver('/topic/user/u-1/events', status(null));
      deliver('/topic/user/u-1/events', { eventType: 'QUEUE_UPDATE', payload: { items: [] } });
      deliver('/topic/user/u-1/events', { eventType: 'QUEUE_UPDATE', payload: { items: [] } });
      expect(received).toHaveLength(4);
    });

    it('survives a reconnect: a replayed event is still dropped', async () => {
      deliver('/topic/user/u-1/events', msg('m-1'));
      drop();
      await vi.advanceTimersByTimeAsync(30000);
      open();
      deliver('/topic/user/u-1/events', msg('m-1'));
      expect(received).toHaveLength(1);
    });

    it('dedupe keys', () => {
      expect(wsEventDedupeKey(msg('a') as never)).toBe('cmr:a');
      expect(wsEventDedupeKey({ eventType: 'PONG', payload: null } as never)).toBeNull();
      expect(wsEventDedupeKey(msg('') as never)).toBeNull();
    });
  });

  describe('EventDeduper is bounded', () => {
    it('evicts the oldest key past the cap and forgets keys after the window', () => {
      const d = new EventDeduper();
      for (let i = 0; i < DEDUPE_MAX_ENTRIES + 10; i++) d.isDuplicate(`k${i}`, 1000);
      expect(d.isDuplicate('k0', 1000)).toBe(false); // evicted, seen again
      expect(d.isDuplicate(`k${DEDUPE_MAX_ENTRIES + 9}`, 1000)).toBe(true);
      expect(d.isDuplicate('fresh', 0)).toBe(false);
      expect(d.isDuplicate('fresh', DEDUPE_WINDOW_MS - 1)).toBe(true);
      expect(d.isDuplicate('fresh', DEDUPE_WINDOW_MS + 1)).toBe(false);
    });
  });

  describe('debounced displayState', () => {
    it('a short drop never shows; a drop longer than the delay does; recovery is immediate', async () => {
      open();
      expect(service.displayState()).toBe('CONNECTED');
      drop();
      expect(service.connectionState()).toBe('DISCONNECTED');
      expect(service.displayState()).toBe('CONNECTED');
      await vi.advanceTimersByTimeAsync(600); // reconnect attempt starts, still within the delay
      open();
      await vi.advanceTimersByTimeAsync(RECONNECT_NOTICE_DELAY_MS * 2);
      expect(service.displayState()).toBe('CONNECTED');

      drop();
      await vi.advanceTimersByTimeAsync(RECONNECT_NOTICE_DELAY_MS - 1);
      expect(service.displayState()).toBe('CONNECTED');
      await vi.advanceTimersByTimeAsync(1);
      expect(service.displayState()).toBe('DISCONNECTED');
      open();
      expect(service.displayState()).toBe('CONNECTED');
    });

    it('terminal states are not delayed', () => {
      open();
      client.onStompError({ headers: { code: 'WS_FORBIDDEN' } } as never);
      expect(service.displayState()).toBe('FORBIDDEN');
    });

    it('disconnect() resets at once and leaves no pending timer', async () => {
      open();
      drop();
      service.disconnect();
      expect(service.displayState()).toBe('DISCONNECTED');
      await vi.advanceTimersByTimeAsync(RECONNECT_NOTICE_DELAY_MS * 2);
      expect(service.displayState()).toBe('DISCONNECTED');
    });
  });
});

describe('WebSocketService dead-link detection (FE-155)', () => {
  beforeEach(() => {
    vi.useFakeTimers();
    vi.spyOn(Math, 'random').mockReturnValue(0);
    vi.spyOn(console, 'error').mockImplementation(() => undefined);
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        {
          provide: AuthService,
          useValue: {
            getAccessToken: () => 't',
            currentUserId: () => 'u-1',
            currentTenantId: () => 't-1',
            currentRole: () => role,
          },
        },
      ],
    });
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
    vi.useRealTimers();
  });

  /** Real Client over fake sockets; the factory is set before the first activate(). */
  const boot = async () => {
    const sockets: FakeSocket[] = [];
    const svc = TestBed.inject(WebSocketService);
    const original = Client.prototype.activate;
    vi.spyOn(Client.prototype, 'activate').mockImplementation(function (this: Client) {
      this.webSocketFactory = () => {
        const ws = new FakeSocket();
        sockets.push(ws);
        return ws as never;
      };
      return original.call(this);
    });
    svc.connect();
    await vi.advanceTimersByTimeAsync(0);
    return { svc, sockets };
  };
  const pings = (ws: FakeSocket) => ws.sent.filter((f) => f === '\n').length;

  it('contract with BE-274: CONNECT offers heart-beat:30000,10000 and PINGs every 30 s (Interval fallback without Worker)', async () => {
    vi.stubGlobal('Worker', undefined); // no Worker: stompjs falls back to setInterval
    const { svc, sockets } = await boot();
    expect(sockets[0].sent[0]).toContain('heart-beat:30000,10000');
    sockets[0].serverSends('CONNECTED\nversion:1.2\nheart-beat:10000,30000\n\n\0');
    await vi.advanceTimersByTimeAsync(29000);
    expect(pings(sockets[0])).toBe(0);
    await vi.advanceTimersByTimeAsync(2000);
    expect(pings(sockets[0])).toBe(1);
    svc.disconnect();
  });

  it('with Worker available the outgoing heartbeat runs in the Worker, not in setInterval', async () => {
    const workers: FakeWorker[] = [];
    class FakeWorker {
      onmessage: ((m: { data: number }) => void) | null = null;
      constructor() {
        workers.push(this);
      }
      terminate(): void {
        // nothing to stop in the double
      }
    }
    vi.stubGlobal('Worker', FakeWorker);
    const urlApi = URL as unknown as { createObjectURL?: unknown };
    const hadCreate = urlApi.createObjectURL;
    urlApi.createObjectURL = () => 'blob:fake';
    try {
      const { svc, sockets } = await boot();
      sockets[0].serverSends('CONNECTED\nversion:1.2\nheart-beat:10000,30000\n\n\0');
      expect(workers).toHaveLength(1);
      // The timer path is idle: a full interval later no ping went out without the Worker's tick.
      await vi.advanceTimersByTimeAsync(31000);
      expect(pings(sockets[0])).toBe(0);
      workers[0].onmessage?.({ data: 30000 });
      expect(pings(sockets[0])).toBe(1);
      svc.disconnect();
    } finally {
      urlApi.createObjectURL = hadCreate;
    }
  });

  it('a server without heartbeats (0,0) is never closed for silence', async () => {
    const { svc, sockets } = await boot();
    sockets[0].serverSends('CONNECTED\nversion:1.2\nheart-beat:0,0\n\n\0');
    await vi.advanceTimersByTimeAsync(10 * 60 * 1000);
    expect(sockets[0].closed).toBe(false);
    expect(svc.connectionState()).toBe('CONNECTED');
    expect(pings(sockets[0])).toBe(0);
    svc.disconnect();
  });

  it('server silence closes the socket (stompjs ponger) and the normal backoff reconnect follows', async () => {
    const sockets: FakeSocket[] = [];
    const svc = TestBed.inject(WebSocketService);
    // Real Client, fake sockets: the factory is set before the first activate().
    const original = Client.prototype.activate;
    vi.spyOn(Client.prototype, 'activate').mockImplementation(function (this: Client) {
      this.webSocketFactory = () => {
        const ws = new FakeSocket();
        sockets.push(ws);
        return ws as never;
      };
      return original.call(this);
    });
    svc.connect();
    await vi.advanceTimersByTimeAsync(0);
    expect(sockets).toHaveLength(1);
    sockets[0].serverSends('CONNECTED\nversion:1.2\nheart-beat:10000,30000\n\n\0');
    expect(svc.connectionState()).toBe('CONNECTED');
    // Server frames keep arriving: the link is alive.
    await vi.advanceTimersByTimeAsync(20000);
    sockets[0].serverSends('\n');
    await vi.advanceTimersByTimeAsync(20000);
    expect(svc.connectionState()).toBe('CONNECTED');
    // Last server frame at t = 20 s; the check at t = 60 s sees more than 3 x 10 s of silence.
    await vi.advanceTimersByTimeAsync(20000);
    expect(sockets[0].closed).toBe(true);
    expect(svc.connectionState()).toBe('DISCONNECTED');
    // One backoff wait (0.5 s with random = 0), then exactly one new socket.
    await vi.advanceTimersByTimeAsync(600);
    expect(sockets).toHaveLength(2);
    svc.disconnect();
  });
});

/** Minimal WebSocket double for a real stompjs handler. */
class FakeSocket {
  readyState = 1;
  binaryType = 'arraybuffer';
  closed = false;
  onopen: (() => void) | null = null;
  onmessage: ((e: { data: string }) => void) | null = null;
  onclose: ((e: object) => void) | null = null;
  onerror: ((e: object) => void) | null = null;
  constructor() {
    queueMicrotask(() => this.onopen?.());
  }
  sent: string[] = [];
  send(data: string): void {
    this.sent.push(data);
  }
  close(): void {
    this.closed = true;
    this.readyState = 3;
    this.onclose?.({ target: this });
  }
  serverSends(data: string): void {
    this.onmessage?.({ data });
  }
}
