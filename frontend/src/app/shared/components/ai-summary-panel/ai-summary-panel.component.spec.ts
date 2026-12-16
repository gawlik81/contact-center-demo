import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TranslocoService, TranslocoTestingModule } from '@jsverse/transloco';
import { firstValueFrom, throwError } from 'rxjs';
import en from '../../../../../public/i18n/en.json';
import pl from '../../../../../public/i18n/pl.json';
import {
  AiConfigNotSetError,
  AiServiceUnavailableError,
  AiSummaryNotAllowedError,
  AiSummaryService,
} from '../../../features/agent/services/ai-summary.service';
import { AiSummaryPanelComponent } from './ai-summary-panel.component';

describe.each([
  ['pl', pl],
  ['en', en],
] as const)('AiSummaryPanelComponent copy (FE-119, %s)', (lang, dict) => {
  let fixture: ComponentFixture<AiSummaryPanelComponent>;
  let root: HTMLElement;
  let generateSummary: ReturnType<typeof vi.fn>;

  beforeEach(async () => {
    generateSummary = vi.fn();
    TestBed.configureTestingModule({
      imports: [
        AiSummaryPanelComponent,
        TranslocoTestingModule.forRoot({
          langs: { pl, en } as never,
          translocoConfig: { availableLangs: ['pl', 'en'], defaultLang: lang },
        }),
      ],
      providers: [{ provide: AiSummaryService, useValue: { generateSummary } }],
    });
    await TestBed.compileComponents();
    await firstValueFrom(TestBed.inject(TranslocoService).load(lang));
    fixture = TestBed.createComponent(AiSummaryPanelComponent);
    fixture.componentRef.setInput('contactId', 'c-1');
    root = fixture.nativeElement as HTMLElement;
    fixture.detectChanges();
  });

  const generate = async (): Promise<void> => {
    root.querySelector<HTMLButtonElement>('.btn--secondary')?.click();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  };

  it('renders the controls from i18n', () => {
    expect(root.textContent).toContain(dict.agent.aiSummary.title);
    expect(root.textContent).toContain(dict.agent.aiSummary.generate);
  });

  it.each([
    [new AiConfigNotSetError(), 'errorNotConfigured'],
    [new AiServiceUnavailableError(), 'errorUnavailable'],
    [new AiSummaryNotAllowedError(), 'errorNotAllowed'],
    [new Error('boom'), 'errorUnknown'],
  ] as const)('maps %o to a translated message', async (err, key) => {
    generateSummary.mockReturnValue(throwError(() => err));
    await generate();
    expect(root.querySelector('[role="alert"]')?.textContent).toContain(dict.agent.aiSummary[key]);
  });

  it('does not suggest retrying and disables the action after a 409', async () => {
    generateSummary.mockReturnValue(throwError(() => new AiSummaryNotAllowedError()));
    await generate();
    const text = root.querySelector('[role="alert"]')?.textContent ?? '';
    expect(text).toContain(dict.agent.aiSummary.errorNotAllowed);
    expect(text).not.toContain(dict.agent.aiSummary.errorUnknown);
    expect(root.querySelector<HTMLButtonElement>('.btn--secondary')?.disabled).toBe(true);
  });

  it('clears the 409 state when the panel is reused for another contact', async () => {
    generateSummary.mockReturnValue(throwError(() => new AiSummaryNotAllowedError()));
    await generate();
    expect(root.querySelector('[role="alert"]')).not.toBeNull();

    fixture.componentRef.setInput('contactId', 'c-2');
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(root.querySelector('[role="alert"]')).toBeNull();
    expect(root.querySelector<HTMLButtonElement>('.btn--secondary')?.disabled).toBe(false);
  });
});
