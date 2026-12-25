import { act, renderHook } from '@testing-library/react-native';
import { StrictMode, type ReactNode } from 'react';

import {
  CustomerSearchController,
  SEARCH_DEBOUNCE_MS,
  useCustomerSearch,
} from '@/features/customers/use-customer-search';

import { networkDown, ok, problem } from '../../support/fake-server';
import { jsonResponse } from '../../support/fetch-mock';
import {
  OTHER_CUSTOMER_ID,
  customerBody,
  deferred,
  queryOf,
  searchBody,
  signedInCustomerSession,
} from '../../support/customers';

const SEARCH = 'GET /api/customers';

beforeEach(() => {
  jest.useFakeTimers();
});

afterEach(() => {
  jest.useRealTimers();
});

async function setup(options: { limit?: number } = {}) {
  const s = await signedInCustomerSession();
  const hook = await renderHook(() =>
    useCustomerSearch(s.client, { memory: s.memory, limit: options.limit }),
  );
  return { ...s, ...hook };
}

const wait = (ms: number) => act(() => jest.advanceTimersByTimeAsync(ms));

describe('useCustomerSearch', () => {
  it('is idle and sends nothing below the minimum length (after trimming)', async () => {
    const s = await setup();

    await act(async () => s.result.current.setInput('  K  '));
    await wait(1_000);

    expect(s.result.current.input).toBe('  K  ');
    expect(s.result.current.result).toEqual({ status: 'idle' });
    expect(s.server.calls(SEARCH)).toHaveLength(0);
  });

  it('waits for a pause in typing and sends only the last phrase', async () => {
    const s = await setup();
    s.server.on(SEARCH, ok(searchBody([customerBody()])));

    for (const input of ['Ko', 'Kow', 'Kowa', 'Kowal']) {
      await act(async () => s.result.current.setInput(input));
      await wait(SEARCH_DEBOUNCE_MS - 50);
    }
    expect(s.server.calls(SEARCH)).toHaveLength(0);
    expect(s.result.current.result).toEqual({ status: 'loading', query: 'Kowal', previous: null });

    await wait(50);

    expect(s.server.calls(SEARCH).map((r) => queryOf(r.url).q)).toEqual(['Kowal']);
    expect(s.result.current.result).toMatchObject({
      status: 'results',
      query: 'Kowal',
      limited: false,
    });
    expect(
      s.result.current.result.status === 'results' && s.result.current.result.customers,
    ).toEqual([expect.objectContaining({ firstName: 'Jan', lastName: 'Kowalski' })]);
  });

  it('sends nothing new when only whitespace changes', async () => {
    const s = await setup();
    s.server.on(SEARCH, ok(searchBody([customerBody()])));
    await act(async () => s.result.current.setInput('Kowal'));
    await wait(SEARCH_DEBOUNCE_MS);

    await act(async () => s.result.current.setInput('Kowal  '));
    await wait(SEARCH_DEBOUNCE_MS);

    expect(s.server.calls(SEARCH)).toHaveLength(1);
    expect(s.result.current.result.status).toBe('results');
  });

  it('never shows the answer of an older phrase', async () => {
    const s = await setup();
    const slow = deferred<Response>();
    s.server
      .once(SEARCH, () => slow.promise)
      .once(
        SEARCH,
        ok(searchBody([customerBody({ customerId: OTHER_CUSTOMER_ID, firstName: 'Ewa' })])),
      );

    await act(async () => s.result.current.setInput('Jan'));
    await wait(SEARCH_DEBOUNCE_MS);
    const first = s.server.calls(SEARCH)[0]!;
    await act(async () => s.result.current.setInput('Ewa'));

    // The older request is aborted as soon as the phrase changes.
    expect(first.signal?.aborted).toBe(true);
    await wait(SEARCH_DEBOUNCE_MS);
    expect(s.result.current.result).toMatchObject({ status: 'results', query: 'Ewa' });

    // Its answer arrives late anyway (a server that ignores the abort): still not shown.
    await act(async () => slow.resolve(jsonResponse(200, searchBody([customerBody()]))));
    await wait(0);
    const { result } = s.result.current;
    expect(result.status === 'results' && result.customers.map((c) => c.firstName)).toEqual([
      'Ewa',
    ]);
  });

  it('shows the empty state for no matches', async () => {
    const s = await setup();
    s.server.on(SEARCH, ok(searchBody([])));

    await act(async () => s.result.current.setInput('Zzyzx'));
    await wait(SEARCH_DEBOUNCE_MS);

    expect(s.result.current.result).toEqual({ status: 'empty', query: 'Zzyzx' });
  });

  it('asks for one more than the limit: exactly the limit is not "limited"', async () => {
    const s = await setup({ limit: 2 });
    s.server.on(
      SEARCH,
      ok(searchBody([customerBody(), customerBody({ customerId: OTHER_CUSTOMER_ID })], 3)),
    );

    await act(async () => s.result.current.setInput('Ko'));
    await wait(SEARCH_DEBOUNCE_MS);

    expect(s.result.current.result).toMatchObject({ status: 'results', limited: false });
    expect(queryOf(s.server.calls(SEARCH)[0]!.url).size).toBe('3');
  });

  it('flags more matches than the limit and shows only the limit', async () => {
    const s = await setup({ limit: 2 });
    const third = '0c0c0c0c-0000-4000-8000-000000000003';
    s.server.on(
      SEARCH,
      ok(
        searchBody(
          [
            customerBody(),
            customerBody({ customerId: OTHER_CUSTOMER_ID }),
            customerBody({ customerId: third }),
          ],
          3,
        ),
      ),
    );

    await act(async () => s.result.current.setInput('Ko'));
    await wait(SEARCH_DEBOUNCE_MS);

    const { result } = s.result.current;
    expect(result).toMatchObject({ status: 'results', limited: true });
    expect(result.status === 'results' && result.customers).toHaveLength(2);
    expect(s.memory.preview(third)).toBeNull();
  });

  it('keeps the earlier results while a refined phrase loads', async () => {
    const s = await setup();
    const refined = deferred<Response>();
    s.server.once(SEARCH, ok(searchBody([customerBody()]))).once(SEARCH, () => refined.promise);
    await act(async () => s.result.current.setInput('Kowal'));
    await wait(SEARCH_DEBOUNCE_MS);
    const first = s.result.current.result;
    expect(first.status).toBe('results');

    await act(async () => s.result.current.setInput('Kowals'));
    expect(s.result.current.result).toEqual({
      status: 'loading',
      query: 'Kowals',
      previous: first.status === 'results' ? first.customers : null,
    });
    // Still kept while typing goes on before the answer.
    await act(async () => s.result.current.setInput('Kowalsk'));
    await wait(SEARCH_DEBOUNCE_MS);
    expect(s.result.current.result).toMatchObject({ status: 'loading', previous: [{}] });

    await act(async () => refined.resolve(jsonResponse(200, searchBody([]))));
    await wait(0);
    expect(s.result.current.result).toEqual({ status: 'empty', query: 'Kowalsk' });

    // After "no results" (or below the minimum) there is nothing to keep.
    s.server.on(SEARCH, () => new Promise<Response>(() => undefined));
    await act(async () => s.result.current.setInput('Kowalski'));
    expect(s.result.current.result).toMatchObject({ status: 'loading', previous: null });
  });

  it('shows an error and retries the same phrase at once', async () => {
    const s = await setup();
    s.server
      .once(SEARCH, networkDown())
      .once(SEARCH, problem(503))
      .on(SEARCH, ok(searchBody([customerBody()])));

    await act(async () => s.result.current.setInput('Kowal'));
    await wait(SEARCH_DEBOUNCE_MS);
    expect(s.result.current.result).toEqual({
      status: 'error',
      query: 'Kowal',
      error: { key: 'errors.network' },
    });

    await act(async () => s.result.current.retry());
    await wait(0);
    expect(s.result.current.result).toMatchObject({
      status: 'error',
      error: { key: 'errors.server' },
    });

    await act(async () => s.result.current.retry());
    await wait(0);
    expect(s.result.current.result.status).toBe('results');
    expect(s.server.calls(SEARCH)).toHaveLength(3);
  });

  it('works under StrictMode: the debounced search survives the remount', async () => {
    const s = await signedInCustomerSession();
    s.server.on(SEARCH, ok(searchBody([customerBody()])));
    const { result } = await renderHook(() => useCustomerSearch(s.client, { memory: s.memory }), {
      wrapper: ({ children }: { children: ReactNode }) => <StrictMode>{children}</StrictMode>,
    });

    await act(async () => result.current.setInput('Kowal'));
    await wait(SEARCH_DEBOUNCE_MS);

    expect(result.current.result).toMatchObject({ status: 'results', query: 'Kowal' });
    expect(s.server.calls(SEARCH)).toHaveLength(1);
  });

  it('a remount (StrictMode effects) resumes the pending phrase and its in-flight search', async () => {
    const s = await signedInCustomerSession();
    const slow = deferred<Response>();
    s.server.once(SEARCH, () => slow.promise).on(SEARCH, ok(searchBody([customerBody()])));
    const controller = new CustomerSearchController(s.client, s.memory);
    let detach = controller.attach();

    // Waiting for the pause: the detach drops the timer, the attach schedules it again.
    controller.setInput('Kowal');
    detach();
    detach = controller.attach();
    await wait(SEARCH_DEBOUNCE_MS);
    expect(s.server.calls(SEARCH)).toHaveLength(1);

    // On its way: the detach aborts it, the attach asks again.
    detach();
    expect(s.server.calls(SEARCH)[0]!.signal?.aborted).toBe(true);
    detach = controller.attach();
    await wait(SEARCH_DEBOUNCE_MS);

    expect(s.server.calls(SEARCH)).toHaveLength(2);
    expect(controller.getSnapshot().result).toMatchObject({ status: 'results', query: 'Kowal' });
    detach();
  });

  it('aborts the request when the screen goes away', async () => {
    const s = await setup();
    const slow = deferred<Response>();
    s.server.on(SEARCH, () => slow.promise);

    await act(async () => s.result.current.setInput('Kowal'));
    await wait(SEARCH_DEBOUNCE_MS);
    await act(async () => s.unmount());

    expect(s.server.calls(SEARCH)[0]!.signal?.aborted).toBe(true);
  });
});
