import { TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TranslocoService, TranslocoTestingModule } from '@jsverse/transloco';
import { of } from 'rxjs';
import pl from '../../../../../../../public/i18n/pl.json';
import { errorHandlerInterceptor } from '../../../../../core/interceptors/error-handler.interceptor';
import { AuthService } from '../../../../../core/services/auth.service';
import { NotificationService } from '../../../../../core/services/notification.service';
import { Campaign, CampaignContact } from '../../../models/campaign.model';
import { CampaignService } from '../../../services/campaign.service';
import { CampaignContactsComponent } from './campaign-contacts.component';

const CONTACT = { recordId: 'rec-1', phone: '+48111222333' } as CampaignContact;

describe('CampaignContactsComponent manual call errors (FE-180)', () => {
  let http: HttpTestingController;
  let component: CampaignContactsComponent;
  const notifications = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() };
  const getCampaignContacts = vi.fn();

  const toastCount = () =>
    notifications.success.mock.calls.length +
    notifications.error.mock.calls.length +
    notifications.warning.mock.calls.length;

  function fail(status: number, body: object, headers: Record<string, string> = {}): void {
    component.callRecord(CONTACT);
    http.expectOne('/api/dialer/manual/call').flush(body, { status, statusText: 'err', headers });
  }

  beforeEach(async () => {
    Object.values(notifications).forEach((fn) => fn.mockReset());
    getCampaignContacts
      .mockReset()
      .mockReturnValue(of({ content: [], totalElements: 0, totalPages: 0, page: 0, size: 50 }));
    await TestBed.configureTestingModule({
      imports: [
        CampaignContactsComponent,
        TranslocoTestingModule.forRoot({
          langs: { pl },
          preloadLangs: true,
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [
        provideHttpClient(withInterceptors([errorHandlerInterceptor])),
        provideHttpClientTesting(),
        { provide: NotificationService, useValue: notifications },
        { provide: CampaignService, useValue: { getCampaignContacts } },
        { provide: AuthService, useValue: { currentRole: () => 'SUPERVISOR' } },
      ],
    }).compileComponents();
    TestBed.inject(TranslocoService).setActiveLang('pl');
    http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(CampaignContactsComponent);
    fixture.componentRef.setInput('campaign', {
      campaignId: 'camp-1',
      dialerType: 'MANUAL',
    } as Campaign);
    component = fixture.componentInstance;
  });

  afterEach(() => http.verify());

  it('503 AGENT_LOCK_TIMEOUT shows one "system busy" message', () => {
    fail(503, { error: 'AGENT_LOCK_TIMEOUT' }, { 'Retry-After': '2' });
    expect(toastCount()).toBe(1);
    expect(notifications.warning).toHaveBeenCalledWith(pl.agent.manualCampaign.callSystemBusy);
  });

  it('409 AGENT_BUSY and RECORD_UNAVAILABLE have their own message', () => {
    fail(409, { error: 'AGENT_BUSY' });
    expect(notifications.warning).toHaveBeenLastCalledWith(pl.agent.manualCampaign.callAgentBusy);
    fail(409, { error: 'RECORD_UNAVAILABLE' });
    expect(notifications.warning).toHaveBeenLastCalledWith(
      pl.agent.manualCampaign.callRecordUnavailable,
    );
    expect(getCampaignContacts).toHaveBeenCalledTimes(1); // list reloaded for RECORD_UNAVAILABLE
    expect(toastCount()).toBe(2);
  });

  it('generic 409 falls back from an empty message to detail', () => {
    fail(409, { message: '  ', detail: 'Kampania nie jest uruchomiona' });
    expect(toastCount()).toBe(1);
    expect(notifications.error).toHaveBeenCalledWith('Kampania nie jest uruchomiona');
  });

  it.each([
    [0, pl.common.errorNetwork],
    [403, pl.common.errorForbidden],
    [404, pl.agent.manualCampaign.callRecordNotFound],
    [500, pl.agent.manualCampaign.callOutcomeUnknown],
  ])('status %i shows a single toast', (status, text) => {
    fail(status, {});
    expect(toastCount()).toBe(1);
    expect(notifications.error).toHaveBeenCalledWith(text);
  });

  it('401 shows no toast', () => {
    fail(401, {});
    expect(toastCount()).toBe(0);
  });
});
