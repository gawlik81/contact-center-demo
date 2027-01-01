import { TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TranslocoTestingModule } from '@jsverse/transloco';
import de from '../../../../../../public/i18n/de.json';
import en from '../../../../../../public/i18n/en.json';
import pl from '../../../../../../public/i18n/pl.json';
import uk from '../../../../../../public/i18n/uk.json';
import { errorHandlerInterceptor } from '../../../../core/interceptors/error-handler.interceptor';
import { NotificationService } from '../../../../core/services/notification.service';
import { CustomerSummary } from '../../models/customer-search.model';
import { AgentCustomersTabComponent } from './agent-customers-tab.component';

const SERVER_TEXT = 'Polski tekst serwera';
const langs = { pl, en, de, uk };

describe('AgentCustomersTabComponent call errors (FE-225)', () => {
  const notifications = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() };
  const toasts = () => Object.values(notifications).flatMap((f) => f.mock.calls.map((c) => c[0]));

  async function call(lang: keyof typeof langs, status: number, body: object): Promise<void> {
    await TestBed.configureTestingModule({
      imports: [
        AgentCustomersTabComponent,
        TranslocoTestingModule.forRoot({
          langs,
          translocoConfig: { availableLangs: Object.keys(langs), defaultLang: lang },
          preloadLangs: true,
        }),
      ],
      providers: [
        provideHttpClient(withInterceptors([errorHandlerInterceptor])),
        provideHttpClientTesting(),
        { provide: NotificationService, useValue: notifications },
      ],
    }).compileComponents();
    const fixture = TestBed.createComponent(AgentCustomersTabComponent);
    fixture.detectChanges();
    (
      fixture.componentInstance as unknown as {
        onInitiateCall(e: { customer: CustomerSummary; phoneNumber: string }): void;
      }
    ).onInitiateCall({
      customer: { customerId: 'cu-1' } as CustomerSummary,
      phoneNumber: '+48000000000',
    });
    TestBed.inject(HttpTestingController)
      .expectOne('/api/telephony/calls/outbound')
      .flush(body, { status, statusText: 'err' });
  }

  beforeEach(() => vi.clearAllMocks());
  afterEach(() => TestBed.resetTestingModule());

  describe.each(Object.keys(langs) as (keyof typeof langs)[])('%s', (lang) => {
    const t = langs[lang].agent;

    it.each([
      [{ error: 'AGENT_BUSY' }, t.manualCampaign.callAgentBusy],
      [{ error: 'AGENT_LEG_FAILED' }, t.manualCampaign.callAgentLegFailed],
      [{ code: 'NO_DIAL_TARGET' }, t.softphone.errors.answer.noDialTarget],
    ])('409 %o: exactly one translated toast', async (code, expected) => {
      await call(lang, 409, { ...code, detail: SERVER_TEXT });
      expect(toasts()).toEqual([expected]);
    });
  });

  it.each([
    [0, en.agent.customers.callOutcomeUnknown],
    [403, en.common.errorForbidden],
    [404, en.agent.customers.callCustomerNotFound],
    [400, en.agent.customers.callError],
    [500, en.agent.customers.callOutcomeUnknown],
    [502, en.agent.customers.callOutcomeUnknown],
  ])('status %i: exactly one toast', async (status, expected) => {
    await call('en', status, { detail: SERVER_TEXT });
    expect(toasts()).toEqual([expected]);
  });

  it.each(['en', 'de', 'uk'] as const)(
    '%s: a generic 409 shows no Polish server text',
    async (l) => {
      await call(l, 409, { message: SERVER_TEXT, detail: SERVER_TEXT });
      expect(toasts()).toEqual([langs[l].agent.customers.callError]);
    },
  );

  it('401 is left to the auth interceptor', async () => {
    await call('en', 401, {});
    expect(toasts()).toEqual([]);
  });
});
