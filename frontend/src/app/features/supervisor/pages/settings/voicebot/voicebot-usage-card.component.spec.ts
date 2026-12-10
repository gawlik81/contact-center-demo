import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { Subject, of, throwError } from 'rxjs';
import pl from '../../../../../../../public/i18n/pl.json';
import { VoicebotConfigService, VoicebotUsage } from '../../../services/voicebot-config.service';
import {
  USAGE_MAX_BACKOFF_MS,
  USAGE_POLL_MS,
  VoicebotUsageCardComponent,
} from './voicebot-usage-card.component';

function usage(over: Partial<VoicebotUsage> = {}): VoicebotUsage {
  return {
    available: true,
    platformEnabled: true,
    configured: true,
    enabled: true,
    activeCalls: 2,
    maxConcurrentCalls: 5,
    effectiveMaxConcurrentCalls: 5,
    globalCeilingReached: false,
    skippedToday: 1,
    skippedLast7Days: 7,
    ...over,
  };
}

describe('VoicebotUsageCardComponent', () => {
  let fixture: ComponentFixture<VoicebotUsageCardComponent>;
  let getUsage: ReturnType<typeof vi.fn>;
  let visibility: DocumentVisibilityState;

  const q = (sel: string) => (fixture.nativeElement as HTMLElement).querySelector(sel);
  const tick = async (ms: number) => {
    await vi.advanceTimersByTimeAsync(ms);
    fixture.detectChanges();
  };
  const setVisibility = (value: DocumentVisibilityState) => {
    visibility = value;
    document.dispatchEvent(new Event('visibilitychange'));
    fixture.detectChanges();
  };

  beforeEach(async () => {
    vi.useFakeTimers();
    visibility = 'visible';
    Object.defineProperty(document, 'visibilityState', {
      configurable: true,
      get: () => visibility,
    });
    getUsage = vi.fn().mockReturnValue(of(usage()));
    await TestBed.configureTestingModule({
      imports: [
        VoicebotUsageCardComponent,
        TranslocoTestingModule.forRoot({
          langs: { pl },
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [{ provide: VoicebotConfigService, useValue: { getUsage } }],
    }).compileComponents();
  });

  afterEach(() => {
    fixture?.destroy();
    Reflect.deleteProperty(document, 'visibilityState');
    vi.useRealTimers();
  });

  function create(allowed = true): void {
    fixture = TestBed.createComponent(VoicebotUsageCardComponent);
    fixture.componentRef.setInput('allowed', allowed);
    fixture.detectChanges();
  }

  it('shows the values and the limit', () => {
    create();
    expect(q('[data-testid="vb-usage-active"]')!.textContent).toContain('2 z 5');
    expect(q('[data-testid="vb-usage-today"]')!.textContent).toContain('1');
    expect(q('[data-testid="vb-usage-week"]')!.textContent).toContain('7');
    expect(q('[data-testid="vb-usage-provider"]')).toBeNull();
  });

  it.each([
    [{ maxConcurrentCalls: null, effectiveMaxConcurrentCalls: null }, 'Bez limitu organizacji'],
    [{ maxConcurrentCalls: 0, effectiveMaxConcurrentCalls: 0 }, 'wstrzymany'],
    [{ configured: false, maxConcurrentCalls: null }, 'Brak konfiguracji'],
  ])('describes the limit %o', (over, text) => {
    getUsage.mockReturnValue(of(usage(over)));
    create();
    expect(q('[data-testid="vb-usage-active"]')!.textContent).toContain(text);
  });

  it('marks the ElevenLabs count as indicative and warns about the platform ceiling', () => {
    getUsage.mockReturnValue(of(usage({ providerLiveCount: 0, globalCeilingReached: true })));
    create();
    expect(q('[data-testid="vb-usage-provider"]')!.textContent).toContain('Orientacyjnie');
    expect(q('[data-testid="vb-usage-ceiling"]')).not.toBeNull();
  });

  it('available=false shows a neutral message and no numbers', () => {
    getUsage.mockReturnValue(of(usage({ available: false, activeCalls: null })));
    create();
    expect(q('[data-testid="vb-usage-unavailable"]')).not.toBeNull();
    expect(q('[data-testid="vb-usage-active"]')).toBeNull();
  });

  it('polls while visible, stops while hidden and resumes at once when stale', async () => {
    create();
    await tick(USAGE_POLL_MS);
    expect(getUsage).toHaveBeenCalledTimes(2);
    setVisibility('hidden');
    await tick(USAGE_POLL_MS * 10);
    expect(getUsage).toHaveBeenCalledTimes(2);
    setVisibility('visible');
    await tick(0);
    expect(getUsage).toHaveBeenCalledTimes(3);
  });

  it('does not call the API from a tab opened in the background', async () => {
    visibility = 'hidden';
    create();
    await tick(USAGE_POLL_MS * 3);
    expect(getUsage).not.toHaveBeenCalled();
    setVisibility('visible');
    await tick(0);
    expect(getUsage).toHaveBeenCalledTimes(1);
  });

  it('leaves no timer, request or listener behind when destroyed', async () => {
    const pending = new Subject<VoicebotUsage>();
    getUsage.mockReturnValue(pending);
    create();
    fixture.destroy();
    expect(pending.observed).toBe(false);
    setVisibility('visible');
    await vi.advanceTimersByTimeAsync(USAGE_MAX_BACKOFF_MS);
    expect(getUsage).toHaveBeenCalledTimes(1);
  });

  it('never overlaps requests', async () => {
    const pending = new Subject<VoicebotUsage>();
    getUsage.mockReturnValue(pending);
    create();
    fixture.componentInstance.refresh();
    setVisibility('visible');
    await tick(5000);
    expect(getUsage).toHaveBeenCalledTimes(1);
  });

  it('backs off after errors, keeps the last data and recovers on manual refresh', async () => {
    create();
    getUsage.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    await tick(USAGE_POLL_MS);
    expect(q('[data-testid="vb-usage-stale"]')).not.toBeNull();
    expect(q('[data-testid="vb-usage-active"]')!.textContent).toContain('2 z 5');
    await tick(USAGE_POLL_MS);
    expect(getUsage).toHaveBeenCalledTimes(2);
    await tick(USAGE_POLL_MS);
    expect(getUsage).toHaveBeenCalledTimes(3);
    getUsage.mockReturnValue(of(usage()));
    fixture.componentInstance.refresh();
    await tick(0);
    expect(q('[data-testid="vb-usage-stale"]')).toBeNull();
  });

  it('after a 401 waits the longest interval, even across tab switches', async () => {
    getUsage.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 401 })));
    create();
    expect(q('[data-testid="vb-usage-error"]')).not.toBeNull();
    setVisibility('hidden');
    setVisibility('visible');
    await tick(USAGE_MAX_BACKOFF_MS - 1000);
    expect(getUsage).toHaveBeenCalledTimes(1);
    await tick(1000);
    expect(getUsage).toHaveBeenCalledTimes(2);
  });

  it('calls nothing without the permission', async () => {
    create(false);
    fixture.componentInstance.refresh();
    await tick(USAGE_POLL_MS * 3);
    expect(getUsage).not.toHaveBeenCalled();
  });

  it('shows no spinner for a background poll and answers a click made during it', async () => {
    create();
    const pending = new Subject<VoicebotUsage>();
    getUsage.mockReturnValue(pending);
    await tick(USAGE_POLL_MS);
    expect(q('.spinner')).toBeNull();
    (q('[data-testid="vb-usage-refresh"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(q('.spinner')).not.toBeNull();
    pending.next(usage());
    fixture.detectChanges();
    expect(q('.spinner')).toBeNull();
    expect(q('[role="status"].sr-only')!.textContent).toContain('Odświeżono');
    expect(getUsage).toHaveBeenCalledTimes(2);
  });

  it('announces a manual refresh but not a background poll', async () => {
    create();
    await tick(USAGE_POLL_MS);
    expect(q('[role="status"].sr-only')!.textContent!.trim()).toBe('');
    fixture.componentInstance.refresh();
    fixture.detectChanges();
    expect(q('[role="status"].sr-only')!.textContent).toContain('Odświeżono');
  });

  it('a new refreshKey cancels the running request and reads at once', () => {
    const pending = new Subject<VoicebotUsage>();
    getUsage.mockReturnValueOnce(pending);
    create();
    fixture.componentRef.setInput('refreshKey', '2:true');
    fixture.detectChanges();
    expect(pending.observed).toBe(false);
    expect(getUsage).toHaveBeenCalledTimes(2);
    expect(q('[data-testid="vb-usage-active"]')!.textContent).toContain('2 z 5');
  });

  it('losing the permission clears the data and stops polling', async () => {
    create();
    fixture.componentRef.setInput('allowed', false);
    fixture.detectChanges();
    expect(q('[data-testid="vb-usage-active"]')).toBeNull();
    expect(q('[data-testid="vb-usage-disabled"]')).not.toBeNull();
    await tick(USAGE_MAX_BACKOFF_MS);
    expect(getUsage).toHaveBeenCalledTimes(1);
  });

  it('gives up on a request after 10 s', async () => {
    const pending = new Subject<VoicebotUsage>();
    getUsage.mockReturnValue(pending);
    create();
    await tick(10_000);
    expect(pending.observed).toBe(false);
    expect(q('[data-testid="vb-usage-error"]')).not.toBeNull();
  });

  it('never backs off beyond the cap', async () => {
    getUsage.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    create();
    // 30 + 60 + 120 + 240 s of growing waits, then the cap.
    await tick(450_000);
    expect(getUsage).toHaveBeenCalledTimes(5);
    await tick(USAGE_MAX_BACKOFF_MS);
    expect(getUsage).toHaveBeenCalledTimes(6);
    await tick(USAGE_MAX_BACKOFF_MS);
    expect(getUsage).toHaveBeenCalledTimes(7);
  });
});
