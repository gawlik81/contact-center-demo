import { act, fireEvent, screen, within } from '@testing-library/react-native';
import NetInfo from '@react-native-community/netinfo';
import { renderRouter } from 'expo-router/testing-library';
import { AccessibilityInfo, AppState } from 'react-native';

import { REFRESH_TOKEN_KEY } from '@/services/auth';
import { INSTALLATION_ID_KEY } from '@/services/mobile-device';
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
const DEVICE_ID = '0b6f6c2e-4f1e-4b8e-9d0a-0000000000aa';
const DEVICE_PUT = `PUT /api/agent/me/mobile-devices/${DEVICE_ID}`;
const VOICE_TOKEN = 'POST /api/telephony/voice-token/mobile';
const ENDPOINT = '/api/agent/me/voice-endpoint';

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
  // Read once per test file (the id is cached): the same for every test.
  secureStoreValues().set(INSTALLATION_ID_KEY, DEVICE_ID);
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
    // The agent chooses Available, Break or Offline; BUSY and AFTER_CONTACT belong to the system.
    expect(
      within(screen.getByTestId('status-picker'))
        .getAllByRole('radio')
        .map((radio) => radio.props.accessibilityLabel),
    ).toEqual(['Dostępny', 'Przerwa', 'Offline']);
    expect(screen.getByRole('radio', { name: 'Przerwa' })).toBeChecked();
    expect(screen.getByRole('radio', { name: 'Dostępny' })).not.toBeChecked();
    expect(screen.queryByTestId('status-system-note')).toBeNull();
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

  it('a failed change keeps the status and says so', async () => {
    server
      .on('GET /api/users/me', ok(ME))
      .once('PATCH /api/users/me/status', problem(500, { title: 'Internal Server Error' }));
    await openStatus();
    await screen.findByTestId('current-status');

    await fireEvent.press(screen.getByRole('radio', { name: 'Offline' }));
    await settle();

    expect(await screen.findByTestId('status-change-failed')).toHaveTextContent(
      'Nie udało się zmienić statusu. Spróbuj ponownie.',
    );
    expect(within(currentStatus()).getByText('Przerwa')).toBeOnTheScreen();
    expect(screen.getByRole('radio', { name: 'Przerwa' })).toBeChecked();
  });

  it('a change the server refuses says so in plain words', async () => {
    server
      .on('GET /api/users/me', ok(ME))
      .once('PATCH /api/users/me/status', problem(422, { title: 'Unprocessable Entity' }));
    await openStatus();
    await screen.findByTestId('current-status');

    await fireEvent.press(screen.getByRole('radio', { name: 'Dostępny' }));
    await settle();

    expect(await screen.findByTestId('status-change-failed')).toHaveTextContent(
      'Serwer nie przyjął tej zmiany statusu. Spróbuj ponownie za chwilę.',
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

    const announce = jest.spyOn(AccessibilityInfo, 'announceForAccessibility');

    await act(async () => live.last.message(statusEvent('BUSY', '2026-12-24T09:40:00Z')));

    // BUSY comes from the system (a call): shown, not offered; the three choices stay.
    expect(within(currentStatus()).getByText('Zajęty')).toBeOnTheScreen();
    expect(screen.queryByRole('radio', { name: 'Zajęty' })).toBeNull();
    for (const name of ['Dostępny', 'Przerwa', 'Offline']) {
      expect(screen.getByRole('radio', { name })).not.toBeChecked();
      expect(screen.getByRole('radio', { name })).toBeEnabled();
    }
    expect(screen.getByTestId('status-system-note')).toHaveTextContent(
      'Status Zajęty ustawia system (rozmowa lub wynik kontaktu). Możesz przejść na jeden z powyższych.',
    );
    // A change from elsewhere is told to TalkBack too.
    expect(announce).toHaveBeenCalledWith('Status zmieniony na: Zajęty');
  });

  it('from AFTER_CONTACT the agent can go on break', async () => {
    server
      .on('GET /api/users/me', ok({ ...ME, status: 'AFTER_CONTACT' }))
      .once(
        'PATCH /api/users/me/status',
        ok({ ...ME, status: 'BREAK', statusSince: '2026-12-24T09:45:00Z' }),
      );
    await openStatus();
    expect(
      within(await screen.findByTestId('current-status')).getByText('Po kontakcie'),
    ).toBeTruthy();

    await fireEvent.press(screen.getByRole('radio', { name: 'Przerwa' }));
    await settle();

    expect(within(currentStatus()).getByText('Przerwa')).toBeOnTheScreen();
    expect(screen.queryByTestId('status-system-note')).toBeNull();
  });

  it('shows "no network" calmly and reconnects as soon as the network is back', async () => {
    const netListeners: ((state: { isConnected: boolean | null }) => void)[] = [];
    // The NetInfo mock (jest.setup) is a jest.fn already: drive it, then put its default back.
    const addEventListener = NetInfo.addEventListener as jest.Mock;
    addEventListener.mockImplementation((listener) => {
      netListeners.push(listener as (state: { isConnected: boolean | null }) => void);
      return () => undefined;
    });
    const setNetwork = (isConnected: boolean) =>
      act(async () => netListeners.forEach((listener) => listener({ isConnected })));
    server.on('GET /api/users/me', ok(ME));
    try {
      await openStatus();
      await goLive();
      const reads = server.calls('GET /api/users/me').length;

      await setNetwork(false);
      await act(async () => live.last.drop());
      expect(
        within(screen.getByTestId('connection-line')).getByText(
          'Brak sieci. Połączę się, gdy wróci.',
        ),
      ).toBeTruthy();
      const sockets = live.sockets.length;
      await act(() => jest.advanceTimersByTimeAsync(60_000));
      expect(live.sockets).toHaveLength(sockets);

      await setNetwork(true);
      await settle();
      expect(live.sockets).toHaveLength(sockets + 1);
      await goLive();

      expect(server.calls('GET /api/users/me').length).toBeGreaterThan(reads);
      expect(
        within(screen.getByTestId('connection-line')).getByText('Połączono na żywo'),
      ).toBeTruthy();
    } finally {
      addEventListener.mockImplementation(() => jest.fn());
    }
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
    // The preset's AppState.addEventListener is itself a jest.fn: spyOn returns that same mock and
    // mockRestore would strip its implementation for every later test, so put it back instead.
    const original = AppState.addEventListener;
    const originalImplementation = jest.isMockFunction(original)
      ? original.getMockImplementation()
      : undefined;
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
      if (originalImplementation) addListener.mockImplementation(originalImplementation);
      else addListener.mockRestore();
    }
  });
});

