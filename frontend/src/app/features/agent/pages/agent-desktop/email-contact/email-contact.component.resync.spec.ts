import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { Subject, of, throwError } from 'rxjs';

import { EmailContactComponent } from './email-contact.component';
import { EmailService, EmailMessage } from '../../../services/email.service';
import { ContactThreadSyncStore } from '../../../services/contact-thread-sync.store';
import { WebSocketService } from '../../../../../core/services/websocket.service';

const message = (id: string): EmailMessage => ({
  id,
  messageIdHeader: '<' + id + '>',
  threadRootMessageId: 'root-1',
  fromAddress: 'k@example.com',
  toAddresses: [],
  ccAddresses: [],
  subject: 'Temat',
  bodyHtml: '<p>tresc ' + id + '</p>',
  direction: 'INBOUND',
  createdAt: '2026-11-04T09:00:00Z',
});
const page = (content: EmailMessage[]) => ({
  content,
  page: 0,
  size: 20,
  totalElements: content.length,
  totalPages: 1,
  first: true,
  last: true,
});

describe('EmailContactComponent reconnect resync (FE-152)', () => {
  let emailService: Record<string, ReturnType<typeof vi.fn>>;
  let sync: ContactThreadSyncStore;
  let events$: Subject<unknown>;

  beforeEach(async () => {
    events$ = new Subject();
    emailService = {
      getMessage: vi.fn().mockReturnValue(of(message('m1'))),
      getThread: vi.fn().mockReturnValue(of(page([message('m1')]))),
      getTemplates: vi.fn().mockReturnValue(of(page([]))),
    };
    await TestBed.configureTestingModule({
      imports: [
        EmailContactComponent,
        TranslocoTestingModule.forRoot({
          langs: { pl: {} },
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: EmailService, useValue: emailService },
        { provide: WebSocketService, useValue: { events$ } },
      ],
    }).compileComponents();
    sync = TestBed.inject(ContactThreadSyncStore);
    sync.clear();
  });

  const mount = () => {
    const f = TestBed.createComponent(EmailContactComponent);
    f.componentRef.setInput('contactId', 'm1');
    f.detectChanges();
    return f;
  };
  const inner = (f: ReturnType<typeof mount>) =>
    f.componentInstance as unknown as {
      thread: () => EmailMessage[];
      loading: () => boolean;
      error: () => string | null;
    };

  it('publishes the newest shown message as the baseline for the resync', () => {
    const f = mount();
    f.detectChanges();
    expect(sync.markOf('m1')).toEqual({
      channel: 'EMAIL',
      rootId: 'root-1',
      newestPage: 0,
      lastId: 'm1',
    });
  });

  it('a resync request refreshes with ONE silent GET, no skeleton, keeps content and adds news', () => {
    const f = mount();
    emailService['getThread'].mockClear();
    emailService['getThread'].mockReturnValue(of(page([message('m1'), message('m2')])));
    sync.requestRefresh('m1');
    expect(emailService['getThread']).toHaveBeenCalledTimes(1);
    expect(emailService['getThread']).toHaveBeenCalledWith('root-1', 0, 20, true);
    expect(inner(f).loading()).toBe(false);
    expect(
      inner(f)
        .thread()
        .map((m) => m.id),
    ).toEqual(['m1', 'm2']);
  });

  it('ignores a request for another contact', () => {
    mount();
    emailService['getThread'].mockClear();
    sync.requestRefresh('other');
    expect(emailService['getThread']).not.toHaveBeenCalled();
  });

  it('a failing refresh keeps the thread and shows no error', () => {
    const f = mount();
    emailService['getThread'].mockReturnValue(throwError(() => new Error('500')));
    sync.requestRefresh('m1');
    expect(
      inner(f)
        .thread()
        .map((m) => m.id),
    ).toEqual(['m1']);
    expect(inner(f).error()).toBeNull();
  });

  it('a live event queued behind a silent resync refresh is loud; the flag then resets', () => {
    mount();
    const inFlight = new Subject<ReturnType<typeof page>>();
    emailService['getThread'].mockClear();
    emailService['getThread'].mockReturnValueOnce(inFlight);
    sync.requestRefresh('m1'); // silent, in flight
    events$.next({
      eventType: 'CONTACT_MESSAGE_RECEIVED',
      payload: { contactId: 'm1', channel: 'EMAIL', messageId: 'x', receivedAt: 'y' },
    });
    expect(emailService['getThread']).toHaveBeenCalledTimes(1);
    expect(emailService['getThread']).toHaveBeenLastCalledWith('root-1', 0, 20, true);
    inFlight.next(page([message('m1')]));
    inFlight.complete();
    expect(emailService['getThread']).toHaveBeenCalledTimes(2);
    expect(emailService['getThread']).toHaveBeenLastCalledWith('root-1', 0, 20); // loud
    sync.requestRefresh('m1');
    expect(emailService['getThread']).toHaveBeenLastCalledWith('root-1', 0, 20, true); // reset
  });
});
