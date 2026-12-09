import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { Observable, Subject, of, throwError } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import de from '../../../../../../public/i18n/de.json';
import en from '../../../../../../public/i18n/en.json';
import pl from '../../../../../../public/i18n/pl.json';
import uk from '../../../../../../public/i18n/uk.json';
import { ContactEventResponse } from '../../../../core/models/contact.model';
import { ContactService } from '../../services/contact.service';
import {
  LOADING_DELAY_MS,
  REQUEST_TIMEOUT_MS,
  VoicebotContextComponent,
} from './voicebot-context.component';
import { toVoicebotContext } from './voicebot-context.model';

const REASON = 'Klient prosi o rozmowę z konsultantem.';
const SUMMARY = 'Klient dzwoni w sprawie zamówienia.\nProsi o konsultanta.';
const DATA = { data: '2026-12-15', kwota: '1249,50 zł', numer_zamowienia: '1234' };

function stage(
  metadata: Record<string, unknown>,
  startedAt = '2026-12-08T10:00:00Z',
): ContactEventResponse {
  return {
    eventId: startedAt,
    stage: 'VOICEBOT',
    startedAt,
    endedAt: null,
    durationSeconds: null,
    metadata: { bot_provider: 'ELEVENLABS', ...metadata } as Record<string, string>,
  };
}

function handoff(overrides: Record<string, unknown> = {}): ContactEventResponse {
  return stage({
    handoff_reason: REASON,
    handoff_summary: SUMMARY,
    collected_data: DATA,
    ...overrides,
  });
}

describe('toVoicebotContext', () => {
  it('maps the handoff data, humanising the keys', () => {
    expect(toVoicebotContext([handoff()])).toEqual({
      kind: 'handoff',
      reason: REASON,
      summary: SUMMARY,
      fields: [
        { key: 'data', label: 'Data', value: '2026-12-15' },
        { key: 'kwota', label: 'Kwota', value: '1249,50 zł' },
        { key: 'numer_zamowienia', label: 'Numer zamowienia', value: '1234' },
      ],
    });
  });

  it('takes the latest stage by startedAt, whatever the order of the response', () => {
    const result = toVoicebotContext([
      stage({ handoff_reason: 'new' }, '2026-12-08T11:00:00Z'),
      stage({ handoff_reason: 'old' }, '2026-12-08T10:00:00Z'),
    ]);
    expect(result).toMatchObject({ reason: 'new' });
  });

  it('ignores other stages, other providers and stages without handoff or fallback', () => {
    expect(
      toVoicebotContext([
        { ...handoff(), stage: 'IVR' },
        stage({ bot_provider: 'MOCK', handoff_reason: 'x' }),
        stage({ outcome: 'COMPLETED_BY_BOT' }),
        stage({}),
      ]),
    ).toBeNull();
  });

  it('reports a fallback without handoff data', () => {
    expect(toVoicebotContext([stage({ outcome: 'FALLBACK' })])).toEqual({ kind: 'fallback' });
  });

  it.each([null, undefined, 'text', ['a'], 5])('tolerates collected_data = %s', (value) => {
    expect(toVoicebotContext([handoff({ collected_data: value })])).toMatchObject({ fields: [] });
  });

  it('skips empty and nested values, keeps numbers', () => {
    const result = toVoicebotContext([
      handoff({ collected_data: { a: '', b: { c: 1 }, d: null, e: 7 } }),
    ]);
    expect(result).toMatchObject({ fields: [{ key: 'e', value: '7' }] });
  });
});

