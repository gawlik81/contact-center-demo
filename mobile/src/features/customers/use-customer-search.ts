import { useEffect, useMemo, useSyncExternalStore } from 'react';

import type { HttpClient } from '@/services/api';
import {
  MAX_SEARCH_SIZE,
  MIN_SEARCH_LENGTH,
  SEARCH_LIMIT,
  normalizeSearchQuery,
  searchCustomers,
  type Customer,
} from '@/services/customers';
import type { ErrorMessage } from '@/shared/i18n/api-error-message';

import { CustomerController } from './controller-base';
import { customerMemory, type CustomerMemory } from './customer-memory';

/** Pause after the last keystroke before the search goes out. */
export const SEARCH_DEBOUNCE_MS = 300;

export type CustomerSearchResult =
  /** The phrase is shorter than {@link MIN_SEARCH_LENGTH} (after trimming): nothing is sent. */
  | { status: 'idle' }
  /**
   * Waiting for the pause after typing, or for the answer. `previous` holds the results of the
   * phrase before (refining a phrase keeps them on screen instead of flashing a skeleton).
   */
  | { status: 'loading'; query: string; previous: readonly Customer[] | null }
  | { status: 'empty'; query: string }
  | {
      status: 'results';
      query: string;
      customers: readonly Customer[];
      /** More than `limit` customers match: only the first `limit` are shown. */
      limited: boolean;
    }
  | { status: 'error'; query: string; error: ErrorMessage };

export interface CustomerSearchState {
  /** What the agent typed (personal data too: cleared with the rest). */
  input: string;
  result: CustomerSearchResult;
}

export interface CustomerSearchOptions {
  memory?: CustomerMemory;
  debounceMs?: number;
  limit?: number;
}

const IDLE: CustomerSearchResult = { status: 'idle' };
const CLEARED: CustomerSearchState = { input: '', result: IDLE };

/**
 * State of the customer search. Rules:
 * - the phrase is normalized (`normalizeSearchQuery`); shorter than {@link MIN_SEARCH_LENGTH} →
 *   `idle`, nothing sent; a change that keeps the normalized phrase (e.g. a trailing space) sends
 *   nothing new;
 * - a new phrase aborts the running request at once and goes out {@link SEARCH_DEBOUNCE_MS} after
 *   the last change; only the latest phrase's answer is ever shown;
 * - while a refined phrase loads, the results of the phrase before stay (`loading.previous`);
 * - one more customer than `limit` is asked for, so `limited` means more matches for sure;
 * - `retry()` repeats the failed phrase at once.
 */
export class CustomerSearchController extends CustomerController<CustomerSearchState> {
  private timer: ReturnType<typeof setTimeout> | null = null;
  private readonly debounceMs: number;
  private readonly limit: number;

  constructor(
    private readonly client: HttpClient,
    memory: CustomerMemory,
    options: { debounceMs?: number; limit?: number } = {},
  ) {
    super(memory, CLEARED);
    this.debounceMs = options.debounceMs ?? SEARCH_DEBOUNCE_MS;
    this.limit = options.limit ?? SEARCH_LIMIT;
  }

  setInput = (input: string): void => {
    const state = this.getSnapshot();
    const query = normalizeSearchQuery(input);
    if (query === activeQuery(state.result)) {
      this.setState({ ...state, input });
      return;
    }
    this.cancel();
    if (query.length < MIN_SEARCH_LENGTH) {
      this.setState({ input, result: IDLE });
      return;
    }
    this.setState({ input, result: { status: 'loading', query, previous: shownOf(state.result) } });
    if (this.attached) this.schedule(query);
  };

  retry = (): void => {
    const { result } = this.getSnapshot();
    if (result.status !== 'error') return;
    this.setState({
      ...this.getSnapshot(),
      result: { status: 'loading', query: result.query, previous: null },
    });
    this.search(result.query);
  };

  protected clearedState(): CustomerSearchState {
    return CLEARED;
  }

  protected resume(): void {
    const { result } = this.getSnapshot();
    if (result.status === 'loading' && !this.busy && this.timer === null) {
      this.schedule(result.query);
    }
  }

  protected override cancel(): void {
    if (this.timer !== null) clearTimeout(this.timer);
    this.timer = null;
    super.cancel();
  }

  private schedule(query: string): void {
    this.timer = setTimeout(() => {
      this.timer = null;
      this.search(query);
    }, this.debounceMs);
  }

  private search(query: string): void {
    if (!this.attached) return;
    this.run(
      async (signal, generation) => {
        // One more than shown: exactly `limit` matches is not "there may be more".
        const size = Math.min(this.limit + 1, MAX_SEARCH_SIZE);
        const received = await searchCustomers(this.client, query, { size, signal });
        const customers = received.slice(0, this.limit);
        this.memory.rememberPreviews(customers, generation);
        const limited = size > this.limit ? received.length > this.limit : received.length >= size;
        return { customers, limited };
      },
      ({ customers, limited }) =>
        this.setState({
          ...this.getSnapshot(),
          result:
            customers.length === 0
              ? { status: 'empty', query }
              : { status: 'results', query, customers, limited },
        }),
      (error) =>
        this.setState({ ...this.getSnapshot(), result: { status: 'error', query, error } }),
    );
  }
}

/** The customers on screen: the results, or the earlier results kept while refining. */
function shownOf(result: CustomerSearchResult): readonly Customer[] | null {
  if (result.status === 'results') return result.customers;
  if (result.status === 'loading') return result.previous;
  return null;
}

function activeQuery(result: CustomerSearchResult): string {
  return result.status === 'idle' ? '' : result.query;
}

/**
 * Customer search for the "Klienci" tab (MOB-008): `setInput` on every keystroke, `retry` after an
 * error. Data is memory only and disappears when the session ends ({@link CustomerMemory}).
 */
export function useCustomerSearch(client: HttpClient, options: CustomerSearchOptions = {}) {
  const { memory = customerMemory, debounceMs, limit } = options;
  const controller = useMemo(
    () => new CustomerSearchController(client, memory, { debounceMs, limit }),
    [client, memory, debounceMs, limit],
  );
  const state = useSyncExternalStore(
    controller.subscribe,
    controller.getSnapshot,
    controller.getSnapshot,
  );
  useEffect(() => controller.attach(), [controller]);
  return { ...state, setInput: controller.setInput, retry: controller.retry };
}
