import { act, fireEvent, screen, within } from '@testing-library/react-native';
import { router } from 'expo-router';
import { renderRouter } from 'expo-router/testing-library';
import type { ReactElement } from 'react';

import { customerMemory } from '@/features/customers/customer-memory';
import { REFRESH_TOKEN_KEY } from '@/services/auth';
import { sessionCleanup } from '@/services/auth/session';
import { parseCustomer } from '@/services/customers';
import i18n from '@/shared/i18n';

import { resetAppSession } from '../support/app-session';
import {
  CUSTOMER_ID,
  OTHER_CUSTOMER_ID,
  contactBody,
  customerBody,
  deferred,
  historyBody,
  queryOf,
  searchBody,
} from '../support/customers';
import { FakeServer, networkDown, noContent, ok, problem } from '../support/fake-server';
import { secureStoreValues } from '../support/secure-store';
import { findSignedInHome, openTab } from '../support/tabs';
import { accessToken, refreshToken } from '../support/tokens';
import { WARM_UP_TIMEOUT_MS, warmUpScreenModules } from '../support/warm-up';

jest.mock('@/services/auth/session', () =>
  // eslint-disable-next-line @typescript-eslint/no-require-imports -- jest.mock factories cannot import.
  require('../support/app-session').sessionModuleWithFreshSessions(),
);

const APP_DIR = 'src/app';
const SEARCH = 'GET /api/customers';
const CARD = `GET /api/customers/${CUSTOMER_ID}`;
const HISTORY = `GET /api/contacts/customer/${CUSTOMER_ID}`;
const CONFIG = { android: { minVersion: '0.0.0', recommendedVersion: '0.0.0' } };

let server: FakeServer;

beforeAll(warmUpScreenModules, WARM_UP_TIMEOUT_MS);

beforeEach(async () => {
  server = new FakeServer();
  globalThis.fetch = server.fetch;
  secureStoreValues().clear();
  customerMemory.clear();
  resetAppSession();
  await act(() => i18n.changeLanguage('pl'));
  secureStoreValues().set(REFRESH_TOKEN_KEY, 'stored-refresh');
  server
    .on('POST /api/auth/refresh', ok({ accessToken: accessToken(), refreshToken: refreshToken() }))
    .on('GET /api/users/me', ok({ firstName: 'Anna', lastName: 'Nowak' }))
    .on('GET /api/public/mobile/config', ok(CONFIG))
    .on('POST /api/auth/logout', noContent());
});

/** Signed in (stored session), on the Customers tab. */
async function openCustomers() {
  await renderRouter(APP_DIR, { initialUrl: '/' });
  await findSignedInHome();
  await openTab('customers');
  await screen.findByTestId('customer-search-idle');
}

async function search(phrase: string) {
  await fireEvent.changeText(screen.getByTestId('customer-search'), phrase);
}

/** 20 contacts of one page (the default page size). */
const page = (count: number) => Array.from({ length: count }, () => contactBody());

/** The `RefreshControl` of the card list, pulled. */
async function pullToRefresh() {
  const control = screen.getByTestId('customer-card').props.refreshControl as ReactElement<{
    onRefresh: () => void;
  }>;
  await act(async () => control.props.onRefresh());
}

