import { useEffect, useMemo, useSyncExternalStore } from 'react';

import type { HttpClient } from '@/services/api';
import {
  HISTORY_PAGE_SIZE,
  getContactHistory,
  isCustomerId,
  type ContactHistoryEntry,
} from '@/services/customers';
import type { ErrorMessage } from '@/shared/i18n/api-error-message';

import { CustomerController } from './controller-base';
import { customerMemory, type CustomerMemory } from './customer-memory';

export interface CustomerHistoryState {
  /**
   * The first page: `idle` = no data (cleared at the end of the session), `error` = it failed
   * (nothing loaded; `retry()`), `ready` = loaded (an empty `items` is an empty history).
   */
  status: 'idle' | 'loading' | 'ready' | 'error';
  /** Newest first, each contact once. Kept when a next page fails. */
  items: readonly ContactHistoryEntry[];
  /** From the last page loaded; null when the server did not say. */
  totalElements: number | null;
  /** The server has more pages (`loadMore()`). */
  hasMore: boolean;
  loadingMore: boolean;
  /** Failure of the first page (`status: 'error'`) or of the next one (`status: 'ready'`). */
  error: ErrorMessage | null;
  /** `reload()` is on its way; the loaded contacts stay on screen until it answers. */
  refreshing: boolean;
  /** The last `reload()` failed: the contacts shown are the ones loaded before. */
  refreshError: ErrorMessage | null;
}

const CLEARED: CustomerHistoryState = {
  status: 'idle',
  items: [],
  totalElements: null,
  hasMore: false,
  loadingMore: false,
  error: null,
  refreshing: false,
  refreshError: null,
};

const LOADING: CustomerHistoryState = { ...CLEARED, status: 'loading' };
const NONE: CustomerHistoryState = { ...CLEARED, status: 'ready' };

/**
 * Paged contact history of one customer (`GET /api/contacts/customer/{id}`, newest first, offset
 * paging). New contacts of the customer shift the pages while the agent scrolls: a contact that
 * moves onto the next page is shown once (by `contactId`). The end is the server's `last` flag
 * (or a short / empty page). A failed next page keeps the loaded items; `loadMore()` or `retry()`
 * asks for the same page again. While not `enabled` (the card is not known to exist yet, or it is
 * not found) nothing is sent; the first page goes out once it is enabled.
 */
export class CustomerHistoryController extends CustomerController<CustomerHistoryState> {
  /** Next page to ask for (0-based). */
  private nextPage = 0;
  private readonly pageSize: number;
  private enabled: boolean;

  constructor(
    private readonly client: HttpClient,
    memory: CustomerMemory,
    private readonly customerId: string,
    options: { pageSize?: number; enabled?: boolean } = {},
  ) {
    // An id that is not a UUID has no contacts (the backend would answer 400).
    super(memory, isCustomerId(customerId) ? LOADING : NONE);
    this.pageSize = options.pageSize ?? HISTORY_PAGE_SIZE;
    this.enabled = options.enabled ?? true;
  }

  /** Turns the requests on (the pending work starts) or off (the running request is aborted). */
  setEnabled = (enabled: boolean): void => {
    if (enabled === this.enabled) return;
    this.enabled = enabled;
    if (enabled) this.resume();
    else this.cancel();
  };

  loadMore = (): void => {
    const state = this.getSnapshot();
    if (state.status !== 'ready' || !state.hasMore || state.loadingMore || state.refreshing) {
      return;
    }
    this.setState({ ...state, loadingMore: true, error: null });
    this.load();
  };

  /**
   * Pull-to-refresh: asks for the first page again and, when it arrives, shows it in place of
   * everything loaded (new contacts on top, paging starts over). A failure keeps the list.
   */
  reload = (): void => {
    const state = this.getSnapshot();
    if (state.status !== 'ready') {
      this.retry();
      return;
    }
    if (state.refreshing || !isCustomerId(this.customerId)) return;
    // A next page on its way is dropped: the list starts over.
    this.setState({ ...state, refreshing: true, refreshError: null, loadingMore: false });
    this.load();
  };

  /** Repeats what failed: the first page, or the next one. */
  retry = (): void => {
    const state = this.getSnapshot();
    if (state.status === 'error' || state.status === 'idle') {
      if (!isCustomerId(this.customerId)) return;
      this.nextPage = 0;
      this.setState(LOADING);
      this.load();
    } else if (state.error !== null) {
      this.loadMore();
    }
  };

  protected clearedState(): CustomerHistoryState {
    this.nextPage = 0;
    return CLEARED;
  }

  protected resume(): void {
    const state = this.getSnapshot();
    const waiting = state.status === 'loading' || state.loadingMore || state.refreshing;
    if (waiting && !this.busy) this.load();
  }

  private load(): void {
    if (!this.attached || !this.enabled) return;
    const replace = this.getSnapshot().refreshing;
    const page = replace ? 0 : this.nextPage;
    this.run(
      (signal) =>
        getContactHistory(this.client, this.customerId, page, { size: this.pageSize, signal }),
      (result) => {
        const state = this.getSnapshot();
        const kept = replace ? [] : state.items;
        const seen = new Set(kept.map((item) => item.contactId));
        const fresh = result.items.filter((item) => {
          if (seen.has(item.contactId)) return false;
          seen.add(item.contactId);
          return true;
        });
        this.nextPage = page + 1;
        this.setState({
          status: 'ready',
          items: fresh.length > 0 || replace ? [...kept, ...fresh] : state.items,
          totalElements: result.totalElements,
          hasMore: !result.last,
          loadingMore: false,
          error: null,
          refreshing: false,
          refreshError: null,
        });
      },
      (error) => {
        const state = this.getSnapshot();
        if (state.status === 'loading') this.setState({ ...CLEARED, status: 'error', error });
        else if (replace) this.setState({ ...state, refreshing: false, refreshError: error });
        else this.setState({ ...state, loadingMore: false, error });
      },
    );
  }
}

/**
 * Contact history on the customer card (MOB-008): first page once mounted and `enabled` (default
 * on), `loadMore()` at the end of the list, `retry()` after an error. Data is memory only
 * ({@link CustomerMemory}).
 */
export function useCustomerHistory(
  client: HttpClient,
  customerId: string,
  options: { memory?: CustomerMemory; pageSize?: number; enabled?: boolean } = {},
) {
  const { memory = customerMemory, pageSize, enabled = true } = options;
  // Created off: the effect below turns it on, so a disabled first render sends nothing.
  const controller = useMemo(
    () => new CustomerHistoryController(client, memory, customerId, { pageSize, enabled: false }),
    [client, memory, customerId, pageSize],
  );
  const state = useSyncExternalStore(
    controller.subscribe,
    controller.getSnapshot,
    controller.getSnapshot,
  );
  useEffect(() => controller.attach(), [controller]);
  useEffect(() => controller.setEnabled(enabled), [controller, enabled]);
  return {
    ...state,
    loadMore: controller.loadMore,
    retry: controller.retry,
    reload: controller.reload,
  };
}