describe('VoicebotContextComponent', () => {
  let getContactEvents: ReturnType<
    typeof vi.fn<(id: string, o?: unknown) => Observable<ContactEventResponse[]>>
  >;
  let fixture: ComponentFixture<VoicebotContextComponent>;

  beforeEach(() => {
    getContactEvents = vi.fn(() => of([handoff()]));
  });

  afterEach(() => vi.useRealTimers());

  function render(contactId: string | null = 'c-1', lang = 'pl'): HTMLElement {
    TestBed.configureTestingModule({
      imports: [
        VoicebotContextComponent,
        TranslocoTestingModule.forRoot({
          langs: { pl, en, de, uk } as never,
          translocoConfig: { availableLangs: [lang], defaultLang: lang },
          preloadLangs: true,
        }),
      ],
      providers: [{ provide: ContactService, useValue: { getContactEvents } }],
    });
    fixture = TestBed.createComponent(VoicebotContextComponent);
    fixture.componentRef.setInput('contactId', contactId);
    fixture.detectChanges();
    TestBed.tick();
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  function refresh(): void {
    TestBed.tick();
    fixture.detectChanges();
  }

  const isHidden = (el: HTMLElement) => el.classList.contains('voicebot-context--empty');

  it('shows reason, summary and collected data, fetching without the global toast', () => {
    const el = render();
    expect(getContactEvents).toHaveBeenCalledWith('c-1', { silent: true });
    expect(isHidden(el)).toBe(false);
    expect(el.querySelector('.vbc__reason')?.textContent).toBe(REASON);
    expect(el.querySelector('.vbc__summary')?.textContent).toBe(SUMMARY);
    expect([...el.querySelectorAll('dt')].map((n) => n.textContent)).toEqual([
      'Data',
      'Kwota',
      'Numer zamowienia',
    ]);
    expect(el.querySelectorAll('dd')[1].textContent).toBe('1249,50 zł');
    expect(el.querySelector('.vbc__body')?.getAttribute('tabindex')).toBe('0');
  });

  it('renders bot strings as text, never as markup', () => {
    const payload = '<img src=x onerror=alert(1)>';
    getContactEvents.mockReturnValue(
      of([
        handoff({
          handoff_reason: payload,
          handoff_summary: payload,
          collected_data: { [payload]: payload },
        }),
      ]),
    );
    const el = render();
    expect(el.querySelector('img')).toBeNull();
    expect(el.querySelector('.vbc__reason')?.textContent).toBe(payload);
    expect(el.querySelector('dd')?.textContent).toBe(payload);
  });

  it('says so when the handoff carries nothing', () => {
    getContactEvents.mockReturnValue(
      of([handoff({ handoff_reason: '', handoff_summary: '', collected_data: {} })]),
    );
    const el = render();
    expect(el.textContent).toContain(pl.agent.voicebotContext.noDetails);
    expect(el.querySelector('h4')).toBeNull();
  });

  it('explains a fallback without summary', () => {
    getContactEvents.mockReturnValue(of([stage({ outcome: 'FALLBACK' })]));
    expect(render().textContent).toContain(pl.agent.voicebotContext.fallback);
  });

  it.each([
    ['en', en],
    ['de', de],
    ['uk', uk],
  ])('translates the labels (%s)', (lang, dict) => {
    const el = render('c-1', lang);
    expect(el.querySelector('h3')?.textContent).toBe(dict.agent.voicebotContext.title);
  });

  it('renders nothing for a contact without a bot stage', () => {
    getContactEvents.mockReturnValue(of([]));
    const el = render();
    expect(isHidden(el)).toBe(true);
    expect(el.textContent?.trim()).toBe('');
  });

  it('does not fetch without a contact id', () => {
    const el = render(null);
    expect(getContactEvents).not.toHaveBeenCalled();
    expect(isHidden(el)).toBe(true);
  });

  it('shows the loading row only when the request is slow', async () => {
    vi.useFakeTimers();
    getContactEvents.mockReturnValue(new Subject<ContactEventResponse[]>());
    const el = render();
    expect(isHidden(el)).toBe(true);
    await vi.advanceTimersByTimeAsync(LOADING_DELAY_MS);
    refresh();
    expect(el.textContent).toContain(pl.agent.voicebotContext.loading);
  });

  it('turns a request that never answers into a retryable error', async () => {
    vi.useFakeTimers();
    getContactEvents.mockReturnValue(new Subject<ContactEventResponse[]>());
    const el = render();
    await vi.advanceTimersByTimeAsync(REQUEST_TIMEOUT_MS);
    refresh();
    expect(el.querySelector('.vbc__retry')).not.toBeNull();
  });

  it('retries once at a time and shows the content afterwards', () => {
    const second = new Subject<ContactEventResponse[]>();
    getContactEvents
      .mockReturnValueOnce(throwError(() => new HttpErrorResponse({ status: 500 })))
      .mockReturnValue(second);
    const el = render();
    const button = el.querySelector<HTMLButtonElement>('.vbc__retry')!;
    button.click();
    refresh();
    expect(button.isConnected).toBe(true);
    expect(button.getAttribute('aria-disabled')).toBe('true');
    button.click();
    refresh();
    expect(getContactEvents).toHaveBeenCalledTimes(2);

    second.next([handoff()]);
    refresh();
    expect(el.querySelector('.vbc__reason')?.textContent).toBe(REASON);
  });

  it.each([403, 404, 409])('stays hidden on %s (a retry cannot help)', (status) => {
    getContactEvents.mockReturnValue(throwError(() => new HttpErrorResponse({ status })));
    expect(isHidden(render())).toBe(true);
  });

  it('cancels the previous request and never shows another contact', () => {
    const first = new Subject<ContactEventResponse[]>();
    const second = new Subject<ContactEventResponse[]>();
    getContactEvents.mockImplementation((id) => (id === 'c-1' ? first : second));
    const el = render();

    fixture.componentRef.setInput('contactId', 'c-2');
    refresh();
    expect(first.observed).toBe(false);
    first.next([handoff({ handoff_reason: 'contact one' })]);
    refresh();
    expect(el.textContent).not.toContain('contact one');

    second.next([handoff({ handoff_reason: 'contact two' })]);
    refresh();
    expect(el.querySelector('.vbc__reason')?.textContent).toBe('contact two');
  });

  it('drops the shown context as soon as the contact changes', () => {
    getContactEvents.mockImplementation((id) =>
      id === 'c-1' ? of([handoff()]) : new Subject<ContactEventResponse[]>(),
    );
    const el = render();
    fixture.componentRef.setInput('contactId', 'c-2');
    fixture.detectChanges();
    expect(el.textContent).not.toContain(REASON);
  });
});
