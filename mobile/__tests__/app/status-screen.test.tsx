import { act, fireEvent, screen, within } from '@testing-library/react-native';
import { renderRouter } from 'expo-router/testing-library';
import { AccessibilityInfo, AppState } from 'react-native';

import { REFRESH_TOKEN_KEY } from '@/services/auth';
import i18n from '@/shared/i18n';

import { resetAppSession } from '../support/app-session';
import { FakeServer, networkDown, ok, problem } from '../support/fake-server';
import type { FakeStompServer } from '../support/fake-stomp';
import { ME, TOKEN_USER_ID, installFakeWebSocket } from '../support/live';
import { secureStoreValues } from '../support/secure-store';
import { findSignedInHome } from '../support/tabs';
import { accessToken, refreshToken } from '../support/tokens';
import { WARM_UP_TIMEOUT_MS, warmUpScreenModules } from '../support/warm-up';

jest.mock('@/services/auth/session', () =>
  // eslint-disable-next-line @typescript-eslint/no-require-imports -- jest.mock factories cannot import.
  require('../support/app-session').sessionModuleWithFreshSessions(),
);

const APP_DIR = 'src/app';

let server: FakeServer;
let live: FakeStompServer;
let restoreWebSocket: () => void;
let token: string;

beforeAll(warmUpScreenModules, WARM_UP_TIMEOUT_MS);

beforeEach(async () => {
  server = new FakeServer();
  globalThis.fetch = server.fetch;
  ({ server: live, restore: restoreWebSocket } = installFakeWebSocket());
  secureStoreValues().clear();
  resetAppSession();
  await act(() => i18n.changeLanguage('pl'));
  token = accessToken();
  secureStoreValues().set(REFRESH_TOKEN_KEY, 'stored-refresh');
  server.on('POST /api/auth/refresh', ok({ accessToken: token, refreshToken: refreshToken() }));
});

afterEach(() => {
  restoreWebSocket();
});

/** Lets the token, the stompjs activation and the answers of the fake servers settle. */
const settle = () => act(() => jest.advanceTimersByTimeAsync(0));

async function openStatus(): Promise<void> {
  await renderRouter(APP_DIR, { initialUrl: '/' });
  await findSignedInHome();
  await settle();
}

/** The server accepts the live connection. */
async function goLive(): Promise<void> {
  await act(async () => {
    live.last.connect();
  });
  await settle();
}

const statusEvent = (status: string, statusSince: string, extra: Record<string, unknown> = {}) => ({
  eventType: 'AGENT_STATUS_CHANGED',
  tenantId: '11111111-2222-4333-8444-555555555555',
  payload: { agentId: TOKEN_USER_ID, status, statusSince, ...extra },
  timestamp: statusSince,
});

const currentStatus = () => screen.getByTestId('current-status');

