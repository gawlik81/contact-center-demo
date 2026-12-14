import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { Observable, Subject, of, throwError } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import de from '../../../../../../public/i18n/de.json';
import en from '../../../../../../public/i18n/en.json';
import pl from '../../../../../../public/i18n/pl.json';
import uk from '../../../../../../public/i18n/uk.json';
import { ContactEventResponse, HandoverDataResponse } from '../../../../core/models/contact.model';
import { WebSocketService } from '../../../../core/services/websocket.service';
import { WsEvent } from '../../models/ws-event.model';
import { ContactService } from '../../services/contact.service';
import { SoftphoneService } from '../../services/softphone.service';
import {
  ANNOUNCE_DELAY_MS,
  LOADING_DELAY_MS,
  REQUEST_TIMEOUT_MS,
  VoicebotContextComponent,
} from './voicebot-context.component';
import { toHandoverContext, toVoicebotContext } from './voicebot-context.model';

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

function stored(overrides: Partial<HandoverDataResponse> = {}): HandoverDataResponse {
  return {
    contactId: 'c-1',
    reason: 'Reklamacja',
    summary: 'Paczka nie dotarła.',
    ivrVariables: { customer_no: 'K-100' },
    botVariables: { Order_No: 'Z-7' },
    capturedAt: '2026-12-14T10:00:00Z',
    updatedAt: '2026-12-14T10:00:00Z',
    ...overrides,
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
        { key: 'data', value: '2026-12-15' },
        { key: 'kwota', value: '1249,50 zł' },
        { key: 'numer_zamowienia', value: '1234' },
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

describe('toHandoverContext', () => {
  it('is null when neither source has anything', () => {
    expect(toHandoverContext(null, null)).toBeNull();
    const empty = stored({ reason: null, summary: ' ', ivrVariables: {}, botVariables: {} });
    expect(toHandoverContext(null, empty)).toBeNull();
  });

  it('prefers the stored data and merges bot variables with collected data by name', () => {
    const bot = toVoicebotContext([handoff({ collected_data: { order_no: 'old', extra: 'x' } })]);
    expect(toHandoverContext(bot, stored())).toEqual({
      reason: 'Reklamacja',
      summary: 'Paczka nie dotarła.',
      ivrFields: [{ key: 'customer_no', value: 'K-100' }],
      botFields: [
        { key: 'Order_No', value: 'Z-7' },
        { key: 'extra', value: 'x' },
      ],
      fallback: false,
    });
  });
});

describe('VoicebotContextComponent', () => {
  let getContactEvents: ReturnType<
    typeof vi.fn<(id: string, o?: unknown) => Observable<ContactEventResponse[]>>
  >;
  let getHandoverData: ReturnType<
    typeof vi.fn<(id: string) => Observable<HandoverDataResponse | null>>
  >;
  let wsEvents: Subject<WsEvent>;
  let answered: Subject<string>;
  let fixture: ComponentFixture<VoicebotContextComponent>;

  beforeEach(() => {
    getContactEvents = vi.fn(() => of([handoff()]));
    getHandoverData = vi.fn(() => of(null));
    wsEvents = new Subject<WsEvent>();
    answered = new Subject<string>();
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
      providers: [
        { provide: ContactService, useValue: { getContactEvents, getHandoverData } },
        { provide: WebSocketService, useValue: { events$: wsEvents } },
        { provide: SoftphoneService, useValue: { answered$: answered } },
      ],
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
      'data',
      'kwota',
      'numer_zamowienia',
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

    second.complete();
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

    second.complete();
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

  describe('stored handover data (FE-198)', () => {
    const http = (status: number) => throwError(() => new HttpErrorResponse({ status }));
    const names = (el: HTMLElement) => [...el.querySelectorAll('dt')].map((n) => n.textContent);
    const assigned = (contactId: string) =>
      wsEvents.next({ eventType: 'CONTACT_ASSIGNED', payload: { contactId } } as WsEvent);

    beforeEach(() => getContactEvents.mockReturnValue(of([])));

    it('shows IVR and bot variables with their names as they are, without a bot stage', () => {
      getHandoverData.mockReturnValue(of(stored()));
      const el = render();
      expect(names(el)).toEqual(['customer_no', 'Order_No']);
      expect(el.textContent).toContain(pl.agent.voicebotContext.dataIvr);
      expect(el.textContent).toContain(pl.agent.voicebotContext.dataBot);
      expect(el.querySelector('.vbc__summary')?.textContent).toBe('Paczka nie dotarła.');
    });

    it('hides empty fields', () => {
      getHandoverData.mockReturnValue(
        of(stored({ reason: null, summary: undefined, ivrVariables: { a: '' } })),
      );
      const el = render();
      expect(names(el)).toEqual(['Order_No']);
      expect(el.querySelector('.vbc__reason, .vbc__summary')).toBeNull();
    });

    it.each([403, 404])('stays hidden on %s', (status) => {
      getHandoverData.mockReturnValue(http(status));
      expect(isHidden(render())).toBe(true);
    });

    it('keeps the bot context when this request fails and offers a retry', () => {
      getContactEvents.mockReturnValue(of([handoff()]));
      getHandoverData.mockReturnValueOnce(http(500)).mockReturnValue(of(stored()));
      const el = render();
      expect(el.querySelector('.vbc__reason')?.textContent).toBe(REASON);
      el.querySelector<HTMLButtonElement>('.vbc__retry')!.click();
      refresh();
      expect(el.querySelector('.vbc__reason')?.textContent).toBe('Reklamacja');
      expect(el.querySelector('.vbc__retry')).toBeNull();
    });

    it('asks again when the offered contact becomes assigned', () => {
      getHandoverData.mockReturnValueOnce(http(403)).mockReturnValue(of(stored()));
      const el = render();
      assigned('other');
      refresh();
      expect(getHandoverData).toHaveBeenCalledTimes(1);
      assigned('c-1');
      refresh();
      expect(names(el)).toContain('customer_no');
    });

    it('does not take shown data away when a refresh fails', () => {
      getHandoverData.mockReturnValueOnce(of(stored())).mockReturnValue(http(500));
      const el = render();
      assigned('c-1');
      refresh();
      expect(names(el)).toContain('customer_no');
      expect(el.textContent).toContain(pl.agent.voicebotContext.partialError);
    });

    it('never shows the data of the previous contact', () => {
      const late = new Subject<HandoverDataResponse>();
      getHandoverData.mockImplementation((id) => (id === 'c-1' ? of(stored()) : late));
      const el = render();
      fixture.componentRef.setInput('contactId', 'c-2');
      refresh();
      expect(el.textContent).not.toContain('K-100');
    });

    const bot = () => of([handoff()]);
    const retryButton = (el: HTMLElement) => el.querySelector<HTMLButtonElement>('.vbc__retry')!;
    const press = (el: HTMLElement) => {
      retryButton(el).click();
      refresh();
    };

    it('keeps the last value of each source when the failures swap', () => {
      getContactEvents.mockReturnValueOnce(bot()).mockReturnValue(http(500));
      getHandoverData.mockReturnValueOnce(http(500)).mockReturnValue(of(stored()));
      const el = render();
      expect(el.querySelector('.vbc__reason')?.textContent).toBe(REASON);
      press(el);
      expect(names(el)).toContain('customer_no');
      // collected_data still comes from the first, successful read of the stages
      expect(names(el)).toContain('kwota');
      expect(el.querySelector('.vbc__partial')).not.toBeNull();
    });

    it('keeps everything when both sources answer 500 on refresh', () => {
      getContactEvents.mockReturnValueOnce(bot()).mockReturnValue(http(500));
      getHandoverData.mockReturnValueOnce(of(stored())).mockReturnValue(http(500));
      const el = render();
      assigned('c-1');
      refresh();
      expect(names(el)).toEqual(expect.arrayContaining(['customer_no', 'kwota']));
      expect(el.querySelector('.vbc__partial')).not.toBeNull();
    });

    it('offers a retry when both sources answer 500 at first', () => {
      getContactEvents.mockReturnValue(http(500));
      getHandoverData.mockReturnValue(http(500));
      const el = render();
      expect(el.querySelector('.vbc__error')).not.toBeNull();
    });

    it('drops the stored data on 403 during a refresh, even if the stages fail', () => {
      getContactEvents.mockReturnValueOnce(bot()).mockReturnValue(http(500));
      getHandoverData.mockReturnValueOnce(of(stored())).mockReturnValue(http(403));
      const el = render();
      assigned('c-1');
      refresh();
      expect(names(el)).not.toContain('customer_no');
      expect(el.querySelector('.vbc__reason')?.textContent).toBe(REASON);
    });

    it('ignores a late answer for the previous contact', () => {
      const late = new Subject<HandoverDataResponse>();
      getHandoverData.mockImplementation((id) => (id === 'c-1' ? late : of(null)));
      const el = render();
      fixture.componentRef.setInput('contactId', 'c-2');
      refresh();
      late.next(stored());
      late.complete();
      refresh();
      expect(el.textContent).not.toContain('K-100');
    });

    it('asks again once the call is answered', () => {
      getHandoverData.mockReturnValueOnce(http(403)).mockReturnValue(of(stored()));
      const el = render();
      answered.next('other');
      refresh();
      expect(getHandoverData).toHaveBeenCalledTimes(1);
      answered.next('c-1');
      refresh();
      expect(names(el)).toContain('customer_no');
    });

    it('announces missing data after the live region is in place', async () => {
      vi.useFakeTimers();
      getContactEvents.mockReturnValue(bot());
      getHandoverData.mockReturnValue(http(500));
      const el = render();
      const live = el.querySelector('.sr-only[role="status"]')!;
      expect(live.textContent?.trim()).toBe('');
      await vi.advanceTimersByTimeAsync(ANNOUNCE_DELAY_MS);
      refresh();
      expect(live.textContent?.trim()).toBe(pl.agent.voicebotContext.partialError);
    });

    it('keeps the focus when a retry after a full failure succeeds only in part', () => {
      getContactEvents.mockReturnValueOnce(http(500)).mockReturnValue(bot());
      getHandoverData.mockReturnValue(http(500));
      const el = render();
      document.body.appendChild(el);
      retryButton(el).focus();
      press(el);
      expect(el.contains(document.activeElement)).toBe(true);
      el.remove();
    });

    it('keeps the bot failure note next to a stored summary', () => {
      getContactEvents.mockReturnValue(of([stage({ outcome: 'FALLBACK' })]));
      getHandoverData.mockReturnValue(of(stored()));
      const el = render();
      expect(el.textContent).toContain(pl.agent.voicebotContext.fallback);
      expect(el.querySelector('.vbc__summary')).not.toBeNull();
    });
  });
});
