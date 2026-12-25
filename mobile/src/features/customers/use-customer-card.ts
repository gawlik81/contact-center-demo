import { useEffect, useMemo, useSyncExternalStore } from 'react';

import { HttpError, type HttpClient } from '@/services/api';
import { getCustomer, isCustomerId, type Customer } from '@/services/customers';
import type { ErrorMessage } from '@/shared/i18n/api-error-message';

import { CustomerController } from './controller-base';
import { customerMemory, type CustomerMemory } from './customer-memory';

export type CustomerCardState =
  /** No data: cleared at the end of the session. */
  | { status: 'idle' }
  /** `preview`: the customer as an earlier search listed it, to show before the answer. */
  | { status: 'loading'; preview: Customer | null }
  | {
      status: 'ready';
      customer: Customer;
      /** `reload()` is on its way; the card stays on screen. */
      refreshing: boolean;
      /** The last `reload()` failed: the card shown is the one loaded before. */
      refreshError: ErrorMessage | null;
    }
  /**
   * 404 (no such customer, another tenant's or anonymized), 403, 400 or an id that is not a
   * UUID: the agent cannot see this customer. Not retried.
   */
  | { status: 'notFound' }
  | { status: 'error'; error: ErrorMessage; preview: Customer | null };

/** Answers that mean "this customer is not there for you". */
function isNotFound(error: unknown): boolean {
  return error instanceof HttpError && [400, 403, 404].includes(error.status);
}

/** The customer card of one customer id (`GET /api/customers/{id}`), loaded on mount. */
export class CustomerCardController extends CustomerController<CustomerCardState> {
  constructor(
    private readonly client: HttpClient,
    memory: CustomerMemory,
    private readonly customerId: string,
  ) {
    super(
      memory,
      isCustomerId(customerId)
        ? { status: 'loading', preview: memory.preview(customerId) }
        : { status: 'notFound' },
    );
  }

  retry = (): void => {
    const state = this.getSnapshot();
    if (state.status !== 'error' && state.status !== 'idle') return;
    this.setState({
      status: 'loading',
      preview: state.status === 'error' ? state.preview : this.memory.preview(this.customerId),
    });
    this.load();
  };

  /** Pull-to-refresh: loads the card again, keeping the one on screen until the answer. */
  reload = (): void => {
    const state = this.getSnapshot();
    if (state.status !== 'ready') {
      this.retry();
      return;
    }
    if (state.refreshing) return;
    this.setState({ ...state, refreshing: true, refreshError: null });
    this.load();
  };

  protected clearedState(): CustomerCardState {
    return { status: 'idle' };
  }

  protected resume(): void {
    const state = this.getSnapshot();
    const waiting = state.status === 'loading' || (state.status === 'ready' && state.refreshing);
    if (waiting && !this.busy) this.load();
  }

  private load(): void {
    if (!this.attached) return;
    this.run(
      // "Not found" is a state of its own, not an error with a retry.
      (signal) => getCustomer(this.client, this.customerId, signal).catch(notFoundAsNull),
      (customer) =>
        this.setState(
          customer
            ? { status: 'ready', customer, refreshing: false, refreshError: null }
            : { status: 'notFound' },
        ),
      (error) => {
        const state = this.getSnapshot();
        if (state.status === 'ready') {
          this.setState({ ...state, refreshing: false, refreshError: error });
          return;
        }
        this.setState({
          status: 'error',
          error,
          preview: state.status === 'loading' ? state.preview : null,
        });
      },
    );
  }
}

function notFoundAsNull(error: unknown): null {
  if (isNotFound(error)) return null;
  throw error;
}

/**
 * Customer card (MOB-008). `customerId` comes from the route (an id only, never personal data).
 * Changing it starts a new card. Data is memory only ({@link CustomerMemory}).
 */
export function useCustomerCard(
  client: HttpClient,
  customerId: string,
  options: { memory?: CustomerMemory } = {},
) {
  const { memory = customerMemory } = options;
  const controller = useMemo(
    () => new CustomerCardController(client, memory, customerId),
    [client, memory, customerId],
  );
  const state = useSyncExternalStore(
    controller.subscribe,
    controller.getSnapshot,
    controller.getSnapshot,
  );
  useEffect(() => controller.attach(), [controller]);
  return { state, retry: controller.retry, reload: controller.reload };
}
