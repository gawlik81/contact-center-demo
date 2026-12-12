import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, Router } from '@angular/router';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { Observable, of, Subject, throwError } from 'rxjs';
import de from '../../../../../../../public/i18n/de.json';
import en from '../../../../../../../public/i18n/en.json';
import pl from '../../../../../../../public/i18n/pl.json';
import uk from '../../../../../../../public/i18n/uk.json';
import { NotificationService } from '../../../../../core/services/notification.service';
import { IvrDefinition, IvrNode, IvrResponse, VoicebotMode } from '../../../models/ivr.model';
import { IvrService } from '../../../services/ivr.service';
import { QueueService } from '../../../services/queue.service';
import { IvrEditorComponent } from './ivr-editor.component';

type Targets = Partial<Record<'next' | 'escalate' | 'fallback', string>>;

const bot = (targets: Targets = {}): IvrNode => ({
  node_id: 'bot',
  type: 'VOICEBOT',
  prompt: 'Hello',
  options: (['next', 'escalate', 'fallback'] as const).map((key) => ({
    key,
    next_node_id: targets[key] ?? '',
  })),
});

describe('IvrEditorComponent - VOICEBOT node', () => {
  let fixture: ComponentFixture<IvrEditorComponent>;
  let component: IvrEditorComponent;
  let updateIvr: ReturnType<typeof vi.fn>;

  const response = (definition: IvrDefinition): IvrResponse => ({
    ivr_id: 'ivr-1',
    name: 'Tree',
    definition,
    version: 1,
    is_active: false,
    created_at: '2026-01-01T00:00:00Z',
  });

  function setup(
    mode: VoicebotMode | Observable<{ botMode: VoicebotMode }>,
    nodes: IvrNode[] = [bot()],
  ): void {
    const definition: IvrDefinition = { entry_node_id: 'bot', nodes };
    updateIvr = vi.fn().mockReturnValue(of(response(definition)));
    const real = {
      toUIDefinition: IvrService.prototype.toUIDefinition,
      toApiDefinition: IvrService.prototype.toApiDefinition,
    };
    TestBed.configureTestingModule({
      imports: [
        IvrEditorComponent,
        TranslocoTestingModule.forRoot({
          langs: { en, pl },
          translocoConfig: { availableLangs: ['en', 'pl'], defaultLang: 'en' },
          preloadLangs: true,
        }),
      ],
      providers: [
        {
          provide: IvrService,
          useValue: {
            ...real,
            getIvr: () => of(response(definition)),
            getVoicebotMode: () => (typeof mode === 'string' ? of({ botMode: mode }) : mode),
            updateIvr,
          },
        },
        { provide: QueueService, useValue: { getQueues: () => of({ content: [] }) } },
        { provide: NotificationService, useValue: { success: vi.fn(), error: vi.fn() } },
        {
          provide: ActivatedRoute,
          useValue: { snapshot: { paramMap: { get: () => 'ivr-1' } } },
        },
        { provide: Router, useValue: { navigate: vi.fn() } },
      ],
    });
    fixture = TestBed.createComponent(IvrEditorComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  }

  const el = (): HTMLElement => fixture.nativeElement;
  const badge = () =>
    el().querySelector('.ivr-node--VOICEBOT .node-var-badge')?.textContent?.trim();
  const select = (): void => {
    component.selectedNodeId.set('bot');
    fixture.detectChanges();
  };
  const panel = () => el().querySelector('.props-panel')!.textContent!;
  const outputHelp = () =>
    Array.from(el().querySelectorAll('.output-help dd'), (d) => d.textContent);
  const texts = en.supervisor.ivr.voicebot;

  it.each([
    ['ELEVENLABS_AGENT', 'ElevenLabs agent'],
    ['ASR_NLU', 'ASR + NLU'],
  ] as const)('%s: badge, name and output help follow the mode', (mode, label) => {
    setup(mode);
    expect(badge()).toBe(label);
    expect(el().querySelector('.ivr-node--VOICEBOT .node-title')!.textContent).toBe('Voicebot');

    select();
    expect(outputHelp().map((t) => t!.trim())).toEqual([
      texts[mode].next,
      texts[mode].escalate,
      texts[mode].fallback,
    ]);
    expect(panel()).toContain(texts[mode].promptLabel);
    expect(panel()).not.toMatch(/<\/?b>/);
    expect(panel().includes(texts.ELEVENLABS_AGENT.reentry)).toBe(mode === 'ELEVENLABS_AGENT');
  });

  it.each([
    ['loading', () => new Subject<{ botMode: VoicebotMode }>()],
    ['failed', () => throwError(() => new Error('boom'))],
  ])('mode %s: neutral texts, no badge, saving works', (_name, mode) => {
    setup(mode());
    expect(badge()).toBeUndefined();
    select();
    expect(outputHelp()[0]!.trim()).toBe(texts.NEUTRAL.next);

    component.onSave();
    expect(updateIvr).toHaveBeenCalledOnce();
  });

  it('ELEVENLABS_AGENT: empty outputs save without warnings', () => {
    setup('ELEVENLABS_AGENT');
    component.onSave();
    expect(component.showWarningsModal()).toBe(false);
    expect(updateIvr).toHaveBeenCalledOnce();
  });

  it('ASR_NLU: every empty output is warned about with its effect', () => {
    setup('ASR_NLU');
    component.onSave();
    expect(updateIvr).not.toHaveBeenCalled();
    expect(component.pendingWarnings()).toHaveLength(3);
    expect(component.pendingWarnings().every((w) => w.includes('default queue'))).toBe(true);
  });

  it.each(['ELEVENLABS_AGENT', 'ASR_NLU'] as const)(
    '%s: a broken target is warned about',
    (mode) => {
      setup(mode, [bot({ next: 'gone', escalate: 'gone', fallback: 'gone' })]);
      expect(component.validateDefinition(component.definition())).toHaveLength(3);
    },
  );

  describe('ELEVENLABS_AGENT escalate path', () => {
    const escalateWarnings = (nodes: IvrNode[]) => {
      setup('ELEVENLABS_AGENT', nodes);
      return component
        .validateDefinition(component.definition())
        .filter((w) => w.includes('the escalate path leads to a hang-up'));
    };
    const step = (id: string, type: IvrNode['type'], ...targets: string[]): IvrNode => ({
      node_id: id,
      type,
      options: targets.map((next_node_id, i) => ({ key: i ? `${i}` : 'next', next_node_id })),
    });

    it('warns when the path only ends in a hang-up', () => {
      const nodes = [bot({ escalate: 'a' }), step('a', 'PLAY_AUDIO', 'h'), step('h', 'HANGUP')];
      expect(escalateWarnings(nodes)).toHaveLength(1);
    });

    it('accepts a queue transfer next to a hang-up, also with a cycle', () => {
      const nodes = [
        bot({ escalate: 'a' }),
        step('a', 'PLAY_AUDIO', 'b'),
        step('b', 'MENU', 'a', 'h', 'q'),
        step('h', 'HANGUP'),
        step('q', 'QUEUE_TRANSFER'),
      ];
      expect(escalateWarnings(nodes)).toHaveLength(0);
    });

    it.each(['PLAY_AUDIO', 'SET', 'IF', 'SWITCH'] as const)(
      'no warning for a dead end at %s (the backend queues it)',
      (type) => {
        expect(escalateWarnings([bot({ escalate: 'a' }), step('a', type, '')])).toHaveLength(0);
      },
    );

    it('a broken reference mid-path is reported as broken only', () => {
      setup('ELEVENLABS_AGENT', [bot({ escalate: 'a' }), step('a', 'PLAY_AUDIO', 'gone')]);
      expect(component.validateDefinition(component.definition())).toEqual([
        expect.stringContaining('points to a non-existent node'),
      ]);
    });

    it('accepts a return to the bot (it queues without caller input)', () => {
      const nodes = [bot({ escalate: 'a' }), step('a', 'PLAY_AUDIO', 'bot')];
      expect(escalateWarnings(nodes)).toHaveLength(0);
    });
  });

  it('ASR_NLU: connected outputs save without warnings', () => {
    setup('ASR_NLU', [
      bot({ next: 'q', escalate: 'q', fallback: 'q' }),
      { node_id: 'q', type: 'QUEUE_TRANSFER', options: [] },
    ]);
    component.onSave();
    expect(component.pendingWarnings()).toEqual([]);
    expect(updateIvr).toHaveBeenCalledOnce();
  });

  it.each([
    ['ASR_NLU', false],
    ['ELEVENLABS_AGENT', true],
  ] as const)('%s: variable autocomplete on the bot prompt: %s', (mode, offered) => {
    setup(mode, [bot(), { node_id: 's', type: 'SET', variable_name: 'order', options: [] }]);
    select();
    const prompt = el().querySelector<HTMLTextAreaElement>('#prompt-bot')!;
    prompt.value = 'Order $';
    prompt.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(!!el().querySelector('.var-dropdown')).toBe(offered);
  });

  it('keeps node fields the editor does not know (bot_variables) when editing and saving', () => {
    const node = { ...bot(), bot_variables: ['order_id'] } as IvrNode;
    setup('ELEVENLABS_AGENT', [node]);
    select();
    component.updateSelectedNodeProp('prompt', 'Changed');
    component.onDeleteNode(new MouseEvent('click'), 'other');
    component.onSave();

    const saved = updateIvr.mock.calls[0][1].definition.nodes[0];
    expect(saved.prompt).toBe('Changed');
    expect(saved.bot_variables).toEqual(['order_id']);
  });

  it('translations carry no markup', () => {
    for (const lang of [pl, en, de, uk]) {
      expect(JSON.stringify(lang.supervisor.ivr.voicebot)).not.toContain('<');
    }
  });
});
