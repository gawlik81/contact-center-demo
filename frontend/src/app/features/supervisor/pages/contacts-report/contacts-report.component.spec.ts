import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, Router } from '@angular/router';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { of } from 'rxjs';
import pl from '../../../../../../public/i18n/pl.json';
import { ContactService } from '../../../agent/services/contact.service';
import { NotificationService } from '../../../../core/services/notification.service';
import { QueueService } from '../../services/queue.service';
import { ContactsReportComponent } from './contacts-report.component';

describe('ContactsReportComponent channel filter', () => {
  let fixture: ComponentFixture<ContactsReportComponent>;
  const getContacts = vi.fn();
  const navigate = vi.fn();
  const el = (): HTMLElement => fixture.nativeElement as HTMLElement;

  function create(queryParams: Record<string, string>): void {
    TestBed.configureTestingModule({
      imports: [
        TranslocoTestingModule.forRoot({
          langs: { pl } as never,
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [
        { provide: ContactService, useValue: { getContacts } },
        { provide: QueueService, useValue: { getQueues: () => of({ content: [] }) } },
        { provide: NotificationService, useValue: { error: vi.fn() } },
        { provide: Router, useValue: { navigate } },
        { provide: ActivatedRoute, useValue: { snapshot: { queryParams } } },
      ],
    });
    fixture = TestBed.createComponent(ContactsReportComponent);
    fixture.detectChanges();
  }

  beforeEach(() => {
    vi.clearAllMocks();
    getContacts.mockReturnValue(
      of({ content: [], totalElements: 0, totalPages: 0, page: 0, size: 25 }),
    );
  });

  it('offers only PHONE, EMAIL and SOCIAL besides "all"', () => {
    create({});
    const values = Array.from(el().querySelectorAll<HTMLOptionElement>('#channel option')).map(
      (o) => o.value,
    );
    expect(values).toEqual(['', 'PHONE', 'EMAIL', 'SOCIAL']);
  });

  it('sanitizes a stale ?channel=CHAT: no request param, URL cleaned', () => {
    create({ dateFrom: '2026-01-01', dateTo: '2026-01-31', channel: 'CHAT' });
    expect(getContacts.mock.calls[0][0].channel).toBeUndefined();
    expect((el().querySelector('#channel') as HTMLSelectElement).value).toBe('');
    expect(navigate).toHaveBeenCalledWith(
      [],
      expect.objectContaining({
        queryParams: { channel: null },
        queryParamsHandling: 'merge',
        replaceUrl: true,
      }),
    );
  });

  it('keeps a valid channel and does not rewrite the URL for it', () => {
    create({ dateFrom: '2026-01-01', dateTo: '2026-01-31', channel: 'SOCIAL' });
    expect(getContacts.mock.calls[0][0].channel).toBe('SOCIAL');
    expect(navigate).not.toHaveBeenCalledWith(
      [],
      expect.objectContaining({ queryParams: { channel: null } }),
    );
  });

  it('shows each SOCIAL_* sub-channel by name on the social badge, a bare SOCIAL as the family, PHONE as phone', () => {
    create({});
    const row = (channel: string) => ({
      contactId: channel,
      channel,
      status: 'COMPLETED',
      direction: 'INBOUND',
      startedAt: '2026-05-01T10:00:00Z',
      remoteAddress: 'x',
    });
    const cmp = fixture.componentInstance;
    cmp.rows.set([
      row('SOCIAL_WHATSAPP'),
      row('SOCIAL_FACEBOOK'),
      row('SOCIAL_INSTAGRAM'),
      row('SOCIAL'),
      row('PHONE'),
    ] as never);
    fixture.detectChanges();
    const badges = Array.from(el().querySelectorAll('.channel-badge'));
    expect(badges[0].classList.contains('channel-badge--social')).toBe(true);
    expect(badges[0].textContent?.trim()).toBe('WhatsApp');
    expect(badges[0].getAttribute('aria-label')).toBe('Kanał: WhatsApp');
    expect(badges[1].textContent?.trim()).toBe('Facebook');
    expect(badges[2].textContent?.trim()).toBe('Instagram');
    expect(badges[3].textContent?.trim()).toBe('Social Media');
    expect(badges[3].classList.contains('channel-badge--social')).toBe(true);
    expect(badges[4].classList.contains('channel-badge--phone')).toBe(true);
    expect(badges[4].textContent?.trim()).toBe('Telefon');
  });
});
