import { act, fireEvent, screen, waitFor, within } from '@testing-library/react-native';
import { router } from 'expo-router';
import { Dimensions, StyleSheet, type ViewStyle } from 'react-native';
import { renderRouter } from 'expo-router/testing-library';

import { REFRESH_TOKEN_KEY } from '@/services/auth';

import { resetAppSession } from '../support/app-session';
import { WARM_UP_TIMEOUT_MS, warmUpScreenModules } from '../support/warm-up';
import i18n from '@/shared/i18n';
import { LANGUAGE_KEY } from '@/shared/i18n/language-store';

import { FakeServer, PROBLEMS, networkDown, ok, problem } from '../support/fake-server';
import { secureStoreValues } from '../support/secure-store';
import { TABS, findSignedInHome, openTab, tabButton } from '../support/tabs';
import { ME } from '../support/live';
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
function nativeHeaderTitles(): unknown[] {
  const titles: unknown[] = [];
  const visit = (node: unknown) => {
    if (Array.isArray(node)) return node.forEach(visit);
    if (typeof node !== 'object' || node === null) return;
    const host = node as JsonNode;
    if (host.type === 'RNSScreenStackHeaderConfig' && host.props.hidden !== true) {
      titles.push(host.props.title);
    }
    host.children?.forEach(visit);
  };
  visit(screen.toJSON());
  return titles;
}

/** Style of the bottom tab bar: the view around the `tablist` that holds the tab buttons. */
function tabBarStyle(): ViewStyle {
  let node = tabButton('status').parent;
  while (node && node.props.role !== 'tablist') node = node.parent;
  return StyleSheet.flatten(node?.parent?.props.style) as ViewStyle;
}

/** A stored session that the server accepts at start (cold start of a signed-in agent). */
function storedSession() {
  secureStoreValues().set(REFRESH_TOKEN_KEY, 'stored-refresh');
  server
    .on('POST /api/auth/refresh', ok({ accessToken: accessToken(), refreshToken: refreshToken() }))
    .on('GET /api/users/me', ok(ME));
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

  it('a stored session opens the Status tab, the first of three bottom tabs', async () => {
    storedSession();

    await renderRouter(APP_DIR, { initialUrl: '/' });
    await findSignedInHome();

    for (const { name, label } of TABS) {
      expect(tabButton(name)).toHaveAccessibleName(label);
      expect(within(tabButton(name)).getByText(label)).toBeOnTheScreen();
    }
    expect(tabButton('status')).toBeSelected();
    expect(tabButton('customers')).not.toBeSelected();
    expect(tabButton('account')).not.toBeSelected();
    // The tab header names the screen; the root stack header stays hidden (one header only).
    expect(screen.getByRole('heading', { name: 'Status' })).toBeOnTheScreen();
    expect(nativeHeaderTitles()).toEqual([]);
    // The status is read on sign-in (MOB-007).
    expect(await screen.findByTestId('current-status')).toBeOnTheScreen();
    // The bar grows with the label (Material 3: 80 dp at font scale 1, label scale capped at 1.5),
    // so a large system font does not clip the labels.
    const fontScale = Math.min(Dimensions.get('window').fontScale, 1.5);
    expect(tabBarStyle().height).toBe(12 + 32 + 4 + Math.ceil(16 * fontScale) + 16);
    // Tabs are lazy: the account screen (profile, server check) loads when it is opened.
    expect(server.calls('GET /api/public/mobile/config')).toHaveLength(0);
  });

  it('the Account tab shows the account and a reachable server', async () => {
    storedSession();
    server.on('GET /api/public/mobile/config', ok(CONFIG));

    await renderRouter(APP_DIR, { initialUrl: '/' });
    await findSignedInHome();
    await openTab('account');

    expect(await screen.findByText('Serwer odpowiada.')).toBeOnTheScreen();
    expect(await screen.findByText('Anna Nowak')).toBeOnTheScreen();
    expect(screen.getByText('anna.agent@example.com')).toBeOnTheScreen();
    expect(screen.getByText('Żółta Łódź sp. z o.o.')).toBeOnTheScreen();
    expect(screen.getByText('http://localhost:8080')).toBeOnTheScreen();
    expect(tabButton('account')).toBeSelected();
    expect(screen.getByRole('heading', { name: 'Konto' })).toBeOnTheScreen();
  });

  it('the Customers tab has its own stack header', async () => {
    storedSession();

    await renderRouter(APP_DIR, { initialUrl: '/' });
    await findSignedInHome();
    await openTab('customers');

    expect(await screen.findByTestId('customers-placeholder')).toBeOnTheScreen();
    expect(tabButton('customers')).toBeSelected();
    expect(nativeHeaderTitles()).toEqual(['Klienci']);
  });

  it('a link opens its tab when signed in', async () => {
    storedSession();

    await renderRouter(APP_DIR, { initialUrl: '/' });
    await findSignedInHome();
    await act(() => router.navigate('/customers'));

    expect(await screen.findByTestId('customers-placeholder')).toBeOnTheScreen();
    expect(tabButton('customers')).toBeSelected();
  });

  it('a cold start on a tab link waits for the session, then opens the Status tab', async () => {
    // The session guard replaces the link while the stored session is restored (as before tabs).
    storedSession();

    await renderRouter(APP_DIR, { initialUrl: '/account' });

    await findSignedInHome();
    expect(tabButton('status')).toBeSelected();
  });

  it('a deep link into the tabs shows the sign-in screen when signed out', async () => {
    await renderRouter(APP_DIR, { initialUrl: '/account' });

    expect(await screen.findByTestId('sign-in-email')).toBeOnTheScreen();
    expect(screen.queryByTestId('tab-status')).toBeNull();
    expect(server.requests).toHaveLength(0);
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
      .on('GET /api/users/me', ok(ME))
      .on('GET /api/public/mobile/config', ok(CONFIG));

    await renderRouter(APP_DIR, { initialUrl: '/' });

    expect(await screen.findByText('Brak połączenia z serwerem')).toBeOnTheScreen();
    expect(
      screen.getByText('Sesja jest zachowana. Połączymy się ponownie automatycznie.'),
    ).toBeOnTheScreen();
    expect(secureStoreValues().get(REFRESH_TOKEN_KEY)).toBe('stored-refresh');

    await fireEvent.press(screen.getByTestId('session-retry'));

    await findSignedInHome();
    await openTab('account');
    expect(await screen.findByText('Serwer odpowiada.')).toBeOnTheScreen();
  });

  it('explains an unreachable server on the Account tab and checks again on demand', async () => {
    storedSession();
    server
      .once('GET /api/public/mobile/config', networkDown())
      .on('GET /api/public/mobile/config', ok(CONFIG));

    await renderRouter(APP_DIR, { initialUrl: '/' });
    await findSignedInHome();
    await openTab('account');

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
    await findSignedInHome();
    await openTab('account');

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

  it('the not-found screen leads a signed-in agent back to the Status tab', async () => {
    storedSession();

    await renderRouter(APP_DIR, { initialUrl: '/does-not-exist' });
    await fireEvent.press(await screen.findByRole('button', { name: 'Wróć do ekranu głównego' }));

    await findSignedInHome();
    expect(tabButton('status')).toBeSelected();
  });
});
