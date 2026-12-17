import { HttpErrorResponse } from '@angular/common/http';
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
  let notifications: Record<'success' | 'error' | 'warning', ReturnType<typeof vi.fn>>;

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
    notifications = { success: vi.fn(), error: vi.fn(), warning: vi.fn() };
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
        { provide: NotificationService, useValue: notifications },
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
  const customer = [
    'customer_first_name',
    'customer_last_name',
    'customer_phone',
    'customer_email',
    'customer_external_id',
    'customer_custom_',
  ];
  const offeredNames = () =>
    Array.from(el().querySelectorAll('[role="option"] code'), (o) =>
      o.textContent!.trim().replace('…', ''),
    );
  const names = (entries: readonly { name: string }[]) => entries.map((e) => e.name);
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

  it.each(['ASR_NLU', 'ELEVENLABS_AGENT'] as const)(
    '%s: variable autocomplete on the bot prompt',
    (mode) => {
      setup(mode, [bot(), { node_id: 's', type: 'SET', variable_name: 'order', options: [] }]);
      select();
      const prompt = el().querySelector<HTMLTextAreaElement>('#prompt-bot')!;
      prompt.value = 'Order $';
      prompt.dispatchEvent(new Event('input', { bubbles: true }));
      fixture.detectChanges();
      expect(el().querySelector('[role="listbox"]')).not.toBeNull();
    },
  );

  it('keeps node fields the editor does not know when editing and saving', () => {
    const node = { ...bot(), future_field: ['x'] } as IvrNode;
    setup('ELEVENLABS_AGENT', [node]);
    select();
    component.updateSelectedNodeProp('prompt', 'Changed');
    component.onDeleteNode(new MouseEvent('click'), 'other');
    component.onSave();

    const saved = updateIvr.mock.calls[0][1].definition.nodes[0];
    expect(saved.prompt).toBe('Changed');
    expect(saved.future_field).toEqual(['x']);
  });

  describe('bot data lists', () => {
    const field = (kind: 'collected' | 'input') =>
      el().querySelector<HTMLInputElement>(`#bot-${kind}-bot`)!;
    const list = (kind: 'collected' | 'input') =>
      el().querySelector(`[data-testid="bot-list-${kind}"]`)!;
    const enter = (kind: 'collected' | 'input', value: string): void => {
      const input = field(kind);
      input.value = value;
      input.dispatchEvent(new Event('input'));
      input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter' }));
      fixture.detectChanges();
    };
    const savedBot = () => {
      component.onSave();
      return updateIvr.mock.calls[0][1].definition.nodes[0] as IvrNode;
    };
    const setNode = (id: string, name: string): IvrNode => ({
      node_id: id,
      type: 'SET',
      variable_name: name,
      options: [],
    });

    it('both lists start empty, show the privacy note and are not sent while empty', () => {
      setup('ELEVENLABS_AGENT');
      select();
      expect(list('collected').textContent).toContain(en.supervisor.ivr.botData.collected.empty);
      expect(list('input').textContent).toContain(en.supervisor.ivr.botData.input.empty);
      expect(panel()).toContain(en.supervisor.ivr.botData.input.privacy);
      expect(panel()).toContain('{{bot_<key>}}');
      expect(panel()).toContain('{{ivr_<name>}}');
      expect(JSON.parse(JSON.stringify(savedBot()))).not.toHaveProperty('bot_variables');
    });

    it('shows stored names with their previews, saves additions and removals', () => {
      setup('ELEVENLABS_AGENT', [
        { ...bot(), bot_variables: ['order_id'], bot_input_variables: ['account'] },
      ]);
      select();
      expect(list('collected').textContent).toContain('${bot_order_id}');
      expect(list('input').textContent).toContain('{{ivr_account}}');

      enter('collected', 'city');
      enter('input', 'Client_No');
      list('input').querySelector<HTMLButtonElement>('.bot-list__remove')!.click();
      fixture.detectChanges();

      const saved = savedBot();
      expect(saved.bot_variables).toEqual(['order_id', 'city']);
      expect(saved.bot_input_variables).toEqual(['Client_No']);
    });

    it.each([
      ['collected', 'Order', 'format_collected'],
      ['collected', 'summary', 'reserved_collected'],
      ['collected', 'bot_city', 'botPrefix_collected'],
      ['collected', 'order_id', 'duplicate_collected'],
      ['input', 'a-b', 'format_input'],
      ['input', 'CC_token', 'forbidden_input'],
      ['input', 'voicebot_intent', 'forbidden_input'],
      ['input', 'system__time', 'forbidden_input'],
    ] as const)('%s list rejects "%s"', (kind, value, code) => {
      setup('ELEVENLABS_AGENT', [{ ...bot(), bot_variables: ['order_id'] }]);
      select();
      enter(kind, value);
      expect(list(kind).querySelector('[role="alert"]')!.textContent!.trim()).toBe(
        en.supervisor.ivr.botData.errors[code],
      );
      expect(field(kind).getAttribute('aria-invalid')).toBe('true');
      expect(component.selectedNode()!.bot_variables).toEqual(['order_id']);
      expect(component.selectedNode()!.bot_input_variables).toBeUndefined();
    });

    it('accepts at most 20 names', () => {
      const names = Array.from({ length: 20 }, (_, i) => `k${i}`);
      setup('ELEVENLABS_AGENT', [{ ...bot(), bot_variables: names }]);
      select();
      enter('collected', 'one_more');
      expect(component.selectedNode()!.bot_variables).toHaveLength(20);
      expect(list('collected').querySelector('[role="alert"]')).not.toBeNull();
    });

    it('commits a typed name on change, to the node it was typed for', () => {
      setup('ELEVENLABS_AGENT', [bot(), setNode('s', 'order')]);
      select();
      const input = field('collected');
      input.value = 'city';
      component.selectedNodeId.set('s'); // mousedown selects before the field loses focus
      input.dispatchEvent(new Event('change'));
      expect(component.definition().nodes[0].bot_variables).toEqual(['city']);
      expect(component.definition().nodes[1].bot_variables).toBeUndefined();
    });

    it('offers tree variables, never customer data, for the input list', () => {
      setup('ELEVENLABS_AGENT', [
        bot(),
        setNode('s', 'order'),
        setNode('t', 'bot_x'),
        setNode('u', 'Customer_id'),
      ]);
      select();
      list('input')
        .querySelector('input')!
        .dispatchEvent(new Event('focusin', { bubbles: true }));
      fixture.detectChanges();
      expect(offeredNames()).toEqual(['order']);
    });

    it.each(['ASR_NLU', 'loading'] as const)('%s: no lists, stored values are kept', (mode) => {
      setup(mode === 'loading' ? new Subject<{ botMode: VoicebotMode }>() : mode, [
        { ...bot({ next: 'q', escalate: 'q', fallback: 'q' }), bot_variables: ['city'] },
        { node_id: 'q', type: 'QUEUE_TRANSFER', options: [] },
      ]);
      select();
      expect(el().querySelector('app-bot-name-list')).toBeNull();
      expect(names(component.availableVariables())).toEqual(
        mode === 'ASR_NLU' ? expect.arrayContaining(['voicebot_intent', ...customer]) : customer,
      );
      expect(savedBot().bot_variables).toEqual(['city']);
    });

    it('suggests bot variables in the fields and in IF / SWITCH names', () => {
      setup('ELEVENLABS_AGENT', [
        { ...bot(), bot_variables: ['city'] },
        setNode('s', 'order'),
        { node_id: 'i', type: 'IF', variable_name: '', options: [] },
        { node_id: 'w', type: 'SWITCH', variable_name: '', options: [] },
      ]);
      const expected = ['order', 'bot_reason', 'bot_summary', 'bot_city', ...customer];
      expect(names(component.availableVariables())).toEqual(expected);
      for (const [node, id] of [
        ['i', 'ifvar-i'],
        ['w', 'swvar-w'],
      ]) {
        component.selectedNodeId.set(node);
        fixture.detectChanges();
        el()
          .querySelector(`#${id}`)!
          .dispatchEvent(new Event('focusin', { bubbles: true }));
        fixture.detectChanges();
        expect(offeredNames()).toEqual(expected);
      }
    });

    it('write fields offer only names set by other nodes of the tree', () => {
      setup('ELEVENLABS_AGENT', [bot(), setNode('s', 'order'), setNode('t', 'total')]);
      component.selectedNodeId.set('s');
      fixture.detectChanges();
      el()
        .querySelector('#setvar-s')!
        .dispatchEvent(new Event('focusin', { bubbles: true }));
      fixture.detectChanges();
      expect(offeredNames()).toEqual(['total']);
    });

    it('warns about a bot_ name set by the tree and reads of undeclared bot data', () => {
      setup('ELEVENLABS_AGENT', [
        { ...bot(), bot_variables: ['city'], prompt: '${bot_city} ${bot_typo}' },
        setNode('s', 'bot_mine'),
        {
          node_id: 'i',
          type: 'IF',
          variable_name: 'bot_gone',
          operator: 'EQUALS',
          compare_value: '${bot_reason}',
          options: [],
        },
      ]);
      const warnings = component
        .validateDefinition(component.definition())
        .filter((w) => w.includes('bot_'));
      expect(warnings).toHaveLength(3);
      expect(warnings.join()).toContain('bot_typo');
      expect(warnings.join()).toContain('bot_mine');
      expect(warnings.join()).toContain('bot_gone');
    });

    const regexNode: IvrNode = {
      node_id: 'i',
      type: 'IF',
      variable_name: 'order',
      operator: 'MATCHES_REGEX',
      compare_value: '^${bot_reason}$',
      options: [],
    };

    it('bot data in a regular expression blocks saving', () => {
      setup('ELEVENLABS_AGENT', [bot(), regexNode]);
      component.selectedNodeId.set('i');
      expect(names(component.compareVariables())).toEqual([]);
      component.onSave();
      fixture.detectChanges();
      expect(updateIvr).not.toHaveBeenCalled();
      expect(el().querySelector('.warnings-list--errors')!.textContent).toContain('"i"');
      expect(el().querySelector('.modal__footer .btn-primary')).toBeNull();
    });

    it('names the node fields the server rejects', () => {
      setup('ELEVENLABS_AGENT');
      updateIvr.mockReturnValue(
        throwError(
          () =>
            new HttpErrorResponse({
              status: 400,
              error: { errors: { 'nodes.bot.bot_input_variables': 'Nazwy' } },
            }),
        ),
      );
      component.onSave();
      fixture.detectChanges();
      expect(component.saveErrors()).toEqual([
        en.supervisor.ivr.botData.saveError.bot_input_variables.replace('{{ id }}', 'bot'),
      ]);
      expect(component.selectedNodeId()).toBe('bot');
      expect(component.saving()).toBe(false);
    });
  });

  describe('saving and focus', () => {
    const q = <T extends HTMLElement>(selector: string) => el().querySelector<T>(selector)!;
    const saveButton = () => q<HTMLButtonElement>('.editor-header__actions .btn-primary');
    const press = (target: HTMLElement, key: string): void => {
      target.dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true }));
      fixture.detectChanges();
    };
    const fail = (status: number, error: unknown = null) =>
      updateIvr.mockReturnValue(
        throwError(() => new HttpErrorResponse({ status, error, url: '/api/ivr/ivr-1' })),
      );
    const clickSave = (): void => {
      saveButton().focus();
      saveButton().click();
      fixture.detectChanges();
    };

    function attach(nodes?: IvrNode[]): void {
      setup('ELEVENLABS_AGENT', nodes);
      document.body.appendChild(el()); // focus needs a connected element
    }
    afterEach(() => el().remove());

    it('a refused name blocks saving, also after another node was selected', () => {
      attach([bot({ next: 'q' }), { node_id: 'q', type: 'QUEUE_TRANSFER', options: [] }]);
      select();
      const input = q<HTMLInputElement>('#bot-collected-bot');
      input.value = 'Order';
      input.dispatchEvent(new Event('input'));
      input.dispatchEvent(new Event('change'));
      component.selectedNodeId.set('q');
      fixture.detectChanges();

      clickSave();
      expect(updateIvr).not.toHaveBeenCalled();
      expect(q('.warnings-list--errors').textContent).toContain('"Order"');
      expect(component.selectedNodeId()).toBe('bot');
      expect(q<HTMLInputElement>('#bot-collected-bot').value).toBe('Order');
      expect(q('.bot-list [role="alert"]')).not.toBeNull();

      component.closeModal();
      const restored = q<HTMLInputElement>('#bot-collected-bot');
      restored.value = '';
      restored.dispatchEvent(new Event('input'));
      fixture.detectChanges();
      clickSave();
      expect(updateIvr).toHaveBeenCalledOnce();
    });

    it('focus returns to "Save" after Escape in the dialog of a 400', () => {
      attach();
      const response400 = new HttpErrorResponse({
        status: 400,
        error: { errors: { 'nodes.bot.bot_variables': 'x' } },
      });
      // the browser drops focus from the button while it is disabled
      updateIvr.mockImplementation(() => {
        saveButton().blur();
        return throwError(() => response400);
      });
      clickSave();
      const cancel = q('.modal__footer .btn-secondary');
      expect(document.activeElement).toBe(cancel);
      expect(notifications.error).not.toHaveBeenCalled();
      expect(notifications.warning).not.toHaveBeenCalled();

      press(cancel, 'Escape');
      expect(el().querySelector('.modal')).toBeNull();
      expect(document.activeElement).toBe(saveButton());
    });

    it.each([
      [0, null, 'error', en.common.errorNetwork],
      [403, null, 'error', en.common.errorForbidden],
      [409, { detail: 'Tree is in use' }, 'warning', 'Tree is in use'],
      [500, null, 'error', en.common.errorServer],
    ] as const)(
      'status %s without node fields keeps its own message',
      (status, body, kind, text) => {
        attach();
        fail(status, body);
        clickSave();
        expect(notifications[kind]).toHaveBeenCalledWith(text);
        expect(notifications.error).toHaveBeenCalledWith(en.supervisor.ivrEditor.errorSave);
        expect(el().querySelector('.modal')).toBeNull();
      },
    );

    describe('variable dictionary in the fields', () => {
      const tree = (): IvrNode[] => [
        bot(),
        { node_id: 's', type: 'SET', variable_name: 'order', options: [] },
      ];

      function type(selector: string, value: string, caret = value.length): HTMLInputElement {
        const field = q<HTMLInputElement>(selector);
        field.focus();
        field.value = value;
        field.setSelectionRange(caret, caret);
        field.dispatchEvent(new Event('input', { bubbles: true }));
        fixture.detectChanges();
        return field;
      }

      function openSet(): void {
        attach(tree());
        component.selectedNodeId.set('s');
        fixture.detectChanges();
      }

      it('inserts at the caret in the middle of the text with Enter', () => {
        openSet();
        const value = type('#setval-s', 'a ${bot_su} z', 'a ${bot_su'.length);
        expect(offeredNames()).toEqual(['${bot_summary}']);
        press(value, 'Enter');
        expect(component.selectedNode()!.value).toBe('a ${bot_summary} z');
        expect(value.selectionStart).toBe('a ${bot_summary}'.length);
        expect(document.activeElement).toBe(value);
        expect(el().querySelector('[role="listbox"]')).toBeNull();
      });

      it('leaves Enter alone after a lone "$" until an arrow picks an option', () => {
        openSet();
        const value = type('#setval-s', '5$');
        const enter = new KeyboardEvent('keydown', { key: 'Enter', cancelable: true });
        value.dispatchEvent(enter);
        expect(enter.defaultPrevented).toBe(false);
        press(value, 'ArrowDown');
        expect(value.getAttribute('aria-activedescendant')).toBeTruthy();
        press(value, 'Enter');
        expect(component.selectedNode()!.value).toBe('5${order}');
      });

      it('Escape and leaving the field close the list', () => {
        openSet();
        const value = type('#setval-s', '$');
        press(value, 'Escape');
        expect(el().querySelector('[role="listbox"]')).toBeNull();
        type('#setval-s', '$');
        saveButton().focus();
        fixture.detectChanges();
        expect(el().querySelector('[role="listbox"]')).toBeNull();
      });

      it('does not offer what would exceed the field limit', () => {
        openSet();
        type('#setval-s', 'x'.repeat(196) + '${');
        expect(offeredNames()).toEqual([]);
        expect(q('[role="listbox"]').textContent).toContain(en.supervisor.ivr.variables.tooLong);
      });

      it('the custom field entry leaves the caret before "}" for the key', () => {
        openSet();
        const value = type('#setval-s', 'vip: ${custom_');
        press(value, 'Enter');
        expect(component.selectedNode()!.value).toBe('vip: ${customer_custom_}');
        expect(value.selectionStart).toBe('vip: ${customer_custom_'.length);
      });

      it('refuses customer data typed into the bot input list, in any case', () => {
        attach(tree());
        select();
        const field = type('#bot-input-bot', 'Customer_custom_segment');
        press(field, 'Enter');
        expect(component.selectedNode()!.bot_input_variables).toBeUndefined();
        expect(q('.bot-list [role="alert"]').textContent).toContain('customer_');
      });

      it.each(['ELEVENLABS_AGENT', 'ASR_NLU'] as const)(
        '%s: a stored customer variable is reported, blocks saving and can be removed',
        (mode) => {
          setup(mode, [{ ...bot(), bot_input_variables: ['customer_phone'] }]);
          select();
          expect(q('[data-testid="bot-list-input"] [role="alert"]').textContent).toContain(
            'customer_phone',
          );
          component.onSave();
          expect(component.saveErrors()).toHaveLength(1);
          expect(updateIvr).not.toHaveBeenCalled();
          q<HTMLButtonElement>('.bot-list__remove').click();
          expect(component.selectedNode()!.bot_input_variables).toBeUndefined();
        },
      );

      it('picking in the bot input list adds the name', () => {
        attach(tree());
        select();
        const field = type('#bot-input-bot', 'ord');
        press(field, 'ArrowDown');
        press(field, 'Enter');
        expect(component.selectedNode()!.bot_input_variables).toEqual(['order']);
        expect(field.value).toBe('');
      });
    });
  });

  it('every language has the same bot data texts', () => {
    const keys = (value: object): string[] =>
      Object.entries(value).flatMap(([k, v]) =>
        typeof v === 'string' ? [k] : keys(v as object).map((sub) => `${k}.${sub}`),
      );
    for (const lang of [pl, de, uk]) {
      expect(keys(lang.supervisor.ivr.botData)).toEqual(keys(en.supervisor.ivr.botData));
      expect(keys(lang.supervisor.ivr.variables)).toEqual(keys(en.supervisor.ivr.variables));
    }
  });

  it('translations carry no markup', () => {
    for (const lang of [pl, en, de, uk]) {
      expect(JSON.stringify(lang.supervisor.ivr.voicebot)).not.toContain('<');
    }
  });
});
