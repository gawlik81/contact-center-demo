import { act, renderHook } from '@testing-library/react-native';
import { StrictMode, type ReactNode } from 'react';

import {
  CustomerHistoryController,
  useCustomerHistory,
} from '@/features/customers/use-customer-history';

import { networkDown, ok, problem } from '../../support/fake-server';
import {
  CUSTOMER_ID,
  contactBody,
  deferred,
  historyBody,
  queryOf,
  signedInCustomerSession,
} from '../../support/customers';

const HISTORY = `GET /api/contacts/customer/${CUSTOMER_ID}`;
const SIZE = 2;

async function setup() {
  const s = await signedInCustomerSession();
  const render = () =>
    renderHook(() =>
      useCustomerHistory(s.client, CUSTOMER_ID, { memory: s.memory, pageSize: SIZE }),
    );
  const pagesAsked = () => s.server.calls(HISTORY).map((r) => queryOf(r.url).page);
  return { ...s, render, pagesAsked };
}

const ids = (items: readonly { contactId: string }[]) => items.map((item) => item.contactId);

describe('useCustomerHistory', () => {
  it('loads page after page until the server says it is the last one', async () => {
    const s = await setup();
    const [a, b, c] = [contactBody(), contactBody(), contactBody()];
    s.server
      .once(HISTORY, ok(historyBody([a!, b!], 0, SIZE, 3)))
      .once(HISTORY, ok(historyBody([c!], 1, SIZE, 3)));

    const { result } = await s.render();
    await act(async () => undefined);
    expect(result.current).toMatchObject({ status: 'ready', hasMore: true, totalElements: 3 });
    expect(ids(result.current.items)).toEqual([a!.contactId, b!.contactId]);

    await act(async () => result.current.loadMore());

    expect(ids(result.current.items)).toEqual([a!.contactId, b!.contactId, c!.contactId]);
    expect(result.current).toMatchObject({ hasMore: false, loadingMore: false, error: null });
    expect(s.pagesAsked()).toEqual(['0', '1']);

    // At the end nothing more is asked.
    await act(async () => result.current.loadMore());
    expect(s.pagesAsked()).toEqual(['0', '1']);
  });

  it('shows a contact once when a new contact shifts the pages', async () => {
    const s = await setup();
    const [a, b, c] = [contactBody(), contactBody(), contactBody()];
    const fresh = contactBody();
    s.server
      .once(HISTORY, ok(historyBody([a!, b!], 0, SIZE, 3)))
      // Meanwhile `fresh` was added on top: page 1 now starts with `b` again.
      .once(HISTORY, ok(historyBody([b!, c!], 1, SIZE, 4)));

    const { result } = await s.render();
    await act(async () => undefined);
    await act(async () => result.current.loadMore());

    expect(ids(result.current.items)).toEqual([a!.contactId, b!.contactId, c!.contactId]);
    expect(result.current).toMatchObject({ hasMore: false, totalElements: 4 });
    // The newest contact comes with the next load of the card, not in the middle of the list.
    expect(ids(result.current.items)).not.toContain(fresh.contactId);
  });

  it('ignores a second loadMore while a page is on its way', async () => {
    const s = await setup();
    const next = deferred<Response>();
    s.server
      .once(HISTORY, ok(historyBody([contactBody(), contactBody()], 0, SIZE, 4)))
      .once(HISTORY, () => next.promise);

    const { result } = await s.render();
    await act(async () => undefined);
    await act(async () => {
      result.current.loadMore();
      result.current.loadMore();
    });
    expect(result.current.loadingMore).toBe(true);
    expect(s.pagesAsked()).toEqual(['0', '1']);

    await act(async () =>
      next.resolve(ok(historyBody([contactBody(), contactBody()], 1, SIZE, 4))()),
    );
    expect(result.current.items).toHaveLength(4);
  });

  it('keeps the loaded contacts when the next page fails, and retries that page', async () => {
    const s = await setup();
    const [a, b, c] = [contactBody(), contactBody(), contactBody()];
    s.server
      .once(HISTORY, ok(historyBody([a!, b!], 0, SIZE, 3)))
      .once(HISTORY, problem(503))
      .once(HISTORY, ok(historyBody([c!], 1, SIZE, 3)));

    const { result } = await s.render();
    await act(async () => undefined);
    await act(async () => result.current.loadMore());

    expect(result.current).toMatchObject({
      status: 'ready',
      loadingMore: false,
      hasMore: true,
      error: { key: 'errors.server' },
    });
    expect(ids(result.current.items)).toEqual([a!.contactId, b!.contactId]);

    await act(async () => result.current.retry());

    expect(ids(result.current.items)).toEqual([a!.contactId, b!.contactId, c!.contactId]);
    expect(result.current.error).toBeNull();
    expect(s.pagesAsked()).toEqual(['0', '1', '1']);
  });

  it('a failed first page is an error state with a retry', async () => {
    const s = await setup();
    s.server.once(HISTORY, networkDown()).on(HISTORY, ok(historyBody([], 0, SIZE, 0)));

    const { result } = await s.render();
    await act(async () => undefined);
    expect(result.current).toMatchObject({
      status: 'error',
      items: [],
      error: { key: 'errors.network' },
    });

    await act(async () => result.current.retry());
    expect(result.current).toMatchObject({ status: 'ready', items: [], hasMore: false });
  });

  it('tolerates contacts of unknown channels and statuses', async () => {
    const s = await setup();
    s.server.on(
      HISTORY,
      ok(
        historyBody(
          [contactBody({ channel: 'VIDEO', status: 'ESCALATED' }), { channel: 'PHONE' }],
          0,
          SIZE,
          2,
        ),
      ),
    );

    const { result } = await s.render();
    await act(async () => undefined);

    // The element without an id is skipped, the unknown values are kept as OTHER.
    expect(result.current.items).toEqual([
      expect.objectContaining({ channel: 'OTHER', status: 'OTHER' }),
    ]);
  });

  it('reload shows the first page again in place of everything loaded', async () => {
    const s = await setup();
    const [a, b, c] = [contactBody(), contactBody(), contactBody()];
    const fresh = contactBody();
    s.server
      .once(HISTORY, ok(historyBody([a!, b!], 0, SIZE, 3)))
      .once(HISTORY, ok(historyBody([c!], 1, SIZE, 3)))
      .once(HISTORY, ok(historyBody([fresh, a!], 0, SIZE, 4)));

    const { result } = await s.render();
    await act(async () => undefined);
    await act(async () => result.current.loadMore());
    await act(async () => result.current.reload());

    expect(ids(result.current.items)).toEqual([fresh.contactId, a!.contactId]);
    expect(result.current).toMatchObject({ hasMore: true, refreshing: false, totalElements: 4 });
    expect(s.pagesAsked()).toEqual(['0', '1', '0']);
    await act(async () => result.current.loadMore());
    expect(s.pagesAsked()).toEqual(['0', '1', '0', '1']);
  });

  it('a failed reload keeps the list and reports it apart from the paging errors', async () => {
    const s = await setup();
    const a = contactBody();
    s.server.once(HISTORY, ok(historyBody([a], 0, SIZE, 1))).on(HISTORY, problem(503));

    const { result } = await s.render();
    await act(async () => undefined);
    await act(async () => result.current.reload());

    expect(ids(result.current.items)).toEqual([a.contactId]);
    expect(result.current).toMatchObject({
      refreshing: false,
      refreshError: { key: 'errors.server' },
      error: null,
    });
  });

  it('a reload while the next page is on its way drops that page and starts over', async () => {
    const s = await setup();
    const [a, b, c] = [contactBody(), contactBody(), contactBody()];
    const fresh = contactBody();
    const next = deferred<Response>();
    s.server
      .once(HISTORY, ok(historyBody([a!, b!], 0, SIZE, 3)))
      .once(HISTORY, () => next.promise)
      .once(HISTORY, ok(historyBody([fresh, a!], 0, SIZE, 4)));

    const { result } = await s.render();
    await act(async () => undefined);
    await act(async () => result.current.loadMore());
    expect(result.current.loadingMore).toBe(true);
    const pageOne = s.server.calls(HISTORY)[1]!;

    await act(async () => result.current.reload());

    expect(pageOne.signal?.aborted).toBe(true);
    expect(ids(result.current.items)).toEqual([fresh.contactId, a!.contactId]);
    expect(result.current).toMatchObject({ loadingMore: false, refreshing: false, hasMore: true });
    // The dropped page answers late anyway: it changes nothing.
    await act(async () => next.resolve(ok(historyBody([c!], 1, SIZE, 3))()));
    expect(ids(result.current.items)).toEqual([fresh.contactId, a!.contactId]);
    expect(s.pagesAsked()).toEqual(['0', '1', '0']);
  });

  it('works under StrictMode (mount, unmount, mount again): one list, pages in order', async () => {
    const s = await setup();
    const [a, b, c] = [contactBody(), contactBody(), contactBody()];
    s.server.on(HISTORY, (request) =>
      queryOf(request.url).page === '0'
        ? ok(historyBody([a!, b!], 0, SIZE, 3))()
        : ok(historyBody([c!], 1, SIZE, 3))(),
    );

    const { result } = await renderHook(
      () => useCustomerHistory(s.client, CUSTOMER_ID, { memory: s.memory, pageSize: SIZE }),
      { wrapper: ({ children }: { children: ReactNode }) => <StrictMode>{children}</StrictMode> },
    );
    await act(async () => undefined);
    expect(result.current.status).toBe('ready');
    await act(async () => result.current.loadMore());

    expect(ids(result.current.items)).toEqual([a!.contactId, b!.contactId, c!.contactId]);
    expect(result.current.hasMore).toBe(false);
  });

  it('a remount while the next page or a reload is on its way asks for it again', async () => {
    const s = await setup();
    const [a, b, c] = [contactBody(), contactBody(), contactBody()];
    const held = deferred<Response>();
    s.server
      .once(HISTORY, ok(historyBody([a!, b!], 0, SIZE, 3)))
      .once(HISTORY, () => held.promise)
      .once(HISTORY, ok(historyBody([c!], 1, SIZE, 3)));
    const controller = new CustomerHistoryController(s.client, s.memory, CUSTOMER_ID, {
      pageSize: SIZE,
    });
    let detach = controller.attach();
    await act(async () => undefined);

    controller.loadMore();
    detach();
    detach = controller.attach();
    await act(async () => undefined);

    expect(s.pagesAsked()).toEqual(['0', '1', '1']);
    expect(ids(controller.getSnapshot().items)).toEqual([a!.contactId, b!.contactId, c!.contactId]);
    detach();
    // Let the dropped request end (its answer is ignored).
    await act(async () => held.resolve(ok(historyBody([], 1, SIZE, 3))()));
  });

  it('sends nothing until enabled, and aborts when disabled', async () => {
    const s = await signedInCustomerSession();
    const first = deferred<Response>();
    s.server
      .once(HISTORY, () => first.promise)
      .on(HISTORY, ok(historyBody([contactBody()], 0, 20, 1)));
    const { result, rerender } = await renderHook(
      ({ enabled }: { enabled: boolean }) =>
        useCustomerHistory(s.client, CUSTOMER_ID, { memory: s.memory, enabled }),
      { initialProps: { enabled: false } },
    );
    await act(async () => undefined);
    expect(s.server.calls(HISTORY)).toHaveLength(0);
    expect(result.current.status).toBe('loading');

    await act(async () => rerender({ enabled: true }));
    expect(s.server.calls(HISTORY)).toHaveLength(1);
    await act(async () => rerender({ enabled: false }));
    expect(s.server.calls(HISTORY)[0]!.signal?.aborted).toBe(true);

    await act(async () => rerender({ enabled: true }));
    expect(result.current).toMatchObject({ status: 'ready', items: [{}] });
    expect(s.server.calls(HISTORY)).toHaveLength(2);
    // Let the aborted request end (its answer is ignored).
    await act(async () => first.resolve(ok(historyBody([], 0, 20, 0))()));
    expect(result.current.items).toHaveLength(1);
  });
});
