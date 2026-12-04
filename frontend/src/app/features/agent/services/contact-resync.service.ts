import { Injectable, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DestroyRef } from '@angular/core';
import {
  EMPTY,
  Observable,
  Subject,
  of,
  catchError,
  defer,
  from,
  map,
  mergeMap,
  switchMap,
  tap,
  timer,
} from 'rxjs';
import { PagedResponse } from '../../../core/models/paged-response.model';
import { WebSocketService } from '../../../core/services/websocket.service';
import { SocialMessagesPage } from '../models/social-message.model';
import { ContactTab } from '../models/contact-tab.model';
import { ContactTabStore } from './contact-tab.store';
import {
  ContactThreadSyncStore,
  EMAIL_THREAD_PAGE_SIZE,
  EmailThreadMark,
  SOCIAL_PAGE_SIZE,
  SocialThreadMark,
} from './contact-thread-sync.store';
import { EmailMessage, EmailService } from './email.service';
import { SocialContactService } from './social-contact.service';

/** At most this many tab requests run at once after a reconnect (bounded fan-out). */
export const RESYNC_MAX_CONCURRENCY = 3;
/** The resync starts after a random wait in [0, this): a fleet of agents does not hit the API at once. */
export const RESYNC_JITTER_MS = 1500;

/**
 * Resyncs the open e-mail / social cards after a real WebSocket RE-connect (FE-152).
 * CONTACT_MESSAGE_RECEIVED events from the outage are never replayed, so after the link is back:
 *
 * - the card in front of the agent (mounted) refreshes through its own silent refresh (the FE-153
 *   single-GET path, no skeleton, scroll behaviour as for a live message);
 * - every other card is probed with ONE silent GET of its newest page and compared with what it
 *   last showed (`ContactThreadSyncStore` marks). A newer INBOUND message sets UNREAD, exactly as
 *   a live event would (ContactTabStore.markUnread).
 *
 * Failures are swallowed (the desktop keeps working, the cards keep their content, no toast: the
 * requests are silent). A new reconnect cancels a run still in progress. Never runs on the first
 * connect (WebSocketService.onReconnect).
 *
 * Known limit: an inactive card that was never shown has no baseline and is not probed.
 */
@Injectable({ providedIn: 'root' })
export class ContactResyncService {
  private readonly ws = inject(WebSocketService);
  private readonly tabStore = inject(ContactTabStore);
  private readonly sync = inject(ContactThreadSyncStore);
  private readonly emailService = inject(EmailService);
  private readonly socialService = inject(SocialContactService);
  private readonly destroyRef = inject(DestroyRef);

  /** true = start a run, false = cancel the one in progress (jitter wait or probes). */
  private readonly command$ = new Subject<boolean>();

