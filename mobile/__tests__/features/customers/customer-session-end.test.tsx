import { act, renderHook } from '@testing-library/react-native';

import { customerMemory } from '@/features/customers/customer-memory';
import { useCustomerCard } from '@/features/customers/use-customer-card';
import { useCustomerHistory } from '@/features/customers/use-customer-history';
import { SEARCH_DEBOUNCE_MS, useCustomerSearch } from '@/features/customers/use-customer-search';
import { sessionCleanup } from '@/services/auth/session';

import { FakeServer, PROBLEMS, ok, problem } from '../../support/fake-server';
import { secureStoreValues } from '../../support/secure-store';
import {
  CUSTOMER_ID,
  contactBody,
  customerBody,
  deferred,
  historyBody,
  searchBody,
  signedInCustomerSession,
} from '../../support/customers';

const SEARCH = 'GET /api/customers';
const CARD = `GET /api/customers/${CUSTOMER_ID}`;
const HISTORY = `GET /api/contacts/customer/${CUSTOMER_ID}`;

/** Search, card and history of one signed-in agent, all mounted at once. */
async function screens(routes: (server: FakeServer) => void) {
  const s = await signedInCustomerSession();
  routes(s.server);
  const hook = await renderHook(() => ({
    search: useCustomerSearch(s.client, { memory: s.memory, debounceMs: 0 }),
    card: useCustomerCard(s.client, CUSTOMER_ID, { memory: s.memory }),
    history: useCustomerHistory(s.client, CUSTOMER_ID, { memory: s.memory }),
  }));
  return { ...s, ...hook };
}

function standardRoutes(server: FakeServer) {
  server
    .on(SEARCH, ok(searchBody([customerBody()])))
    .on(CARD, ok(customerBody()))
    .on(HISTORY, ok(historyBody([contactBody()], 0, 20, 1)));
}

async function loadEverything(s: Awaited<ReturnType<typeof screens>>) {
  await act(async () => s.result.current.search.setInput('Kowal'));
  await act(() => new Promise((resolve) => setTimeout(resolve, SEARCH_DEBOUNCE_MS / 10)));
  expect(s.result.current.search.result.status).toBe('results');
  expect(s.result.current.card.state.status).toBe('ready');
  expect(s.result.current.history.items).toHaveLength(1);
}

function expectNoCustomerData(s: Awaited<ReturnType<typeof screens>>) {
  const { search, card, history } = s.result.current;
  expect(search.input).toBe('');
  expect(search.result).toEqual({ status: 'idle' });
  expect(card.state).toEqual({ status: 'idle' });
  expect(history).toMatchObject({ status: 'idle', items: [], totalElements: null });
  expect(s.memory.preview(CUSTOMER_ID)).toBeNull();
  // Nothing of the customer ever reached the device storage.
  expect([...secureStoreValues().values()].join(' ')).not.toMatch(/Kowal|example\.test/);
}

describe('customer data at the end of the session (R36-05)', () => {
  it('sign-out clears search, card, history and previews', async () => {
    const s = await screens(standardRoutes);
    await loadEverything(s);
    expect(s.memory.preview(CUSTOMER_ID)).not.toBeNull();

    await act(() => s.manager.signOut());

    expectNoCustomerData(s);
  });

  it('a late answer of a request started before the sign-out does not bring data back', async () => {
    const card = deferred<Response>();
    const history = deferred<Response>();
    const search = deferred<Response>();
    const s = await screens((server) =>
      server
        .on(CARD, () => card.promise)
        .on(HISTORY, () => history.promise)
        .on(SEARCH, () => search.promise),
    );
    await act(async () => s.result.current.search.setInput('Kowal'));
    await act(() => new Promise((resolve) => setTimeout(resolve, 5)));
    expect(s.server.calls(SEARCH)).toHaveLength(1);

    await act(() => s.manager.signOut());
    // The server answers anyway, after the data was cleared.
    await act(async () => {
      card.resolve(ok(customerBody())());
      history.resolve(ok(historyBody([contactBody()], 0, 20, 1))());
      search.resolve(ok(searchBody([customerBody()]))());
    });

    expectNoCustomerData(s);
  });

  it('answers that arrive while the session is ending are dropped too', async () => {
    const card = deferred<Response>();
    const s = await screens((server) =>
      server.on(CARD, () => card.promise).on(HISTORY, ok(historyBody([contactBody()], 0, 20, 1))),
    );
    await act(async () => undefined);

    await act(async () => {
      const signingOut = s.manager.signOut();
      // Between the state change and the cleanup task.
      card.resolve(ok(customerBody())());
      await signingOut;
    });

    expectNoCustomerData(s);
  });

  it('a refused refresh (401) clears the data as well', async () => {
    const s = await screens(standardRoutes);
    await loadEverything(s);
    s.server
      .once(SEARCH, problem(401, PROBLEMS.unauthorized))
      .on('POST /api/auth/refresh', problem(401, PROBLEMS.invalidToken));

    await act(async () => s.result.current.search.setInput('Nowak'));
    await act(() => new Promise((resolve) => setTimeout(resolve, 5)));
    await act(() => s.manager.settled());

    expect(s.manager.getState()).toEqual({ kind: 'signedOut', notice: 'sessionExpired' });
    expectNoCustomerData(s);
  });

  it('403 MOBILE_APP_DISABLED on a customer request signs out and clears the data', async () => {
    const s = await screens(standardRoutes);
    await loadEverything(s);
    s.server.once(SEARCH, problem(403, { code: 'MOBILE_APP_DISABLED' }));

    await act(async () => s.result.current.search.setInput('Nowak'));
    await act(() => new Promise((resolve) => setTimeout(resolve, 5)));
    await act(() => s.manager.settled());

    expect(s.manager.getState()).toEqual({ kind: 'signedOut', notice: 'mobileAppDisabled' });
    expectNoCustomerData(s);
  });

  it('the app memory is registered on the app session cleanup', async () => {
    customerMemory.rememberPreviews(
      [
        {
          customerId: CUSTOMER_ID,
          firstName: 'Jan',
          lastName: 'Kowalski',
          externalId: null,
          phones: [],
          emails: [],
          lastContactAt: null,
        },
      ],
      customerMemory.getGeneration(),
    );
    const generation = customerMemory.getGeneration();

    await sessionCleanup.run();

    expect(customerMemory.preview(CUSTOMER_ID)).toBeNull();
    expect(customerMemory.isCurrent(generation)).toBe(false);
  });
});
