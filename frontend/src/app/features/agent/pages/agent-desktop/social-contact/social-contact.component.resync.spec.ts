import { TestBed } from '@angular/core/testing';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { Subject, of, throwError } from 'rxjs';

import { SocialContactComponent } from './social-contact.component';
import { SocialContactService } from '../../../services/social-contact.service';
import { ContactService } from '../../../services/contact.service';
import { ContactThreadSyncStore } from '../../../services/contact-thread-sync.store';
import { WebSocketService } from '../../../../../core/services/websocket.service';
import { SocialMessage } from '../../../models/social-message.model';

const msg = (messageId: string, sentAt: string): SocialMessage => ({
  messageId,
  platform: 'FACEBOOK',
  direction: 'INBOUND',
  content: 'tresc ' + messageId,
  attachments: [],
  sentAt,
  senderExternalId: 'x',
});
const page = (content: SocialMessage[]) => ({
  content,
  totalPages: 1,
  totalElements: content.length,
});

describe('SocialContactComponent reconnect resync (FE-152)', () => {
  let service: { getMessages: ReturnType<typeof vi.fn> };
  let sync: ContactThreadSyncStore;
  let events$: Subject<unknown>;

  beforeEach(async () => {
    events$ = new Subject();
    service = {
      getMessages: vi.fn().mockReturnValue(of(page([msg('s1', '2026-03-25T10:00:00Z')]))),
    };
    await TestBed.configureTestingModule({
      imports: [
        SocialContactComponent,
        TranslocoTestingModule.forRoot({
          langs: { pl: {} },
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [
        { provide: SocialContactService, useValue: service },
        { provide: ContactService, useValue: { acceptContact: vi.fn().mockReturnValue(of(null)) } },
        { provide: WebSocketService, useValue: { events$ } },
      ],
    }).compileComponents();
    sync = TestBed.inject(ContactThreadSyncStore);
    sync.clear();
  });

  const mount = () => {
    const f = TestBed.createComponent(SocialContactComponent);
    f.componentRef.setInput('contactId', 'c1');
    f.detectChanges();
    return f;
  };
  const inner = (f: ReturnType<typeof mount>) =>
    f.componentInstance as unknown as {
      messages: () => SocialMessage[];
      loading: () => boolean;
      error: () => string | null;
    };

  it('publishes the newest shown message as the baseline', () => {
    const f = mount();
    f.detectChanges();
    expect(sync.markOf('c1')).toEqual({ channel: 'SOCIAL', newestId: 's1' });
  });

  it('a resync request refreshes with ONE silent GET, no skeleton, and merges the news', () => {
    const f = mount();
    service.getMessages.mockClear();
    service.getMessages.mockReturnValue(
      of(page([msg('s2', '2026-03-25T10:05:00Z'), msg('s1', '2026-03-25T10:00:00Z')])),
    );
    sync.requestRefresh('c1');
    expect(service.getMessages).toHaveBeenCalledTimes(1);
    expect(service.getMessages).toHaveBeenCalledWith('c1', 0, 20, true);
    expect(inner(f).loading()).toBe(false);
    expect(
      inner(f)
        .messages()
        .map((m) => m.messageId),
    ).toEqual(['s1', 's2']);
  });

  it('a failing refresh keeps the messages and shows no error', () => {
    const f = mount();
    service.getMessages.mockReturnValue(throwError(() => new Error('500')));
    sync.requestRefresh('c1');
    expect(
      inner(f)
        .messages()
        .map((m) => m.messageId),
    ).toEqual(['s1']);
    expect(inner(f).error()).toBeNull();
  });

  it('a live event queued behind a silent resync refresh is loud; the flag then resets', () => {
    mount();
    const inFlight = new Subject<ReturnType<typeof page>>();
    service.getMessages.mockClear();
    service.getMessages.mockReturnValueOnce(inFlight);
    sync.requestRefresh('c1'); // silent, in flight
    events$.next({
      eventType: 'CONTACT_MESSAGE_RECEIVED',
      payload: { contactId: 'c1', channel: 'SOCIAL', messageId: 'x', receivedAt: 'y' },
    });
    expect(service.getMessages).toHaveBeenCalledTimes(1);
    expect(service.getMessages).toHaveBeenLastCalledWith('c1', 0, 20, true);
    inFlight.next(page([msg('s1', '2026-03-25T10:00:00Z')]));
    inFlight.complete();
    expect(service.getMessages).toHaveBeenCalledTimes(2);
    expect(service.getMessages).toHaveBeenLastCalledWith('c1', 0, 20); // loud
    sync.requestRefresh('c1');
    expect(service.getMessages).toHaveBeenLastCalledWith('c1', 0, 20, true); // reset
  });
});
