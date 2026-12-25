import { act, renderHook } from '@testing-library/react-native';
import { StrictMode, type ReactNode } from 'react';

import { CustomerCardController, useCustomerCard } from '@/features/customers/use-customer-card';

import { networkDown, ok, problem } from '../../support/fake-server';
import {
  CUSTOMER_ID,
  OTHER_CUSTOMER_ID,
  customerBody,
  deferred,
  signedInCustomerSession,
} from '../../support/customers';

const CARD = `GET /api/customers/${CUSTOMER_ID}`;

async function setup(customerId = CUSTOMER_ID) {
  const s = await signedInCustomerSession();
  const render = () =>
    renderHook(({ id }: { id: string }) => useCustomerCard(s.client, id, { memory: s.memory }), {
      initialProps: { id: customerId },
    });
  return { ...s, render };
}

describe('useCustomerCard', () => {
  it('loads the card on mount', async () => {
    const s = await setup();
    const answer = deferred<Response>();
    s.server.on(CARD, () => answer.promise);

    const { result } = await s.render();
    expect(result.current.state).toEqual({ status: 'loading', preview: null });

    await act(async () => answer.resolve(ok(customerBody({ customFields: { vip: true } }))()));
    expect(result.current.state).toEqual({
      status: 'ready',
      customer: {
        customerId: CUSTOMER_ID,
        firstName: 'Jan',
        lastName: 'Kowalski',
        externalId: 'EXT-0001',
        phones: ['+48000000000'],
        emails: ['jan.kowalski@example.test'],
        lastContactAt: '2026-11-04T10:20:32.999999999Z',
      },
      refreshing: false,
      refreshError: null,
    });
  });

  it('shows the customer of an earlier search while the card loads', async () => {
    const s = await setup();
    const answer = deferred<Response>();
    s.server.on(CARD, () => answer.promise);
    s.memory.rememberPreviews(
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
      s.memory.getGeneration(),
    );

    const { result } = await s.render();

    expect(result.current.state).toMatchObject({
      status: 'loading',
      preview: { firstName: 'Jan', lastName: 'Kowalski' },
    });
    await act(async () => answer.resolve(ok(customerBody())()));
    expect(result.current.state.status).toBe('ready');
  });

  it.each([
    ['404 (missing, other tenant, anonymized)', 404],
    ['403 (no access)', 403],
    ['400 (bad id)', 400],
  ])('%s is the distinct "not found" state, not an error', async (_name, status) => {
    const s = await setup();
    s.server.on(CARD, problem(status));

    const { result } = await s.render();
    await act(async () => undefined);

    expect(result.current.state).toEqual({ status: 'notFound' });
  });

  it('does not ask the server for an id that is not a UUID', async () => {
    const s = await setup('../users/me');

    const { result } = await s.render();

    expect(result.current.state).toEqual({ status: 'notFound' });
    expect(s.server.requests.filter((r) => r.method === 'GET')).toHaveLength(0);
  });

  it('shows an error with a retry for other failures', async () => {
    const s = await setup();
    s.server.once(CARD, networkDown()).on(CARD, ok(customerBody()));

    const { result } = await s.render();
    await act(async () => undefined);
    expect(result.current.state).toEqual({
      status: 'error',
      error: { key: 'errors.network' },
      preview: null,
    });

    await act(async () => result.current.retry());
    expect(result.current.state.status).toBe('ready');
    expect(s.server.calls(CARD)).toHaveLength(2);
  });

  it('a new id starts a new card and drops the answer for the old one', async () => {
    const s = await setup();
    const old = deferred<Response>();
    s.server
      .on(CARD, () => old.promise)
      .on(
        `GET /api/customers/${OTHER_CUSTOMER_ID}`,
        ok(customerBody({ customerId: OTHER_CUSTOMER_ID, firstName: 'Ewa' })),
      );

    const { result, rerender } = await s.render();
    await rerender({ id: OTHER_CUSTOMER_ID });
    await act(async () => undefined);
    await act(async () => old.resolve(ok(customerBody())()));

    expect(result.current.state).toMatchObject({
      status: 'ready',
      customer: { customerId: OTHER_CUSTOMER_ID, firstName: 'Ewa' },
    });
    expect(s.server.calls(CARD)[0]!.signal?.aborted).toBe(true);
  });

  it('works under StrictMode (mount, unmount, mount again)', async () => {
    const s = await signedInCustomerSession();
    s.server.on(CARD, ok(customerBody()));

    const { result } = await renderHook(
      () => useCustomerCard(s.client, CUSTOMER_ID, { memory: s.memory }),
      { wrapper: ({ children }: { children: ReactNode }) => <StrictMode>{children}</StrictMode> },
    );
    await act(async () => undefined);

    expect(result.current.state.status).toBe('ready');
  });

  it('a card detached while the memory was cleared comes back without data', async () => {
    const s = await signedInCustomerSession();
    s.server.on(CARD, ok(customerBody()));
    const controller = new CustomerCardController(s.client, s.memory, CUSTOMER_ID);
    const detach = controller.attach();
    await act(async () => undefined);
    expect(controller.getSnapshot().status).toBe('ready');

    detach();
    s.memory.clear();
    controller.attach();

    expect(controller.getSnapshot()).toEqual({ status: 'idle' });
    expect(s.server.calls(CARD)).toHaveLength(1);
  });

  it('reload keeps the card on screen and replaces it when the answer comes', async () => {
    const s = await setup();
    const second = deferred<Response>();
    s.server
      .once(CARD, ok(customerBody()))
      .once(CARD, () => second.promise)
      .on(CARD, networkDown());

    const { result } = await s.render();
    await act(async () => undefined);
    await act(async () => result.current.reload());
    expect(result.current.state).toMatchObject({
      status: 'ready',
      refreshing: true,
      customer: { lastName: 'Kowalski' },
    });

    await act(async () => second.resolve(ok(customerBody({ lastName: 'Kowalska' }))()));
    expect(result.current.state).toMatchObject({
      status: 'ready',
      refreshing: false,
      customer: { lastName: 'Kowalska' },
    });

    await act(async () => result.current.reload());
    expect(result.current.state).toMatchObject({
      status: 'ready',
      refreshing: false,
      refreshError: { key: 'errors.network' },
      customer: { lastName: 'Kowalska' },
    });
  });
});