describe('Calls card (MOB-010)', () => {
  const endpoint = (value: 'WEB' | 'MOBILE') =>
    ok({ endpoint: value, changedAt: null, mobileDeviceAvailable: true });

  beforeEach(() => {
    server
      .on('GET /api/users/me', ok(ME))
      .on(DEVICE_PUT, ok({}))
      .on(
        VOICE_TOKEN,
        ok({
          token: 'voice-token',
          identity: 'a',
          ttlSeconds: 3600,
          expiresAt: '2027-01-01T00:00:00Z',
        }),
      );
  });

  it('calls in the browser: says so, and "take calls on this device" moves them here', async () => {
    server.on(`GET ${ENDPOINT}`, endpoint('WEB')).once(`PUT ${ENDPOINT}`, endpoint('MOBILE'));
    await openStatus();

    const card = await screen.findByTestId('voice-channel');
    expect(within(card).getByRole('header', { name: 'Rozmowy' })).toBeOnTheScreen();
    expect(
      within(card).getByText('Rozmowy trafiają teraz do aplikacji w przeglądarce.'),
    ).toBeOnTheScreen();

    await fireEvent.press(within(card).getByRole('button', { name: 'Odbieraj na tym urządzeniu' }));
    await settle();

    expect(server.json(server.calls(`PUT ${ENDPOINT}`)[0]!)).toEqual({ endpoint: 'MOBILE' });
    expect(within(card).getByText('Rozmowy trafiają na ten telefon.')).toBeOnTheScreen();
    expect(within(card).getByRole('button', { name: 'Odbieraj w przeglądarce' })).toBeOnTheScreen();
  });

  it('push not set up in the organization: an instruction and a retry, no loop', async () => {
    server
      .on(`GET ${ENDPOINT}`, endpoint('WEB'))
      .once(VOICE_TOKEN, problem(409, { code: 'PUSH_NOT_CONFIGURED' }));
    await openStatus();

    const notice = await screen.findByTestId('voice-problem');
    expect(notice).toHaveTextContent(/nie skonfigurowano powiadomień o połączeniach/);
    expect(server.calls(VOICE_TOKEN)).toHaveLength(1);

    await fireEvent.press(screen.getByTestId('voice-retry'));
    await settle();
    expect(server.calls(VOICE_TOKEN)).toHaveLength(2);
    expect(
      await screen.findByText('Rozmowy trafiają teraz do aplikacji w przeglądarce.'),
    ).toBeOnTheScreen();
  });

  it('a call in progress keeps the channel and says why', async () => {
    server
      .on(`GET ${ENDPOINT}`, endpoint('MOBILE'))
      .once(`PUT ${ENDPOINT}`, problem(409, { code: 'CALL_IN_PROGRESS' }));
    await openStatus();

    await fireEvent.press(await screen.findByRole('button', { name: 'Odbieraj w przeglądarce' }));
    await settle();

    expect(screen.getByTestId('voice-switch-error')).toHaveTextContent(
      'Trwa rozmowa. Miejsce odbierania rozmów zmienisz po jej zakończeniu.',
    );
    expect(screen.getByText('Rozmowy trafiają na ten telefon.')).toBeOnTheScreen();
  });
});
