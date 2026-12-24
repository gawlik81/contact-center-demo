import { act, fireEvent, screen, waitFor } from '@testing-library/react-native';
import { renderRouter } from 'expo-router/testing-library';

import i18n from '@/shared/i18n';

import { jsonResponse, problemResponse } from '../support/fetch-mock';

// The real route files under src/app.
const APP_DIR = 'src/app';

const fetchMock = jest.fn<Promise<Response>, [RequestInfo | URL, RequestInit?]>();

beforeEach(async () => {
  fetchMock.mockReset();
  globalThis.fetch = fetchMock as unknown as typeof fetch;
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

describe('app smoke', () => {
  it('starts on the home screen and reports a reachable server', async () => {
    fetchMock.mockResolvedValueOnce(
      jsonResponse(200, { android: { minVersion: '0.0.0', recommendedVersion: '0.0.0' } }),
    );

    await renderRouter(APP_DIR, { initialUrl: '/' });

    expect(await screen.findByText('Serwer odpowiada.')).toBeOnTheScreen();
    expect(screen.getByText('http://localhost:8080')).toBeOnTheScreen();
    expect(screen.getByText('DEV')).toBeOnTheScreen();
    // Header title (native header, rendered only as a host prop): the plain product name, not the
    // web platform name (S24 test 2026-12-24).
    expect(headerTitles()).toEqual(['KMN Agent']);
    expect(String(fetchMock.mock.calls[0]?.[0])).toBe(
      'http://localhost:8080/api/public/mobile/config',
    );
  });

  it('explains an unreachable server and checks again on demand', async () => {
    fetchMock
      .mockRejectedValueOnce(new TypeError('Network request failed'))
      .mockResolvedValueOnce(
        jsonResponse(200, { android: { minVersion: '0.0.0', recommendedVersion: '0.0.0' } }),
      );

    await renderRouter(APP_DIR, { initialUrl: '/' });

    expect(
      await screen.findByText('Brak połączenia z serwerem. Sprawdź sieć i spróbuj ponownie.'),
    ).toBeOnTheScreen();
    expect(screen.getByText(/adb reverse tcp:8080 tcp:80”/)).toBeOnTheScreen();

    await fireEvent.press(screen.getByRole('button', { name: 'Sprawdź ponownie' }));

    expect(await screen.findByText('Serwer odpowiada.')).toBeOnTheScreen();
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it('treats a 4xx of the public endpoint as a wrong server address', async () => {
    fetchMock.mockResolvedValueOnce(problemResponse(404, { title: 'Not Found' }));

    await renderRouter(APP_DIR, { initialUrl: '/' });

    expect(
      await screen.findByText(
        'Serwer odpowiedział nieoczekiwanie (kod 404). Sprawdź adres serwera.',
      ),
    ).toBeOnTheScreen();
  });

  it('switches the language of the visible texts', async () => {
    fetchMock.mockResolvedValueOnce(
      jsonResponse(200, { android: { minVersion: '0.0.0', recommendedVersion: '0.0.0' } }),
    );
    await renderRouter(APP_DIR, { initialUrl: '/' });
    await screen.findByText('Serwer odpowiada.');

    await fireEvent.press(screen.getByRole('radio', { name: 'Deutsch' }));

    await waitFor(() => expect(screen.getByText('Der Server antwortet.')).toBeOnTheScreen());
    expect(screen.getByRole('radio', { name: 'Deutsch' })).toBeChecked();
  });

  it('shows the not-found screen for an unknown route', async () => {
    await renderRouter(APP_DIR, { initialUrl: '/does-not-exist' });

    expect(await screen.findByText('Nie ma takiego ekranu.')).toBeOnTheScreen();
  });
});