describe('customer search', () => {
  it('asks for two characters, then lists the latest phrase only', async () => {
    server.on(SEARCH, ok(searchBody([customerBody()])));
    await openCustomers();

    expect(screen.getByText('Wpisz co najmniej 2 znaki.')).toBeOnTheScreen();
    expect(
      screen.getByText(
        'Numer telefonu wpisz w całości, z kodem kraju, np. +48 000 000 000. Adres e-mail także w całości.',
      ),
    ).toBeOnTheScreen();
    await search('K');
    expect(screen.getByTestId('customer-search-idle')).toBeOnTheScreen();

    await search('Kowal');
    expect(screen.getByTestId('customer-search-loading')).toBeOnTheScreen();
    const row = await screen.findByTestId(`customer-row-${CUSTOMER_ID}`);

    expect(within(row).getByText('Jan Kowalski')).toBeOnTheScreen();
    expect(within(row).getByText('+48000000000 · jan.kowalski@example.test')).toBeOnTheScreen();
    expect(row).toHaveAccessibleName(/^Jan Kowalski, \+48000000000/);
    expect(server.calls(SEARCH).map((r) => queryOf(r.url).q)).toEqual(['Kowal']);
    // One more than shown, to tell "exactly 20" from "more than 20".
    expect(queryOf(server.calls(SEARCH)[0]!.url).size).toBe('21');
    expect(screen.getByTestId('customer-results-count')).toHaveTextContent('Znaleziono 1 klienta.');
  });

  it('keeps the results on screen while a refined phrase loads', async () => {
    const refined = deferred<Response>();
    server.once(SEARCH, ok(searchBody([customerBody()]))).once(SEARCH, () => refined.promise);
    await openCustomers();
    await search('Kowal');
    await screen.findByTestId(`customer-row-${CUSTOMER_ID}`);

    await search('Kowals');
    await act(() => jest.advanceTimersByTimeAsync(400)); // renderRouter uses fake timers

    expect(server.calls(SEARCH)).toHaveLength(2);
    expect(screen.queryByTestId('customer-search-loading')).toBeNull();
    expect(screen.getByTestId(`customer-row-${CUSTOMER_ID}`)).toBeOnTheScreen();
    expect(screen.getByTestId('customer-search-refining')).toBeOnTheScreen();
    expect(screen.getByTestId('customer-search-status')).toHaveTextContent('Szukam…');

    await act(async () => refined.resolve(ok(searchBody([]))()));

    expect(await screen.findByTestId('customer-search-empty')).toBeOnTheScreen();
    expect(screen.queryByTestId('customer-search-refining')).toBeNull();
  });

  it('names a customer without a name by what is known, else "unnamed"', async () => {
    server.on(
      SEARCH,
      ok(
        searchBody([
          customerBody({ firstName: undefined, lastName: undefined, externalId: undefined }),
          customerBody({
            customerId: OTHER_CUSTOMER_ID,
            firstName: undefined,
            lastName: undefined,
            externalId: undefined,
            phone: [],
            email: [],
            lastContactAt: undefined,
          }),
        ]),
      ),
    );
    await openCustomers();
    await search('+48 000 000 000');

    const first = await screen.findByTestId(`customer-row-${CUSTOMER_ID}`);
    expect(within(first).getByText('+48000000000')).toBeOnTheScreen();
    const second = screen.getByTestId(`customer-row-${OTHER_CUSTOMER_ID}`);
    expect(within(second).getByText('Klient bez nazwy')).toBeOnTheScreen();
    expect(within(second).getByText('Brak kontaktów')).toBeOnTheScreen();
    // The phone number goes out without separators (exact match on the server).
    expect(queryOf(server.calls(SEARCH)[0]!.url).q).toBe('+48000000000');
  });

  it('says when more customers match than are shown', async () => {
    const many = Array.from({ length: 21 }, (_, i) =>
      customerBody({ customerId: `0c0c0c0c-0000-4000-8000-${String(100 + i).padStart(12, '0')}` }),
    );
    server.on(SEARCH, ok(searchBody(many)));
    await openCustomers();
    await search('Jan');

    expect(await screen.findByTestId('customer-results-limited')).toHaveTextContent(
      'Pokazano pierwszych 20 wyników. Doprecyzuj wyszukiwanie, aby zobaczyć inne.',
    );
    expect(screen.getByTestId('customer-results').props.data).toHaveLength(20);
  });

  it('shows "no results" with the phrase', async () => {
    server.on(SEARCH, ok(searchBody([])));
    await openCustomers();
    await search('Zzyzx');

    const empty = await screen.findByTestId('customer-search-empty');
    expect(within(empty).getByText('Brak wyników')).toBeOnTheScreen();
    expect(screen.getByText(/Nie znaleziono klienta dla „Zzyzx”/)).toBeOnTheScreen();
    // Spoken by the live region under the field as well.
    expect(screen.getByTestId('customer-search-status')).toHaveTextContent('Brak wyników');
  });

  it('shows the failure and retries', async () => {
    server.once(SEARCH, networkDown()).on(SEARCH, ok(searchBody([customerBody()])));
    await openCustomers();
    await search('Kowal');

    expect(await screen.findByTestId('customer-search-error')).toBeOnTheScreen();
    expect(
      screen.getByText('Brak połączenia z serwerem. Sprawdź sieć i spróbuj ponownie.'),
    ).toBeOnTheScreen();
    await fireEvent.press(screen.getByTestId('customer-search-retry'));

    expect(await screen.findByTestId(`customer-row-${CUSTOMER_ID}`)).toBeOnTheScreen();
  });
});

