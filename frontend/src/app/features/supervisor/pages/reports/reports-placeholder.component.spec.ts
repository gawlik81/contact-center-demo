import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, Router } from '@angular/router';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { of } from 'rxjs';
import pl from '../../../../../../public/i18n/pl.json';
import { NotificationService } from '../../../../core/services/notification.service';
import { ReportsService } from '../../services/reports.service';
import { UserService } from '../../services/user.service';
import { ReportsComponent } from './reports-placeholder.component';

describe('ReportsComponent channel filter', () => {
  let fixture: ComponentFixture<ReportsComponent>;
  const getAgentReport = vi.fn();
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
        { provide: ReportsService, useValue: { getAgentReport } },
        { provide: UserService, useValue: { getUsers: () => of({ content: [] }) } },
        { provide: NotificationService, useValue: { error: vi.fn() } },
        { provide: Router, useValue: { navigate } },
        { provide: ActivatedRoute, useValue: { snapshot: { queryParams } } },
      ],
    });
    fixture = TestBed.createComponent(ReportsComponent);
    fixture.detectChanges();
  }

  beforeEach(() => {
    vi.clearAllMocks();
    getAgentReport.mockReturnValue(
      of({ content: [], totalElements: 0, totalPages: 0, page: 0, size: 20 }),
    );
  });

  it('offers only PHONE, EMAIL and SOCIAL besides "all", with translated labels', () => {
    create({});
    const opts = Array.from(el().querySelectorAll<HTMLOptionElement>('#channel option'));
    expect(opts.map((o) => o.value)).toEqual(['', 'PHONE', 'EMAIL', 'SOCIAL']);
    expect(opts.slice(1).map((o) => o.textContent?.trim())).toEqual([
      'Telefon',
      'Email',
      'Social Media',
    ]);
  });

  it('sanitizes ?channel=CALL: no request param, URL cleaned', () => {
    create({ dateFrom: '2026-01-01', dateTo: '2026-01-31', channel: 'CALL' });
    expect(getAgentReport.mock.calls[0][0].channel).toBeUndefined();
    expect(navigate).toHaveBeenCalledWith(
      [],
      expect.objectContaining({
        queryParams: { channel: null },
        queryParamsHandling: 'merge',
        replaceUrl: true,
      }),
    );
  });

  it('maps row channels to family class, translated label and aria-label', () => {
    create({});
    const row = (channel: string) => ({
      agentId: 'a',
      agentName: 'A',
      date: '2026-05-01',
      contactsCount: 1,
      avgHandleTimeSeconds: 1,
      avgWaitTimeSeconds: 1,
      firstContactResolution: 1,
      channel,
    });
    fixture.componentInstance.rows.set([row('SOCIAL_WHATSAPP'), row('SOCIAL'), row('PHONE')]);
    fixture.detectChanges();
    const badges = Array.from(el().querySelectorAll('.channel-badge'));
    expect(badges[0].classList.contains('channel-badge--social')).toBe(true);
    expect(badges[0].textContent?.trim()).toBe('WhatsApp');
    expect(badges[0].getAttribute('aria-label')).toBe('Kanał: WhatsApp');
    expect(badges[1].classList.contains('channel-badge--social')).toBe(true);
    expect(badges[1].textContent?.trim()).toBe('Social Media');
    expect(badges[2].classList.contains('channel-badge--call')).toBe(true);
    expect(badges[2].textContent?.trim()).toBe('Telefon');
  });

  it('has no redundant aria-label on the channel select', () => {
    create({});
    expect(el().querySelector('#channel')?.hasAttribute('aria-label')).toBe(false);
  });
});
