import { Injectable } from '@angular/core';
import { Subject } from 'rxjs';

/** Page size of the e-mail thread / social message lists (shared with the resync probes). */
export const EMAIL_THREAD_PAGE_SIZE = 20;
export const SOCIAL_PAGE_SIZE = 20;

/** What an open e-mail card last showed: enough to probe its newest page without the card. */
export interface EmailThreadMark {
  channel: 'EMAIL';
  rootId: string;
  /** Page (oldest-first API) that holds the newest message shown. */
  newestPage: number;
  /** Id of the newest message shown. */
  lastId: string;
}

/** What an open social card last showed: id of its newest message. */
export interface SocialThreadMark {
  channel: 'SOCIAL';
  newestId: string;
}

export type ThreadMark = EmailThreadMark | SocialThreadMark;

/**
 * Link between the mounted e-mail/social card and the reconnect resync (FE-152). Dependency-free
 * on purpose (a card must not pull the WebSocket service in).
 *
 * - Cards publish "the newest message I showed" (`note`). Only the ACTIVE card is mounted, so for
 *   an inactive card this is the baseline against which the resync detects news without any
 *   server-side counter. A card that was never shown has no mark and is left alone (opening it
 *   loads the full thread anyway).
 * - The resync asks the mounted card to refresh through `refreshRequests$` (the card's own
 *   single-GET, serialised refresh, FE-153).
 * Memory only, emptied with the session.
 */
@Injectable({ providedIn: 'root' })
export class ContactThreadSyncStore {
  private readonly marks = new Map<string, ThreadMark>();
  private readonly refresh$ = new Subject<string>();

  /**
   * contactIds whose mounted card should refresh its thread now. A plain Subject on purpose: a
   * request emitted before a freshly mounted card subscribed (ngOnInit) is lost, which is benign,
   * because a mounting card loads the newest thread itself.
   */
  readonly refreshRequests$ = this.refresh$.asObservable();

  note(contactId: string, mark: ThreadMark): void {
    const known = this.marks.get(contactId);
    if (known && JSON.stringify(known) === JSON.stringify(mark)) return; // unchanged baseline
    this.marks.set(contactId, mark);
  }

  markOf(contactId: string): ThreadMark | undefined {
    return this.marks.get(contactId);
  }

  requestRefresh(contactId: string): void {
    this.refresh$.next(contactId);
  }

  /** Drops marks of contacts that no longer have a card. */
  prune(openContactIds: ReadonlySet<string>): void {
    for (const id of [...this.marks.keys()]) if (!openContactIds.has(id)) this.marks.delete(id);
  }

  clear(): void {
    this.marks.clear();
  }
}
