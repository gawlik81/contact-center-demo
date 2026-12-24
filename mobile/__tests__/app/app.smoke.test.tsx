import { act, fireEvent, screen, waitFor } from '@testing-library/react-native';
import { renderRouter } from 'expo-router/testing-library';

import { REFRESH_TOKEN_KEY } from '@/services/auth';

import { resetAppSession } from '../support/app-session';
import { WARM_UP_TIMEOUT_MS, warmUpScreenModules } from '../support/warm-up';
import i18n from '@/shared/i18n';
import { LANGUAGE_KEY } from '@/shared/i18n/language-store';

import { FakeServer, PROBLEMS, networkDown, ok, problem } from '../support/fake-server';
import { secureStoreValues } from '../support/secure-store';
import { accessToken, refreshToken } from '../support/tokens';

// The real route files under src/app.
jest.mock('@/services/auth/session', () =>
  // eslint-disable-next-line @typescript-eslint/no-require-imports -- jest.mock factories cannot import.
  require('../support/app-session').sessionModuleWithFreshSessions(),
);

const APP_DIR = 'src/app';
const CONFIG = { android: { minVersion: '0.0.0', recommendedVersion: '0.0.0' } };

let server: FakeServer;

beforeAll(warmUpScreenModules, WARM_UP_TIMEOUT_MS);

beforeEach(async () => {
  server = new FakeServer();
  globalThis.fetch = server.fetch;
  secureStoreValues().clear();
  // A fresh session per test, as after an app start (the root layout restores it on mount).
  resetAppSession();
  await act(() => i18n.changeLanguage('pl'));
});

type JsonNode = { type: string; props: Record<string, unknown>; children: JsonNode[] | null };

/** Titles of the native stack headers on screen (react-native-screens host props). */
function headerTitles(): unknown[] {
  const titles: unknown[] = [];
  const visit = (node: unknown) => {
    if (Array.isArray(node)) return node.forEach(visit);
    if (typeof node !== 'object' || node === null) return;
    const host = node as JsonNode;
    if (host.type === 'RNSScreenStackHeaderConfig') titles.push(host.props.title);
    host.children?.forEach(visit);
  };
  visit(screen.toJSON());
  return titles;
}

/** A stored session that the server accepts at start (cold start of a signed-in agent). */
function storedSession() {
  secureStoreValues().set(REFRESH_TOKEN_KEY, 'stored-refresh');
  server
    .on('POST /api/auth/refresh', ok({ accessToken: accessToken(), refreshToken: refreshToken() }))
    .on('GET /api/users/me', ok({ firstName: 'Anna', lastName: 'Nowak' }));
}

