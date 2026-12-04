import { TestBed } from '@angular/core/testing';
import { HttpClient } from '@angular/common/http';
import { NEVER, Observable, of, throwError } from 'rxjs';
import { WebSocketService } from '../../../core/services/websocket.service';
import { ContactType } from '../models/contact-tab.model';
import { EmailMessage, EmailService } from './email.service';
import { SocialContactService } from './social-contact.service';
import { SocialMessage } from '../models/social-message.model';
import { ContactTabStore } from './contact-tab.store';
import { ContactThreadSyncStore } from './contact-thread-sync.store';
import {
  ContactResyncService,
  RESYNC_JITTER_MS,
  RESYNC_MAX_CONCURRENCY,
  hasNewInboundEmail,
  hasNewInboundSocial,
  threadGrewToPage,
} from './contact-resync.service';

const email = (id: string, direction: 'INBOUND' | 'OUTBOUND' = 'INBOUND'): EmailMessage =>
  ({ id, direction }) as EmailMessage;
const emailPage = (content: EmailMessage[], totalPages = 1) =>
  ({ content, totalPages, page: 0, size: 20, totalElements: content.length }) as never;
const social = (messageId: string, direction: 'INBOUND' | 'OUTBOUND' = 'INBOUND') =>
  ({ messageId, direction }) as SocialMessage;
const socialPage = (content: SocialMessage[]) => ({ content, totalPages: 1, totalElements: 1 });

