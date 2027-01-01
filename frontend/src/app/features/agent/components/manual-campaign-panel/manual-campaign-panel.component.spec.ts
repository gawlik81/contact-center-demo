import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TranslocoTestingModule } from '@jsverse/transloco';
import pl from '../../../../../../public/i18n/pl.json';
import { errorHandlerInterceptor } from '../../../../core/interceptors/error-handler.interceptor';
import { NotificationService } from '../../../../core/services/notification.service';
import { parseRetryAfterSeconds } from '../../../../shared/utils/manual-call-error.util';
import { ManualCampaignPanelComponent } from './manual-campaign-panel.component';

const GROUPS = [
  {
    campaignId: 'camp-1',
    campaignName: 'Kampania',
    records: [
      { recordId: 'rec-1', phone: '+48111222333', firstName: 'Jan', lastName: 'Kowalski' },
      { recordId: 'rec-2', phone: '+48444555666', firstName: null, lastName: null },
    ],
  },
];

describe('parseRetryAfterSeconds', () => {
  it('parses integer seconds', () => expect(parseRetryAfterSeconds('5')).toBe(5));
  it('defaults to 2 s when missing', () => {
    expect(parseRetryAfterSeconds(null)).toBe(2);
    expect(parseRetryAfterSeconds(undefined)).toBe(2);
  });
  it('defaults to 2 s for HTTP-date, garbage, zero and negative values', () => {
    expect(parseRetryAfterSeconds('Wed, 21 Oct 2026 07:28:00 GMT')).toBe(2);
    expect(parseRetryAfterSeconds('abc')).toBe(2);
    expect(parseRetryAfterSeconds('1.5')).toBe(2);
    expect(parseRetryAfterSeconds('0')).toBe(2);
    expect(parseRetryAfterSeconds('-3')).toBe(2);
  });
  it('clamps to 30 s', () => expect(parseRetryAfterSeconds('3600')).toBe(30));
});