describe('app smoke', () => {
  it('starts on the e-mail step when nothing is stored, without calling the server', async () => {
    await renderRouter(APP_DIR, { initialUrl: '/' });

    expect(await screen.findByTestId('sign-in-email')).toBeOnTheScreen();
    expect(screen.getByText('Zaloguj się')).toBeOnTheScreen();
    expect(screen.getByText('DEV')).toBeOnTheScreen();
    // The brand mark is drawn, but only the name next to it is announced (no double "KMN Agent").
    expect(screen.getByTestId('brand-logo', { includeHiddenElements: true })).toBeOnTheScreen();
    expect(screen.queryByRole('image')).toBeNull();
    expect(screen.getByText('KMN Agent')).toBeOnTheScreen();
    expect(screen.queryByTestId('signed-out-notice')).toBeNull();
    expect(screen.getByRole('radio', { name: 'Polski' })).toBeChecked();
    expect(server.requests).toHaveLength(0);
  });

  it('a stored session opens the home screen: account and a reachable server', async () => {
    storedSession();
    server.on('GET /api/public/mobile/config', ok(CONFIG));

    await renderRouter(APP_DIR, { initialUrl: '/' });

    expect(await screen.findByText('Serwer odpowiada.')).toBeOnTheScreen();
    expect(await screen.findByText('Anna Nowak')).toBeOnTheScreen();
    expect(screen.getByText('anna.agent@example.com')).toBeOnTheScreen();
    expect(screen.getByText('Żółta Łódź sp. z o.o.')).toBeOnTheScreen();
    expect(screen.getByText('http://localhost:8080')).toBeOnTheScreen();
    // Header title (native header, a host prop only): the plain product name (S24 2026-12-24).
    expect(headerTitles()).toEqual(['KMN Agent']);
  });

  it('a refused stored session (key change, revoked) shows "session expired" on the sign-in screen', async () => {
    secureStoreValues().set(REFRESH_TOKEN_KEY, 'stored-refresh');
    server.on('POST /api/auth/refresh', problem(401, PROBLEMS.invalidToken));

    await renderRouter(APP_DIR, { initialUrl: '/' });

    expect(await screen.findByText('Sesja wygasła. Zaloguj się ponownie.')).toBeOnTheScreen();
    expect(secureStoreValues().has(REFRESH_TOKEN_KEY)).toBe(false);
  });

  it('server unreachable at start: the session is kept and can be retried now', async () => {
    secureStoreValues().set(REFRESH_TOKEN_KEY, 'stored-refresh');
    server
      .once('POST /api/auth/refresh', networkDown())
      .on(
        'POST /api/auth/refresh',
        ok({ accessToken: accessToken(), refreshToken: refreshToken() }),
      )
      .on('GET /api/users/me', ok({ firstName: 'Anna', lastName: 'Nowak' }))
      .on('GET /api/public/mobile/config', ok(CONFIG));

    await renderRouter(APP_DIR, { initialUrl: '/' });

    expect(await screen.findByText('Brak połączenia z serwerem')).toBeOnTheScreen();
    expect(
      screen.getByText('Sesja jest zachowana. Połączymy się ponownie automatycznie.'),
    ).toBeOnTheScreen();
    expect(secureStoreValues().get(REFRESH_TOKEN_KEY)).toBe('stored-refresh');

    await fireEvent.press(screen.getByTestId('session-retry'));

    expect(await screen.findByText('Serwer odpowiada.')).toBeOnTheScreen();
  });

  it('explains an unreachable server on the home screen and checks again on demand', async () => {
    storedSession();
    server
      .once('GET /api/public/mobile/config', networkDown())
      .on('GET /api/public/mobile/config', ok(CONFIG));

    await renderRouter(APP_DIR, { initialUrl: '/' });

    expect(
      await screen.findByText('Brak połączenia z serwerem. Sprawdź sieć i spróbuj ponownie.'),
    ).toBeOnTheScreen();
    expect(screen.getByText(/adb reverse tcp:8080 tcp:80”/)).toBeOnTheScreen();

    await fireEvent.press(screen.getByRole('button', { name: 'Sprawdź ponownie' }));

    expect(await screen.findByText('Serwer odpowiada.')).toBeOnTheScreen();
  });

  it('treats a 4xx of the public endpoint as a wrong server address', async () => {
    storedSession();
    server.on('GET /api/public/mobile/config', problem(404, { title: 'Not Found' }));

    await renderRouter(APP_DIR, { initialUrl: '/' });

    expect(
      await screen.findByText(
        'Serwer odpowiedział nieoczekiwanie (kod 404). Sprawdź adres serwera.',
      ),
    ).toBeOnTheScreen();
  });

  it('switches the language of the visible texts and remembers it', async () => {
    await renderRouter(APP_DIR, { initialUrl: '/' });
    await screen.findByTestId('sign-in-email');

    await fireEvent.press(screen.getByRole('radio', { name: 'Deutsch' }));

    await waitFor(() => expect(screen.getByText('Anmelden')).toBeOnTheScreen());
    expect(screen.getByRole('radio', { name: 'Deutsch' })).toBeChecked();
    expect(secureStoreValues().get(LANGUAGE_KEY)).toBe('de');
  });

  it('shows the not-found screen for an unknown route', async () => {
    await renderRouter(APP_DIR, { initialUrl: '/does-not-exist' });

    expect(await screen.findByText('Nie ma takiego ekranu.')).toBeOnTheScreen();
  });
});