describe('ContactResyncService (FE-152)', () => {
  let reconnect: () => void;
  let store: ContactTabStore;
  let sync: ContactThreadSyncStore;
  let emailService: { getThread: ReturnType<typeof vi.fn> };
  let socialService: { getMessages: ReturnType<typeof vi.fn> };
  let refreshed: string[];

  const open = (id: string, type: ContactType) =>
    store.openTab({
      id: 'tab-' + id,
      type,
      contactId: id,
      customerName: id,
      customerIdentifier: id,
      status: 'ACTIVE',
      startedAt: new Date(),
    });
  const run = async () => {
    reconnect();
    await vi.advanceTimersByTimeAsync(RESYNC_JITTER_MS);
  };

  beforeEach(() => {
    vi.useFakeTimers();
    vi.spyOn(Math, 'random').mockReturnValue(0.5); // deterministic jitter
    emailService = { getThread: vi.fn().mockReturnValue(of(emailPage([email('e1')]))) };
    socialService = { getMessages: vi.fn().mockReturnValue(of(socialPage([social('s1')]))) };
    TestBed.configureTestingModule({
      providers: [
        {
          provide: WebSocketService,
          useValue: {
            events$: NEVER,
            onReconnect: vi.fn((cb: () => void) => {
              reconnect = cb;
              return () => undefined;
            }),
          },
        },
        { provide: HttpClient, useValue: { post: () => of(null) } },
        { provide: EmailService, useValue: emailService },
        { provide: SocialContactService, useValue: socialService },
      ],
    });
    store = TestBed.inject(ContactTabStore);
    store.reset();
    sync = TestBed.inject(ContactThreadSyncStore);
    sync.clear();
    refreshed = [];
    sync.refreshRequests$.subscribe((id) => refreshed.push(id));
    TestBed.inject(ContactResyncService);
  });

  afterEach(() => {
    vi.restoreAllMocks();
    vi.useRealTimers();
  });

  const emailMark = (id: string) =>
    sync.note(id, { channel: 'EMAIL', rootId: 'root-' + id, newestPage: 0, lastId: 'e1' });
  const socialMark = (id: string) => sync.note(id, { channel: 'SOCIAL', newestId: 's1' });

  it('asks the ACTIVE card to refresh, one request, and sets no UNREAD on it', async () => {
    open('a', 'EMAIL');
    emailMark('a');
    await run();
    expect(refreshed).toEqual(['a']);
    expect(emailService.getThread).not.toHaveBeenCalled(); // the card does the GET itself
    expect(store.unreadContactIds().size).toBe(0);
  });

  it('flags an INACTIVE e-mail tab with a new inbound message (one GET) and keeps the rest', async () => {
    open('a', 'EMAIL');
    open('b', 'EMAIL');
    open('c', 'EMAIL');
    emailMark('b');
    emailMark('c');
    emailService.getThread.mockImplementation((root: string) =>
      of(emailPage(root === 'root-b' ? [email('e1'), email('e2')] : [email('e1')])),
    );
    await run();
    expect(emailService.getThread).toHaveBeenCalledTimes(2);
    expect(emailService.getThread).toHaveBeenCalledWith('root-b', 0, 20, true);
    expect([...store.unreadContactIds()]).toEqual(['b']);
  });

  it('flags an INACTIVE social tab with a new inbound message, not for an outbound one', async () => {
    open('a', 'EMAIL');
    open('s', 'SOCIAL');
    open('t', 'SOCIAL');
    socialMark('s');
    socialMark('t');
    socialService.getMessages.mockImplementation((id: string) =>
      of(
        socialPage(
          id === 's' ? [social('s2'), social('s1')] : [social('s2', 'OUTBOUND'), social('s1')],
        ),
      ),
    );
    await run();
    expect(socialService.getMessages).toHaveBeenCalledWith('s', 0, 20, true);
    expect([...store.unreadContactIds()]).toEqual(['s']);
  });

  it('sets no UNREAD when nothing new arrived', async () => {
    open('a', 'EMAIL');
    open('b', 'EMAIL');
    open('s', 'SOCIAL');
    emailMark('b');
    socialMark('s');
    await run();
    expect(emailService.getThread).toHaveBeenCalledTimes(1);
    expect(socialService.getMessages).toHaveBeenCalledTimes(1);
    expect(store.unreadContactIds().size).toBe(0);
  });

  it('an error of one probe is swallowed: the others still run, nothing is flagged by it', async () => {
    open('a', 'EMAIL');
    open('b', 'EMAIL');
    open('c', 'EMAIL');
    emailMark('b');
    emailMark('c');
    emailService.getThread.mockImplementation((root: string) =>
      root === 'root-b'
        ? throwError(() => new Error('500'))
        : of(emailPage([email('e1'), email('e2')])),
    );
    await run();
    expect(emailService.getThread).toHaveBeenCalledTimes(2);
    expect([...store.unreadContactIds()]).toEqual(['c']);
  });

  it('skips an inactive tab that was never shown (no baseline, no request)', async () => {
    open('a', 'EMAIL');
    open('b', 'EMAIL');
    await run();
    expect(emailService.getThread).not.toHaveBeenCalled();
  });

  it('a tab covered by the calendar counts as inactive: probed, not asked to refresh', async () => {
    open('a', 'EMAIL');
    emailMark('a');
    store.calendarOpen.set(true);
    emailService.getThread.mockReturnValue(of(emailPage([email('e1'), email('e2')])));
    await run();
    expect(refreshed).toEqual([]);
    expect([...store.unreadContactIds()]).toEqual(['a']);
  });

  it('does nothing before the first RE-connect and ignores PHONE tabs', async () => {
    open('p', 'PHONE');
    open('b', 'EMAIL');
    emailMark('b');
    await vi.advanceTimersByTimeAsync(RESYNC_JITTER_MS * 2);
    expect(emailService.getThread).not.toHaveBeenCalled();
    await run();
    expect(emailService.getThread).toHaveBeenCalledTimes(1); // only the e-mail tab
  });

  it('runs at most RESYNC_MAX_CONCURRENCY probes at once', async () => {
    // The layout allows only a few cards; the bound is a safeguard, so fake a longer strip.
    const strip = Array.from({ length: 6 }, (_, i) => ({
      id: 'tab-x' + i,
      type: 'EMAIL',
      contactId: 'x' + i,
      isActive: false,
    }));
    vi.spyOn(store, 'tabs').mockReturnValue(strip as never);
    let inFlight = 0;
    let peak = 0;
    const gate: (() => void)[] = [];
    emailService.getThread.mockImplementation(
      () =>
        new Observable((o) => {
          inFlight++;
          peak = Math.max(peak, inFlight);
          gate.push(() => {
            inFlight--;
            o.next(emailPage([email('e1')]));
            o.complete();
          });
        }),
    );
    for (let i = 0; i < 6; i++) emailMark('x' + i);
    await run();
    expect(peak).toBe(RESYNC_MAX_CONCURRENCY);
    while (gate.length) gate.shift()!();
    expect(emailService.getThread).toHaveBeenCalledTimes(6);
  });

  it('a second reconnect cancels the run in progress (one request per tab, not two)', async () => {
    open('a', 'EMAIL');
    open('b', 'EMAIL');
    emailMark('b');
    vi.mocked(Math.random).mockReturnValue(0.9); // jitter 1350 ms
    reconnect();
    await vi.advanceTimersByTimeAsync(10); // still in the jitter wait
    await run();
    expect(emailService.getThread).toHaveBeenCalledTimes(1);
  });

  it('thread grew by a page with an INBOUND message: UNREAD, exactly one extra GET', async () => {
    open('a', 'EMAIL');
    open('b', 'EMAIL');
    emailMark('b');
    emailService.getThread.mockImplementation((_r: string, p: number) =>
      of(emailPage(p === 0 ? [email('e1')] : [email('e9', 'OUTBOUND'), email('e10')], 2)),
    );
    await run();
    expect(emailService.getThread).toHaveBeenCalledTimes(2);
    expect(emailService.getThread).toHaveBeenLastCalledWith('root-b', 1, 20, true);
    expect([...store.unreadContactIds()]).toEqual(['b']);
  });

  it('thread grew by a page with only OUTBOUND messages: no UNREAD', async () => {
    open('a', 'EMAIL');
    open('b', 'EMAIL');
    emailMark('b');
    emailService.getThread.mockImplementation((_r: string, p: number) =>
      of(emailPage(p === 0 ? [email('e1')] : [email('e9', 'OUTBOUND')], 2)),
    );
    await run();
    expect(emailService.getThread).toHaveBeenCalledTimes(2);
    expect(store.unreadContactIds().size).toBe(0);
  });

  it('makes no extra GET when the thread did not grow a page', async () => {
    open('a', 'EMAIL');
    open('b', 'EMAIL');
    emailMark('b');
    await run();
    expect(emailService.getThread).toHaveBeenCalledTimes(1);
  });

  it('cancel() stops a run in the jitter wait; a later reconnect works again', async () => {
    open('a', 'EMAIL');
    open('b', 'EMAIL');
    emailMark('b');
    vi.mocked(Math.random).mockReturnValue(0.9);
    reconnect();
    await vi.advanceTimersByTimeAsync(10);
    TestBed.inject(ContactResyncService).cancel();
    await vi.advanceTimersByTimeAsync(RESYNC_JITTER_MS);
    expect(emailService.getThread).not.toHaveBeenCalled();
    await run();
    expect(emailService.getThread).toHaveBeenCalledTimes(1);
  });

  it('registers the reconnect callback once, however often it is injected', () => {
    TestBed.inject(ContactResyncService);
    TestBed.inject(ContactResyncService);
    const ws = TestBed.inject(WebSocketService) as unknown as {
      onReconnect: ReturnType<typeof vi.fn>;
    };
    expect(ws.onReconnect).toHaveBeenCalledTimes(1);
  });
});

describe('news detection (R1: no server counter)', () => {
  const mark = { channel: 'EMAIL', rootId: 'r', newestPage: 0, lastId: 'e1' } as const;
  it('email: a shrunk thread is not news; grown is reported by threadGrewToPage', () => {
    expect(hasNewInboundEmail({ ...mark, newestPage: 2 }, emailPage([email('e1')], 1))).toBe(false);
    expect(threadGrewToPage(mark, emailPage([email('e1')], 3))).toBe(2);
    expect(threadGrewToPage(mark, emailPage([email('e1')], 1))).toBeNull();
  });
  it('email: last shown message gone from the page is judged by the newest one', () => {
    expect(hasNewInboundEmail(mark, emailPage([email('x'), email('y')]))).toBe(true);
    expect(hasNewInboundEmail(mark, emailPage([email('x'), email('y', 'OUTBOUND')]))).toBe(false);
  });
  it('social: an unknown newest id makes the whole page new', () => {
    expect(
      hasNewInboundSocial({ channel: 'SOCIAL', newestId: 'zz' }, socialPage([social('a')])),
    ).toBe(true);
  });
});