describe('Status screen', () => {
  it('shows the current status, the choices and the live connection', async () => {
    server.on('GET /api/users/me', ok(ME));

    await openStatus();

    expect(await screen.findByTestId('current-status')).toHaveAccessibleName(
      /^Twój status: Przerwa, od /,
    );
    expect(within(currentStatus()).getByText('Przerwa')).toBeOnTheScreen();
    expect(within(screen.getByTestId('status-picker')).getAllByRole('radio')).toHaveLength(5);
    expect(screen.getByRole('radio', { name: 'Przerwa' })).toBeChecked();
    expect(screen.getByRole('radio', { name: 'Dostępny' })).not.toBeChecked();
    expect(screen.getByRole('radio', { name: 'Offline' })).toBeOnTheScreen();
    expect(within(screen.getByTestId('connection-line')).getByText('Łączę na żywo')).toBeTruthy();

    await goLive();

    expect(
      within(screen.getByTestId('connection-line')).getByText('Połączono na żywo'),
    ).toBeTruthy();
    // The live link uses the full access token of the session and the agent's own topic.
    expect(live.last.frames('CONNECT')[0]?.headers.Authorization).toBe(`Bearer ${token}`);
    expect(live.last.frames('SUBSCRIBE')[0]?.headers.destination).toBe(
      `/topic/user/${TOKEN_USER_ID}/events`,
    );
  });

  it('shows the loading state until the status is read', async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => (release = resolve));
    server.on('GET /api/users/me', async () => {
      await gate;
      return ok(ME)();
    });

    await openStatus();

    expect(screen.getByTestId('status-loading')).toBeOnTheScreen();
    expect(screen.getByText('Wczytuję status')).toBeOnTheScreen();
    expect(screen.queryByTestId('status-picker')).toBeNull();

    await act(async () => release());
    expect(await screen.findByTestId('current-status')).toBeOnTheScreen();
  });

  it('changes the status after the server accepted it and announces it', async () => {
    const announce = jest.spyOn(AccessibilityInfo, 'announceForAccessibility');
    server
      .on('GET /api/users/me', ok(ME))
      .once(
        'PATCH /api/users/me/status',
        ok({ ...ME, status: 'AVAILABLE', statusSince: '2026-12-24T09:30:00Z' }),
      );
    await openStatus();
    await screen.findByTestId('current-status');

    await fireEvent.press(screen.getByRole('radio', { name: 'Dostępny' }));
    await settle();

    expect(server.json(server.calls('PATCH /api/users/me/status')[0]!)).toEqual({
      status: 'AVAILABLE',
    });
    expect(within(currentStatus()).getByText('Dostępny')).toBeOnTheScreen();
    expect(screen.getByRole('radio', { name: 'Dostępny' })).toBeChecked();
    expect(announce).toHaveBeenCalledWith('Status zmieniony na: Dostępny');
  });

  it('a refused change keeps the status and says so', async () => {
    server
      .on('GET /api/users/me', ok(ME))
      .once('PATCH /api/users/me/status', problem(500, { title: 'Internal Server Error' }));
    await openStatus();
    await screen.findByTestId('current-status');

    await fireEvent.press(screen.getByRole('radio', { name: 'Zajęty' }));
    await settle();

    expect(await screen.findByTestId('status-change-failed')).toHaveTextContent(
      'Nie udało się zmienić statusu. Spróbuj ponownie.',
    );
    expect(within(currentStatus()).getByText('Przerwa')).toBeOnTheScreen();
    expect(screen.getByRole('radio', { name: 'Przerwa' })).toBeChecked();
  });

  it('a failed first read offers a retry', async () => {
    server.once('GET /api/users/me', networkDown()).on('GET /api/users/me', ok(ME));

    await openStatus();

    expect(await screen.findByTestId('status-load-failed')).toBeOnTheScreen();
    expect(screen.queryByTestId('status-picker')).toBeNull();

    await fireEvent.press(screen.getByTestId('status-reload'));
    await settle();

    expect(within(currentStatus()).getByText('Przerwa')).toBeOnTheScreen();
  });

  it('applies a status change that arrives live (web app, supervisor)', async () => {
    server.on('GET /api/users/me', ok(ME));
    await openStatus();
    await goLive();

    await act(async () => live.last.message(statusEvent('BUSY', '2026-12-24T09:40:00Z')));

    expect(within(currentStatus()).getByText('Zajęty')).toBeOnTheScreen();
    expect(screen.getByRole('radio', { name: 'Zajęty' })).toBeChecked();
  });

  it('explains an automatic OFFLINE and sets AVAILABLE on request', async () => {
    server
      .on('GET /api/users/me', ok({ ...ME, status: 'AVAILABLE' }))
      .once('PATCH /api/users/me/status', ok({ ...ME, status: 'AVAILABLE' }));
    await openStatus();
    await goLive();

    await act(async () =>
      live.last.message(
        statusEvent('OFFLINE', '2026-12-24T09:50:00Z', { reason: 'PRESENCE_TIMEOUT' }),
      ),
    );

    expect(screen.getByTestId('auto-offline')).toHaveTextContent(
      /Zmieniono Twój status na Offline/,
    );
    await fireEvent.press(screen.getByTestId('auto-offline-resume'));
    await settle();

    expect(server.json(server.calls('PATCH /api/users/me/status')[0]!)).toEqual({
      status: 'AVAILABLE',
    });
    expect(screen.queryByTestId('auto-offline')).toBeNull();
    expect(within(currentStatus()).getByText('Dostępny')).toBeOnTheScreen();
  });

  it('a refused live connection asks for a retry, which connects again', async () => {
    server.on('GET /api/users/me', ok(ME));
    await openStatus();
    await goLive();

    await act(async () => live.last.error('WS_FORBIDDEN'));

    expect(
      within(screen.getByTestId('connection-line')).getByText(/Serwer odrzucił połączenie/),
    ).toBeTruthy();
    const sockets = live.sockets.length;
    await fireEvent.press(screen.getByTestId('connection-retry'));
    await settle();

    expect(live.sockets).toHaveLength(sockets + 1);
  });

  it('reads the status again after a reconnect', async () => {
    server.on('GET /api/users/me', ok(ME));
    await openStatus();
    await goLive();
    const reads = server.calls('GET /api/users/me').length;

    await act(async () => live.last.drop());
    await act(() => jest.advanceTimersByTimeAsync(1_500));
    expect(within(screen.getByTestId('connection-line')).getByText(/Łączę ponownie/)).toBeTruthy();
    await goLive();

    expect(server.calls('GET /api/users/me')).toHaveLength(reads + 1);
    expect(
      within(screen.getByTestId('connection-line')).getByText('Połączono na żywo'),
    ).toBeTruthy();
  });

  it('closes the live link in the background and reconnects and re-reads in the foreground', async () => {
    const listeners: ((state: string) => void)[] = [];
    const addListener = jest
      .spyOn(AppState, 'addEventListener')
      .mockImplementation((_type, listener) => {
        listeners.push(listener as (state: string) => void);
        return { remove: () => undefined } as ReturnType<typeof AppState.addEventListener>;
      });
    server.on('GET /api/users/me', ok(ME));
    try {
      await openStatus();
      await goLive();
      const first = live.last;
      const reads = server.calls('GET /api/users/me').length;

      await act(async () => listeners.forEach((listener) => listener('background')));
      expect(first.closedByClient).toBe(true);

      await act(async () => listeners.forEach((listener) => listener('active')));
      await settle();
      expect(live.sockets.length).toBeGreaterThan(1);
      await goLive();

      expect(server.calls('GET /api/users/me').length).toBeGreaterThanOrEqual(reads + 1);
      expect(
        within(screen.getByTestId('connection-line')).getByText('Połączono na żywo'),
      ).toBeTruthy();
    } finally {
      addListener.mockRestore();
    }
  });
});
