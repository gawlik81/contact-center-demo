import { RequestAbortedError } from '@/services/api';
import { IncompleteSessionError, NoSessionError, SessionEndedError } from '@/services/auth';
import { describeApiError, type ErrorMessage } from '@/shared/i18n/api-error-message';

import type { CustomerDataHolder, CustomerMemory } from './customer-memory';

/**
 * Errors a customer screen shows nothing for: the request was aborted (newer query, screen left,
 * data cleared), or the session ended / is not there (the session screen already changed).
 */
export function isSilentFailure(error: unknown): boolean {
  return (
    error instanceof RequestAbortedError ||
    error instanceof SessionEndedError ||
    error instanceof NoSessionError ||
    error instanceof IncompleteSessionError
  );
}

/** Message of a failed customer request (generic API wording). */
export function loadFailure(error: unknown): ErrorMessage {
  return describeApiError(error);
}

/**
 * Plain state container of a customer hook: `getSnapshot` / `subscribe` for
 * useSyncExternalStore, request bookkeeping and the link to the {@link CustomerMemory}.
 *
 * A request belongs to one `epoch`: `clearData()` and `detach()` end the epoch and abort the
 * request, so its answer is never applied. The memory's generation is checked as well (a clear
 * while detached).
 */
export abstract class CustomerController<S> implements CustomerDataHolder {
  private state: S;
  private readonly listeners = new Set<() => void>();
  private detachFromMemory: (() => void) | null = null;
  private epoch = 0;
  private request: AbortController | null = null;
  /** Memory generation the current data belongs to. */
  private generation: number;

  protected constructor(
    protected readonly memory: CustomerMemory,
    initial: S,
  ) {
    this.state = initial;
    this.generation = memory.getGeneration();
  }

  getSnapshot = (): S => this.state;

  subscribe = (listener: () => void): (() => void) => {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  };

  /** Mount: registers with the memory and resumes interrupted work. Returns the detach. */
  attach(): () => void {
    if (!this.detachFromMemory) {
      this.detachFromMemory = this.memory.attach(this);
      if (!this.memory.isCurrent(this.generation)) this.clearData();
      this.resume();
    }
    return () => this.detach();
  }

  clearData(): void {
    this.cancel();
    this.generation = this.memory.getGeneration();
    this.setState(this.clearedState());
  }

  /** State after {@link clearData}: no customer data at all. */
  protected abstract clearedState(): S;

  /** Restarts work that a detach interrupted (e.g. a StrictMode remount). */
  protected abstract resume(): void;

  protected get attached(): boolean {
    return this.detachFromMemory !== null;
  }

  protected get busy(): boolean {
    return this.request !== null;
  }

  protected setState(next: S): void {
    if (next === this.state) return;
    this.state = next;
    for (const listener of [...this.listeners]) listener();
  }

  /** Aborts the running request (its answer is dropped). */
  protected cancel(): void {
    this.epoch++;
    this.request?.abort();
    this.request = null;
  }

  /**
   * Runs one request (aborting the previous one). `apply` and `fail` run only while it is still
   * the current request of the same memory generation; silent failures are dropped.
   */
  protected run<T>(
    load: (signal: AbortSignal, generation: number) => Promise<T>,
    apply: (value: T) => void,
    fail: (message: ErrorMessage) => void,
  ): void {
    this.cancel();
    const epoch = this.epoch;
    const generation = this.memory.getGeneration();
    const controller = new AbortController();
    this.request = controller;
    const current = () => epoch === this.epoch && this.memory.isCurrent(generation);
    load(controller.signal, generation).then(
      (value) => {
        if (!current()) return;
        this.request = null;
        apply(value);
      },
      (error: unknown) => {
        if (!current()) return;
        this.request = null;
        if (!isSilentFailure(error)) fail(loadFailure(error));
      },
    );
  }

  private detach(): void {
    this.detachFromMemory?.();
    this.detachFromMemory = null;
    this.cancel();
  }
}