describe('customer card', () => {
  it('opens from the search with the row data, then the card and its history; Back keeps the search', async () => {
    const card = deferred<Response>();
    server
      .on(SEARCH, ok(searchBody([customerBody()])))
      .on(CARD, () => card.promise)
      .on(
        HISTORY,
        ok(
          historyBody(
            [contactBody({ notes: 'Prosi o kontakt po 16.', agentName: 'Ewa Agent' })],
            0,
            20,
            1,
          ),
        ),
      );
    await openCustomers();
    await search('Kowal');
    await fireEvent.press(await screen.findByTestId(`customer-row-${CUSTOMER_ID}`));

    // The row from the search stands in while the card loads.
    expect(await screen.findByTestId('customer-details')).toBeOnTheScreen();
    expect(screen.getByRole('header', { name: 'Jan Kowalski' })).toBeOnTheScreen();
    expect(screen.getByTestId('customer-history-loading')).toBeOnTheScreen();

    await act(async () =>
      card.resolve(
        ok(customerBody({ externalId: 'EXT-0001', email: ['a@example.test', 'b@example.test'] }))(),
      ),
    );
    expect(await screen.findByText('Prosi o kontakt po 16.')).toBeOnTheScreen();
    expect(screen.getByText('EXT-0001')).toBeOnTheScreen();
    expect(screen.getByText('b@example.test')).toBeOnTheScreen();
    expect(screen.getByText('Agent: Ewa Agent')).toBeOnTheScreen();
    expect(screen.getByText('Zakończony')).toBeOnTheScreen();
    expect(screen.getByText('Telefon · Przychodzący · 5 min 0 s')).toBeOnTheScreen();
    expect(screen.getByText('RESOLVED')).toBeOnTheScreen();
    expect(screen.getByTestId('customer-history-end')).toBeOnTheScreen();

    await act(() => router.back());

    expect(await screen.findByTestId(`customer-row-${CUSTOMER_ID}`)).toBeOnTheScreen();
    expect(screen.getByTestId('customer-search')).toHaveDisplayValue('Kowal');
    expect(server.calls(SEARCH)).toHaveLength(1);
  });

  it('loads older contacts at the end of the list; a failed page keeps the list and retries', async () => {
    const first = page(20);
    const older = contactBody({ dispositionLabel: 'Sprzedaż' });
    server
      .on(CARD, ok(customerBody()))
      .once(HISTORY, ok(historyBody(first, 0, 20, 21)))
      .once(HISTORY, problem(503))
      .once(HISTORY, ok(historyBody([older], 1, 20, 21)));
    await openCustomers();
    await act(() => router.push(`/customers/${CUSTOMER_ID}`));
    expect(await screen.findByTestId(`contact-${first[0]!.contactId as string}`)).toBeOnTheScreen();

    await act(async () => {
      fireEvent(screen.getByTestId('customer-card'), 'onEndReached');
    });
    expect(await screen.findByTestId('customer-history-more-error')).toBeOnTheScreen();
    // Scrolling on does not hammer the server while the page failed.
    await act(async () => {
      fireEvent(screen.getByTestId('customer-card'), 'onEndReached');
    });
    expect(server.calls(HISTORY)).toHaveLength(2);
    expect(screen.getByTestId(`contact-${first[0]!.contactId as string}`)).toBeOnTheScreen();

    await fireEvent.press(screen.getByTestId('customer-history-more-retry'));

    expect(await screen.findByTestId('customer-history-end')).toBeOnTheScreen();
    // The list holds both pages (the 21st row is outside the rendered window of the FlatList).
    const data = screen.getByTestId('customer-card').props.data as { contactId: string }[];
    expect(data.map((item) => item.contactId)).toEqual(
      [...first, older].map((item) => item.contactId),
    );
    expect(data[20]).toMatchObject({ dispositionLabel: 'Sprzedaż' });
    expect(server.calls(HISTORY).map((r) => queryOf(r.url).page)).toEqual(['0', '1', '1']);
  });

  it('pull to refresh loads the card and the history again from the first page', async () => {
    const old = contactBody();
    const fresh = contactBody({ dispositionLabel: 'Nowa sprawa' });
    server
      .once(CARD, ok(customerBody()))
      .on(CARD, ok(customerBody({ lastName: 'Kowalska' })))
      .once(HISTORY, ok(historyBody([old], 0, 20, 1)))
      .on(HISTORY, ok(historyBody([fresh, old], 0, 20, 2)));
    await openCustomers();
    await act(() => router.push(`/customers/${CUSTOMER_ID}`));
    expect(await screen.findByRole('header', { name: 'Jan Kowalski' })).toBeOnTheScreen();

    await pullToRefresh();

    expect(await screen.findByRole('header', { name: 'Jan Kowalska' })).toBeOnTheScreen();
    expect(await screen.findByText('Nowa sprawa')).toBeOnTheScreen();
    expect(server.calls(CARD)).toHaveLength(2);
    expect(server.calls(HISTORY).map((r) => queryOf(r.url).page)).toEqual(['0', '0']);
  });

  it('a failed refresh keeps the card and says so', async () => {
    server
      .once(CARD, ok(customerBody()))
      .on(CARD, networkDown())
      .on(HISTORY, ok(historyBody([contactBody()], 0, 20, 1)));
    await openCustomers();
    await act(() => router.push(`/customers/${CUSTOMER_ID}`));
    await screen.findByRole('header', { name: 'Jan Kowalski' });

    await pullToRefresh();

    expect(await screen.findByTestId('customer-refresh-error')).toBeOnTheScreen();
    expect(screen.getByRole('header', { name: 'Jan Kowalski' })).toBeOnTheScreen();
  });

  it('a customer the agent cannot see has its own state and a way back', async () => {
    server.on(CARD, problem(404)).on(HISTORY, ok(historyBody([], 0, 20, 0)));
    await openCustomers();
    await act(() => router.push(`/customers/${CUSTOMER_ID}`));

    expect(await screen.findByTestId('customer-not-found')).toBeOnTheScreen();
    expect(screen.getByText('Nie znaleziono klienta')).toBeOnTheScreen();
    // Opened without a search row: the history waits for the card and is never asked for.
    expect(server.calls(HISTORY)).toHaveLength(0);
    await fireEvent.press(screen.getByTestId('customer-back'));

    expect(await screen.findByTestId('customer-search-idle')).toBeOnTheScreen();
  });

  it('an empty history says so', async () => {
    server.on(CARD, ok(customerBody())).on(HISTORY, ok(historyBody([], 0, 20, 0)));
    await openCustomers();
    await act(() => router.push(`/customers/${CUSTOMER_ID}`));

    expect(await screen.findByTestId('customer-history-empty')).toBeOnTheScreen();
    expect(screen.getByText('Brak kontaktów z tym klientem.')).toBeOnTheScreen();
  });
});