describe('ManualCampaignPanelComponent dial errors (FE-180)', () => {
  let fixture: ComponentFixture<ManualCampaignPanelComponent>;
  let http: HttpTestingController;
  const notifications = {
    success: vi.fn(),
    error: vi.fn(),
    warning: vi.fn(),
    info: vi.fn(),
  };

  const callButtons = () =>
    Array.from(fixture.nativeElement.querySelectorAll('.btn-call')) as HTMLButtonElement[];
  const toastCount = () =>
    notifications.success.mock.calls.length +
    notifications.error.mock.calls.length +
    notifications.warning.mock.calls.length;

  async function setup(): Promise<void> {
    vi.useFakeTimers();
    await TestBed.configureTestingModule({
      imports: [
        ManualCampaignPanelComponent,
        TranslocoTestingModule.forRoot({
          langs: { pl },
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [
        provideHttpClient(withInterceptors([errorHandlerInterceptor])),
        provideHttpClientTesting(),
        { provide: NotificationService, useValue: notifications },
      ],
    }).compileComponents();
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(ManualCampaignPanelComponent);
    fixture.componentRef.setInput('agentStatus', 'AVAILABLE');
    fixture.detectChanges();
    await vi.advanceTimersByTimeAsync(0);
    http.expectOne('/api/dialer/manual/records').flush(GROUPS);
    fixture.detectChanges();
  }

  async function dialAndFail(
    status: number,
    body: object,
    headers: Record<string, string> = {},
  ): Promise<void> {
    callButtons()[0].click();
    http.expectOne('/api/dialer/manual/call').flush(body, { status, statusText: 'err', headers });
    await vi.advanceTimersByTimeAsync(0);
    fixture.detectChanges();
  }

  beforeEach(() => {
    Object.values(notifications).forEach((fn) => fn.mockReset());
  });

  afterEach(() => {
    vi.useRealTimers();
    TestBed.resetTestingModule();
  });

  it('503 AGENT_LOCK_TIMEOUT with Retry-After shows one toast and pauses dialing, then re-enables', async () => {
    await setup();
    await dialAndFail(503, { error: 'AGENT_LOCK_TIMEOUT' }, { 'Retry-After': '3' });

    expect(toastCount()).toBe(1);
    expect(notifications.warning).toHaveBeenCalledWith('System chwilowo zajęty, spróbuj za chwilę');
    expect(callButtons().every((b) => b.getAttribute('aria-disabled') === 'true')).toBe(true);
    expect(callButtons()[0].textContent).toContain('3 s');
    // Constant label during the pause (no per-second changes for screen readers).
    expect(callButtons()[0].getAttribute('aria-label')).toBe(
      'Wybieranie wstrzymane, spróbuj za chwilę (+48111222333)',
    );

    await vi.advanceTimersByTimeAsync(2000);
    fixture.detectChanges();
    expect(callButtons().every((b) => b.getAttribute('aria-disabled') === 'true')).toBe(true);
    expect(callButtons()[0].textContent).toContain('1 s');

    await vi.advanceTimersByTimeAsync(1000);
    fixture.detectChanges();
    expect(callButtons().every((b) => b.getAttribute('aria-disabled') === null)).toBe(true);
    http.expectNone('/api/dialer/manual/call'); // no automatic retry
    http.verify();
  });

  it('503 without Retry-After pauses for the default 2 s', async () => {
    await setup();
    await dialAndFail(503, { error: 'AGENT_LOCK_TIMEOUT' });
    expect(callButtons()[0].getAttribute('aria-disabled')).toBe('true');
    await vi.advanceTimersByTimeAsync(1999);
    fixture.detectChanges();
    expect(callButtons()[0].getAttribute('aria-disabled')).toBe('true');
    await vi.advanceTimersByTimeAsync(1);
    fixture.detectChanges();
    expect(callButtons()[0].getAttribute('aria-disabled')).toBeNull();
  });

  it('503 with an invalid Retry-After (HTTP-date) falls back to 2 s', async () => {
    await setup();
    await dialAndFail(
      503,
      { error: 'AGENT_LOCK_TIMEOUT' },
      { 'Retry-After': 'Wed, 21 Oct 2026 07:28:00 GMT' },
    );
    await vi.advanceTimersByTimeAsync(2000);
    fixture.detectChanges();
    expect(callButtons()[0].getAttribute('aria-disabled')).toBeNull();
    expect(toastCount()).toBe(1);
  });

  it('409 AGENT_BUSY shows its own message and does not refresh the list', async () => {
    await setup();
    await dialAndFail(409, { error: 'AGENT_BUSY', message: 'ignored text' });
    expect(toastCount()).toBe(1);
    expect(notifications.warning).toHaveBeenCalledWith(pl.agent.manualCampaign.callAgentBusy);
    http.expectNone('/api/dialer/manual/records');
  });

  // FE-225: the three codes of BE-360, each with one translated message and no server text.
  it('409 AGENT_LEG_FAILED shows its own message and refreshes the list', async () => {
    await setup();
    await dialAndFail(409, { error: 'AGENT_LEG_FAILED', detail: 'tekst serwera' });
    expect(toastCount()).toBe(1);
    expect(notifications.error).toHaveBeenCalledWith(pl.agent.manualCampaign.callAgentLegFailed);
    http.expectOne('/api/dialer/manual/records').flush(GROUPS);
  });

  it('409 NO_DIAL_TARGET (in `code`) shows its own message and keeps the list', async () => {
    await setup();
    await dialAndFail(409, { code: 'NO_DIAL_TARGET', detail: 'tekst serwera' });
    expect(toastCount()).toBe(1);
    expect(notifications.warning).toHaveBeenCalledWith(
      pl.agent.softphone.errors.answer.noDialTarget,
    );
    http.expectNone('/api/dialer/manual/records');
  });

  it('409 RECORD_UNAVAILABLE shows its own message and refreshes the list', async () => {
    await setup();
    await dialAndFail(409, { error: 'RECORD_UNAVAILABLE' });
    expect(toastCount()).toBe(1);
    expect(notifications.warning).toHaveBeenCalledWith(
      pl.agent.manualCampaign.callRecordUnavailable,
    );
    http.expectOne('/api/dialer/manual/records').flush(GROUPS);
  });

  it('409 without an error code keeps the generic handling with one toast', async () => {
    await setup();
    await dialAndFail(409, { message: 'Kampania nie jest uruchomiona' });
    expect(toastCount()).toBe(1);
    expect(notifications.error).toHaveBeenCalledWith('Kampania nie jest uruchomiona');
    expect(callButtons()[0].getAttribute('aria-disabled')).toBeNull();
  });

  it('other 5xx says the outcome is unknown (no retry invitation) and refreshes the list', async () => {
    await setup();
    await dialAndFail(500, {});
    expect(toastCount()).toBe(1);
    expect(notifications.error).toHaveBeenCalledWith(pl.agent.manualCampaign.callOutcomeUnknown);
    expect(callButtons()[0].getAttribute('aria-disabled')).toBeNull();
    http.expectOne('/api/dialer/manual/records').flush(GROUPS);
  });

  it('503 without the AGENT_LOCK_TIMEOUT code is treated as outcome unknown', async () => {
    await setup();
    await dialAndFail(503, {});
    expect(notifications.error).toHaveBeenCalledWith(pl.agent.manualCampaign.callOutcomeUnknown);
    expect(callButtons()[0].getAttribute('aria-disabled')).toBeNull();
    http.expectOne('/api/dialer/manual/records').flush(GROUPS);
  });

  it.each([
    [0, 'error', pl.common.errorNetwork],
    [403, 'error', pl.common.errorForbidden],
    [404, 'error', pl.agent.manualCampaign.callRecordNotFound],
  ])('status %i shows a single toast', async (status, level, text) => {
    await setup();
    await dialAndFail(status, {});
    expect(toastCount()).toBe(1);
    expect(notifications[level as 'error']).toHaveBeenCalledWith(text);
  });

  it('401 shows no toast (auth interceptor owns it)', async () => {
    await setup();
    await dialAndFail(401, {});
    expect(toastCount()).toBe(0);
  });

  it('a non-HTTP error shows the generic toast once', async () => {
    await setup();
    const component = fixture.componentInstance as unknown as {
      handleCallError(e: unknown): void;
    };
    component.handleCallError(new Error('boom'));
    expect(notifications.error).toHaveBeenCalledWith(pl.agent.manualCampaign.callError);
    expect(toastCount()).toBe(1);
  });

  it('ignores callRecord during the cooldown (aria-disabled button stays focusable)', async () => {
    await setup();
    await dialAndFail(503, { error: 'AGENT_LOCK_TIMEOUT' });
    const btn = callButtons()[0];
    expect(btn.disabled).toBe(false);
    expect(btn.getAttribute('aria-disabled')).toBe('true');
    btn.click();
    http.expectNone('/api/dialer/manual/call');
    http.verify();
  });

  it('clears the cooldown timer on destroy', async () => {
    await setup();
    await dialAndFail(503, { error: 'AGENT_LOCK_TIMEOUT' }, { 'Retry-After': '5' });
    fixture.destroy();
    expect(vi.getTimerCount()).toBe(0);
  });
});
