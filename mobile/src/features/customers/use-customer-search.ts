import { useEffect, useMemo, useSyncExternalStore } from 'react';

import type { HttpClient } from '@/services/api';
import {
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
  /** Waiting for the pause after typing, or for the answer. */
  | { status: 'loading'; query: string }
  | { status: 'empty'; query: string }
  | {
      status: 'results';
      query: string;
      customers: readonly Customer[];
      /** The server's cap was reached: there may be more matches (ask for a longer phrase). */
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
    this.setState({ input, result: { status: 'loading', query } });
    if (this.attached) this.schedule(query);
  };

  retry = (): void => {
    const { result } = this.getSnapshot();
    if (result.status !== 'error') return;
    this.setState({ ...this.getSnapshot(), result: { status: 'loading', query: result.query } });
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
        const customers = await searchCustomers(this.client, query, { size: this.limit, signal });
        this.memory.rememberPreviews(customers, generation);
        return customers;
      },
      (customers) =>
        this.setState({
          ...this.getSnapshot(),
          result:
            customers.length === 0
              ? { status: 'empty', query }
              : { status: 'results', query, customers, limited: customers.length >= this.limit },
        }),
      (error) =>
        this.setState({ ...this.getSnapshot(), result: { status: 'error', query, error } }),
    );
  }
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
