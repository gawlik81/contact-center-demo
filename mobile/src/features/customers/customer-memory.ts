import { sessionCleanup } from '@/services/auth/session';
import type { Customer } from '@/services/customers';

/** Something that holds customer data and drops it on {@link CustomerMemory.clear}. */
export interface CustomerDataHolder {
  /** Drops the data, cancels its requests and timers; must not throw. */
  clearData(): void;
}

/** Most customers of earlier searches kept for the card's first frame. */
const PREVIEW_LIMIT = 100;

/**
 * Where customer data lives (MOB-008, R36-05): in memory only, never in SecureStore, AsyncStorage
 * or files, and gone when the session ends.
 *
 * `clear()` runs as a session cleanup task (`sessionCleanup`, run by the SessionManager on every
 * session end: sign-out, refused refresh, role or `MOBILE_APP_DISABLED` notice). It bumps the
 * generation, so an answer of a request started before cannot bring data back (the signed-in
 * client does not reject a successful answer that arrives after the session ended; holders check
 * {@link isCurrent} before they keep anything), drops the previews and tells every attached holder
 * (the hooks' controllers) to drop its data and abort its requests.
 */
export class CustomerMemory {
  private generation = 0;
  private readonly holders = new Set<CustomerDataHolder>();
  /** Customers of earlier search results by id, oldest first (a Map keeps insertion order). */
  private readonly previews = new Map<string, Customer>();

  getGeneration(): number {
    return this.generation;
  }

  /** True while no clear happened since `generation` was read. */
  isCurrent(generation: number): boolean {
    return generation === this.generation;
  }

  /** Registers a holder until the returned function is called. */
  attach(holder: CustomerDataHolder): () => void {
    this.holders.add(holder);
    return () => {
      this.holders.delete(holder);
    };
  }

  /**
   * Keeps search results so a card can show the name before `GET /api/customers/{id}` answers;
   * `generation` is the one read when the request started (a late answer is ignored).
   */
  rememberPreviews(customers: readonly Customer[], generation: number): void {
    if (!this.isCurrent(generation)) return;
    for (const customer of customers) {
      this.previews.delete(customer.customerId);
      this.previews.set(customer.customerId, customer);
    }
    for (const id of this.previews.keys()) {
      if (this.previews.size <= PREVIEW_LIMIT) break;
      this.previews.delete(id);
    }
  }

  preview(customerId: string): Customer | null {
    return this.previews.get(customerId) ?? null;
  }

  /** Drops all customer data held in memory; requests in flight cannot bring it back. */
  clear(): void {
    this.generation++;
    this.previews.clear();
    for (const holder of [...this.holders]) {
      try {
        holder.clearData();
      } catch {
        // One holder must not keep the others' data; nothing is logged (may hold PII).
      }
    }
  }
}

/** The app's customer memory, wiped on every session end. */
export const customerMemory = new CustomerMemory();

sessionCleanup.register(() => customerMemory.clear());