describe('customer data and the session (R36-05)', () => {
  it('the app start registers the customer memory on the session cleanup', async () => {
    await openCustomers();
    customerMemory.rememberPreviews(
      [parseCustomer(customerBody())!],
      customerMemory.getGeneration(),
    );
    expect(customerMemory.preview(CUSTOMER_ID)).not.toBeNull();

    await sessionCleanup.run();

    expect(customerMemory.preview(CUSTOMER_ID)).toBeNull();
  });

  it('signing out on the Account tab clears the customer screens; the next agent sees none of it', async () => {
    server
      .on(SEARCH, ok(searchBody([customerBody()])))
      .on(CARD, ok(customerBody()))
      .on(HISTORY, ok(historyBody([contactBody()], 0, 20, 1)));
    await openCustomers();
    await search('Kowal');
    await fireEvent.press(await screen.findByTestId(`customer-row-${CUSTOMER_ID}`));
    await screen.findByTestId('customer-history-end');

    await openTab('account');
    await fireEvent.press(await screen.findByTestId('sign-out'));
    expect(await screen.findByTestId('sign-in-email')).toBeOnTheScreen();
    expect(customerMemory.preview(CUSTOMER_ID)).toBeNull();

    // Another agent signs in on the same phone.
    server
      .once(
        'POST /api/public/tenants-by-email',
        ok({ tenants: [{ id: '11111111-2222-4333-8444-555555555555', name: 'Druga Firma' }] }),
      )
      .once(
        'POST /api/auth/login',
        ok({
          accessToken: accessToken({ email: 'piotr.agent@example.test' }),
          refreshToken: refreshToken(),
        }),
      );
    await fireEvent.changeText(
      await screen.findByTestId('sign-in-email-input'),
      'piotr.agent@example.test',
    );
    await fireEvent.press(screen.getByTestId('sign-in-email-next'));
    await fireEvent.changeText(await screen.findByTestId('sign-in-password-input'), 'Secret123');
    await fireEvent.press(screen.getByTestId('sign-in-submit'));
    await findSignedInHome();
    await openTab('customers');

    expect(await screen.findByTestId('customer-search-idle')).toBeOnTheScreen();
    expect(screen.getByTestId('customer-search')).toHaveDisplayValue('');
    expect(screen.queryByText(/Kowalski/)).toBeNull();
    expect(screen.queryByTestId('customer-details')).toBeNull();
    expect([...secureStoreValues().values()].join(' ')).not.toMatch(/Kowal/);
  });
});