  /**
   * Root singleton, created once (the shell only injects it): the onReconnect callback is
   * registered exactly once, however often the shell is re-created.
   */
  constructor() {
    const unregister = this.ws.onReconnect(() => this.command$.next(true));
    this.destroyRef.onDestroy(unregister);
    this.command$
      .pipe(
        switchMap((start) =>
          start
            ? timer(Math.round(Math.random() * RESYNC_JITTER_MS)).pipe(
                switchMap(() => this.resyncAll()),
              )
            : EMPTY,
        ),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe();
  }

  /** Stops a run in progress (the shell is destroyed: logout). A later reconnect starts afresh. */
  cancel(): void {
    this.command$.next(false);
  }

  private resyncAll(): Observable<unknown> {
    const tabs = this.tabStore.tabs().filter((t) => t.type === 'EMAIL' || t.type === 'SOCIAL');
    this.sync.prune(new Set(this.tabStore.tabs().map((t) => t.contactId)));
    return from(tabs).pipe(
      mergeMap(
        (tab) => defer(() => this.resyncTab(tab.contactId)).pipe(catchError(() => EMPTY)),
        RESYNC_MAX_CONCURRENCY,
      ),
    );
  }

  private resyncTab(contactId: string): Observable<unknown> {
    // Re-read at processing time: the tab may have been closed or activated during the stagger.
    const tab = this.tabStore.tabs().find((t) => t.contactId === contactId);
    if (!tab) return EMPTY;
    if (tab.isActive && !this.tabStore.calendarOpen()) {
      this.sync.requestRefresh(contactId);
      return EMPTY;
    }
    return tab.type === 'EMAIL' ? this.probeEmail(tab) : this.probeSocial(tab);
  }

  private probeEmail(tab: ContactTab): Observable<unknown> {
    const mark = this.sync.markOf(tab.contactId);
    if (mark?.channel !== 'EMAIL') return EMPTY;
    return this.emailService
      .getThread(mark.rootId, mark.newestPage, EMAIL_THREAD_PAGE_SIZE, true)
      .pipe(
        switchMap((res) => {
          const grownTo = threadGrewToPage(mark, res);
          // The thread grew by at least a page: whether anything INBOUND arrived is only visible
          // on the newest page, so exactly ONE extra silent GET reads it. Bounded on purpose: with
          // a growth of several pages the intermediate ones are not read, so an INBOUND message
          // there (followed by only OUTBOUND ones) goes unnoticed. Rare, and opening the card
          // loads the thread anyway.
          if (grownTo === null) return of(hasNewInboundEmail(mark, res));
          return this.emailService
            .getThread(mark.rootId, grownTo, EMAIL_THREAD_PAGE_SIZE, true)
            .pipe(map((newest) => newest.content.some((m) => m.direction === 'INBOUND')));
        }),
        tap((news) => {
          if (news) this.tabStore.markUnread(tab.contactId, 'EMAIL');
        }),
      );
  }

  private probeSocial(tab: ContactTab): Observable<unknown> {
    const mark = this.sync.markOf(tab.contactId);
    if (mark?.channel !== 'SOCIAL') return EMPTY;
    return this.socialService.getMessages(tab.contactId, 0, SOCIAL_PAGE_SIZE, true).pipe(
      map((res) => hasNewInboundSocial(mark, res)),
      tap((news) => {
        if (news) this.tabStore.markUnread(tab.contactId, 'SOCIAL');
      }),
    );
  }
}

/** The newest page index when the thread grew by at least one page past the card's, else null. */
export function threadGrewToPage(
  mark: EmailThreadMark,
  res: PagedResponse<EmailMessage>,
): number | null {
  const lastPage = Math.max(0, res.totalPages - 1);
  return lastPage > mark.newestPage ? lastPage : null;
}

/**
 * Compares the page the card ended on with its last shown message (the thread API is oldest-first):
 * INBOUND messages after `lastId` are news; the agent's own reply from elsewhere is not "unread",
 * like the live event. A thread that grew a page is handled by the caller (threadGrewToPage).
 */
export function hasNewInboundEmail(
  mark: EmailThreadMark,
  res: PagedResponse<EmailMessage>,
): boolean {
  const lastPage = Math.max(0, res.totalPages - 1);
  if (lastPage !== mark.newestPage) return false;
  const idx = res.content.findIndex((m) => m.id === mark.lastId);
  if (idx >= 0) return res.content.slice(idx + 1).some((m) => m.direction === 'INBOUND');
  // The last shown message is not on the page (removed / moved): judge by the newest one.
  const newest = res.content.at(-1);
  return !!newest && newest.direction === 'INBOUND';
}

/** The social API is newest-first: everything before the last shown message is new. */
export function hasNewInboundSocial(mark: SocialThreadMark, res: SocialMessagesPage): boolean {
  const idx = res.content.findIndex((m) => m.messageId === mark.newestId);
  const newer = idx >= 0 ? res.content.slice(0, idx) : res.content;
  return newer.some((m) => m.direction === 'INBOUND');
}
